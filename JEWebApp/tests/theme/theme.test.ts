/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import { beforeEach, describe, expect, it } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { appliedTheme, applyTheme, normalise, parsePrefs, resolveTheme, THEME_KEY } from '../../src/theme/theme'
import { chart } from '../../src/theme/chartColors'
import { CHART_SERIES, THEME_COLORS } from '../../src/theme/tokens'
import { useThemeStore } from '../../src/stores/theme'

describe('colour themes', () => {
  it('reads stored settings and falls back to the defaults', () => {
    expect(parsePrefs(null)).toEqual({ theme: 'system', expert: false })
    expect(parsePrefs('{kaputt')).toEqual({ theme: 'system', expert: false })
    expect(parsePrefs('{"theme":"neon","expert":true}')).toEqual({ theme: 'system', expert: true })
    expect(parsePrefs('{"theme":"dark"}')).toEqual({ theme: 'dark', expert: false })
    expect(parsePrefs('{"theme":"bridge","expert":true}')).toEqual({ theme: 'bridge', expert: true })
  })

  it('Bridge needs expert mode', () => {
    expect(parsePrefs('{"theme":"bridge","expert":false}')).toEqual({ theme: 'system', expert: false })
    expect(normalise({ theme: 'bridge', expert: false })).toEqual({ theme: 'system', expert: false })
    expect(normalise({ theme: 'dark', expert: false })).toEqual({ theme: 'dark', expert: false })
  })

  it('"Wie System" follows the system setting', () => {
    expect(resolveTheme('system', true)).toBe('dark')
    expect(resolveTheme('system', false)).toBe('light')
    expect(resolveTheme('bridge', false)).toBe('bridge')
  })

  it('sets data-theme and color-scheme; chart colours follow', () => {
    const root = document.createElement('html')
    applyTheme('dark', root)
    expect(root.dataset.theme).toBe('dark')
    expect(root.style.colorScheme).toBe('dark')
    expect(appliedTheme.value).toBe('dark')
    expect(chart.ink).toBe(THEME_COLORS.dark.text)
    expect(chart.series).toEqual(CHART_SERIES.dark)
    applyTheme('light', root)
    expect(root.style.colorScheme).toBe('light')
    expect(chart.line).toBe(THEME_COLORS.light.line)
  })

  describe('store', () => {
    beforeEach(() => {
      localStorage.clear()
      setActivePinia(createPinia())
    })

    it('saves the choice; switching expert mode off leaves Bridge', () => {
      const store = useThemeStore()
      store.setExpert(true)
      store.setTheme('bridge')
      expect(JSON.parse(localStorage.getItem(THEME_KEY) ?? '{}')).toEqual({ theme: 'bridge', expert: true })
      expect(document.documentElement.dataset.theme).toBe('bridge')
      store.setExpert(false)
      expect(JSON.parse(localStorage.getItem(THEME_KEY) ?? '{}')).toEqual({ theme: 'system', expert: false })
      expect(document.documentElement.dataset.theme).not.toBe('bridge')
    })
  })
})
