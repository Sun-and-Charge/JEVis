// @vitest-environment node
/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'

/* Design system (docs: design system, section 2): colours, sizes and radii come from the tokens only. */

/* node:fs without @types/node: CSS imports are empty in vitest, so the files are read from disk */
type Fs = {
  readFileSync(path: URL, encoding: 'utf-8'): string
  readdirSync(path: URL): string[]
  statSync(path: URL): { isDirectory(): boolean }
}
const FS_MODULE = 'node:fs'
const fs = (await import(/* @vite-ignore */ FS_MODULE)) as Fs

const SRC = new URL('../../src/', import.meta.url)
const TOKENS = JSON.parse(fs.readFileSync(new URL('../../../design/tokens.json', import.meta.url), 'utf-8')) as {
  themes: string[]
  colors: Record<string, Record<string, string>>
  sizes: Record<string, string>
}
const TOKENS_CSS = fs.readFileSync(new URL('styles/tokens.css', SRC), 'utf-8').replace(/\r\n/g, '\n')

function files(dir: URL, prefix = ''): string[] {
  return fs.readdirSync(dir).flatMap((name) => {
    const url = new URL(name, dir)
    return fs.statSync(url).isDirectory() ? files(new URL(name + '/', dir), prefix + name + '/') : [prefix + name]
  })
}

/** CSS of the app: stylesheets and the <style> blocks of components; dashboard widgets are dashboard content */
function appStyles(): { file: string; css: string }[] {
  return files(SRC)
    .filter((file) => file.endsWith('.css') || file.endsWith('.vue'))
    .filter((file) => file !== 'styles/tokens.css')
    .filter((file) => !/(^|\/)(?!Dashboard)\w+Widget\.vue$/.test(file) && !/FaultBadge\.vue$/.test(file))
    .map((file) => {
      const text = fs.readFileSync(new URL(file, SRC), 'utf-8')
      const css = file.endsWith('.vue') ? [...text.matchAll(/<style[^>]*>([\s\S]*?)<\/style>/g)].map((m) => m[1]).join('\n') : text
      return { file, css }
    })
}

it('reads the app styles', () => {
  const styles = appStyles()
  expect(styles.length).toBeGreaterThan(50)
  expect(styles.find((s) => s.file === 'styles/main.css')?.css).toContain('--font-base')
})

/* colours that are content, not theme: the empty map background and black print output of the route sheet */
const ALLOWED_HEX: Record<string, string[]> = {
  'map/map.css': ['#eef2f0', '#f4f4f2'],
  'styles/readings.css': ['#000'],
}

describe('design tokens', () => {
  it('tokens.css is generated from design/tokens.json', () => {
    const css = TOKENS_CSS
    for (const theme of TOKENS.themes) {
      const selector = theme === 'light' ? ":root,\n[data-theme='light'] {" : `[data-theme='${theme}'] {`
      const start = css.indexOf(selector)
      expect(start, theme).toBeGreaterThanOrEqual(0)
      const block = css.slice(start, css.indexOf('}', start))
      for (const [name, values] of Object.entries(TOKENS.colors)) {
        expect(block, `${theme} ${name}`).toContain(`--${name}: ${values[theme]};`)
      }
    }
    for (const [name, value] of Object.entries(TOKENS.sizes)) expect(css).toContain(`--${name}: ${value};`)
  })

  it('no old variable names', () => {
    const old = /var\(--(blueberry|blueberry-light|sun|ink|muted|radius|danger|border)[,)]/
    const hits = appStyles().filter((s) => old.test(s.css)).map((s) => s.file)
    expect(hits).toEqual([])
  })

  it('no colour literals outside the tokens', () => {
    const hits: string[] = []
    for (const { file, css } of appStyles()) {
      for (const m of css.matchAll(/#[0-9a-fA-F]{3,8}\b/g)) {
        if (!(ALLOWED_HEX[file] ?? []).includes(m[0].toLowerCase())) hits.push(`${file} ${m[0]}`)
      }
    }
    expect(hits).toEqual([])
  })

  it('font sizes from the type scale', () => {
    const hits: string[] = []
    for (const { file, css } of appStyles()) {
      for (const m of css.matchAll(/font-size\s*:\s*([^;}\n]+)/g)) {
        const v = m[1].trim()
        /* em sizes are relative on purpose; pt only in print styles */
        if (!/^var\(--font-[a-z]+\)$/.test(v) && !/em$/.test(v) && !/pt$/.test(v) && v !== 'inherit') hits.push(`${file} ${v}`)
      }
    }
    expect(hits).toEqual([])
  })

  it('focus ring is the focus token', () => {
    const hits: string[] = []
    for (const { file, css } of appStyles()) {
      for (const m of css.matchAll(/outline\s*:\s*([^;}\n]+)/g)) {
        const v = m[1].trim()
        if (/solid/.test(v) && !/var\(--focus(-on-brand)?\)/.test(v)) hits.push(`${file} ${v}`)
        if (/^3px/.test(v)) hits.push(`${file} ${v}`)
      }
    }
    expect(hits).toEqual([])
  })
})
