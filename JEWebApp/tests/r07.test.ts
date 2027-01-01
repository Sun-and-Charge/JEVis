/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Sample } from '../src/api/analysis'
import {
  createMerge,
  deleteMerge,
  downloadMergeShares,
  loadMerge,
  loadMerges,
  loadMergeShares,
  mergeOf,
  mergePreviewOf,
  mergeSharesOf,
  mergeSummariesOf,
  previewMerge,
  sharesPath,
  updateMerge,
} from '../src/api/merges'
import { asMark, withSourceLabels } from '../src/analysis/marks'
import { buildChartViews } from '../src/analysis/model'
import { mergePreviewOption, pointsBySource } from '../src/merges/chart'
import {
  definitionOf,
  draftOf,
  draftRequest,
  emptyDraft,
  emptySource,
  labelledMarkText,
  mainSource,
  moveSource,
  parseNumber,
  percent,
  problemText,
  sourceProblems,
  sourceText,
  suggestKey,
  type MergeDraft,
} from '../src/merges/merges'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { useNavigationStore } from '../src/stores/navigation'
import MergesView from '../src/views/MergesView.vue'
import { chart, config, data, row } from './fixtures/analysis'

vi.mock('vue-echarts', () => ({ default: defineComponent({ name: 'VChart', props: ['option'], setup: () => () => h('div', { class: 'vchart' }) }) }))

/* R07: merged series of a meter (neutral demo data only) */

const MERGE = {
  id: 950,
  name: 'Strom Hauptzähler (zusammengeführt)',
  parent: 40,
  parentName: 'Hauptzähler Strom',
  parentClass: 'Electricity Measurement Instrument',
  valid: true,
  period: 'PT15M',
  unit: 'kWh',
  start: '2025-01-01',
  sources: [
    { key: 'GLT', label: 'Leittechnik', type: 'ROW', row: 501, name: 'Wirkenergie', path: 'Musterwerk / Hauptzähler', missing: false, from: '2025-06-01', until: null, factor: null },
    { key: 'LG', label: 'Lastgang', type: 'ROW', row: 502, name: 'Lastgang', path: '', missing: false, from: null, until: null, factor: 1 },
    { key: 'RE', label: 'Rechnung', type: 'INVOICE', directory: 600, meterPoint: 'DE000000000000000000000000000001', name: 'Rechnungen', missing: false },
  ],
  waitHours: 48,
  enabled: true,
  status: 'OK 2026-12-31 23:00',
  statusAt: '2026-12-31T23:00:00',
  output: 960,
  outputClean: 961,
  canWrite: true,
  canDelete: true,
  version: 'v1',
}

const PREVIEW = {
  period: 'PT15M',
  unit: 'kWh',
  from: '2026-12-01T00:00:00',
  to: '2026-12-01T01:00:00',
  values: [
    { ts: '2026-12-01T00:00:00', value: 2, note: 'merge', provisional: false, mark: { est: 0, kinds: ['source'], text: 'Quelle: GLT', sources: [{ key: 'GLT', share: 1 }] } },
    { ts: '2026-12-01T00:15:00', value: 3, note: 'merge', provisional: true, mark: { est: 0, kinds: ['source'], text: 'Quelle: GLT 30 %, LG 70 %', sources: [{ key: 'GLT', share: 0.3 }, { key: 'LG', share: 0.7 }] } },
    { ts: '2026-12-01T00:30:00', value: null, note: null, provisional: false },
  ],
  gaps: 1,
  provisional: 1,
  total: 5,
  shares: [
    { key: 'GLT', label: 'Leittechnik', amount: 2.9, share: 0.58 },
    { key: 'LG', label: 'Lastgang', amount: 2.1, share: 0.42 },
  ],
  warnings: [{ code: 'WAITING', key: 'GLT', text: 'Leittechnik: Werte werden noch erwartet.' }],
}

const SHARES = {
  id: 950,
  unit: 'kWh',
  by: 'MONTH',
  sources: [{ key: 'GLT', label: 'Leittechnik' }, { key: 'LG', label: 'Lastgang' }],
  lines: [
    { period: '2026-11', total: 1000, values: 2880, amounts: { GLT: 720, LG: 280 }, shares: { GLT: 0.72, LG: 0.28 } },
    { period: '2026-12', total: 500, values: 1488, amounts: { GLT: 500 }, shares: { GLT: 1, LG: null } },
  ],
  total: { period: null, total: 1500, values: 4368, amounts: { GLT: 1220, LG: 280 }, shares: { GLT: 0.8133, LG: 0.1867 } },
}

const t = (key: string, values?: Record<string, unknown>) => key + (values ? JSON.stringify(values) : '')

/* ------------------------------------------------------------------ api */

describe('merge api', () => {
  it('normalises list, detail, preview and shares', () => {
    expect(mergeSummariesOf({ merges: [{ id: 950, name: 'X', parent: 40, sources: 3, enabled: true, status: 'OK', output: 960 }, { name: 'ohne id' }] })).toEqual([
      { id: 950, name: 'X', parent: 40, parentName: null, period: null, unit: null, sources: 3, enabled: true, status: 'OK', output: 960 },
    ])
    const m = mergeOf(MERGE)
    expect(m.sources.map((s) => [s.key, s.type, s.row ?? s.directory])).toEqual([['GLT', 'ROW', 501], ['LG', 'ROW', 502], ['RE', 'INVOICE', 600]])
    expect(m.sources[2].meterPoint).toBe('DE000000000000000000000000000001')
    expect(m.period).toBe('PT15M')
    expect(m.version).toBe('v1')
    expect(mergeOf({ period: 'P1W' }).period).toBeNull()
    const p = mergePreviewOf(PREVIEW)
    expect(p.values.map((v) => [v.value, v.provisional, v.sources.length])).toEqual([[2, false, 1], [3, true, 2], [null, false, 0]])
    expect(p.values[1].text).toBe('Quelle: GLT 30 %, LG 70 %')
    expect(p.warnings[0]).toEqual({ code: 'WAITING', key: 'GLT', text: 'Leittechnik: Werte werden noch erwartet.' })
    const s = mergeSharesOf(SHARES)
    expect(s.lines[1].shares).toEqual({ GLT: 1, LG: null })
    expect(s.total.total).toBe(1500)
  })

  it('calls the endpoints with lang, version and format', async () => {
    const get = vi.fn(async (p: string) => (p.includes('/shares') ? SHARES : p.startsWith('/web/merges?') ? { merges: [] } : MERGE))
    const post = vi.fn(async (p: string) => (p.includes('preview') ? PREVIEW : MERGE))
    const put = vi.fn(async () => MERGE)
    const del = vi.fn(async () => undefined)
    const getBlob = vi.fn(async () => new Blob(['x']))
    const http = { get, post, put, delete: del, getBlob } as never
    await loadMerges(http, 1, 'de')
    expect(get).toHaveBeenLastCalledWith('/web/merges?scope=1&lang=de')
    await loadMerges(http, null, 'en')
    expect(get).toHaveBeenLastCalledWith('/web/merges?lang=en')
    await loadMerge(http, 950, 'de')
    expect(get).toHaveBeenLastCalledWith('/web/merges/950?lang=de')
    const signal = new AbortController().signal
    const definition = { period: 'PT15M' as const, unit: 'kWh', sources: [{ key: 'GLT', type: 'ROW' as const, row: 501 }] }
    await previewMerge(http, { definition }, 'de', signal)
    expect(post).toHaveBeenLastCalledWith('/web/merges/preview?lang=de', { definition }, signal)
    await createMerge(http, { name: 'N', parent: 40, definition, waitHours: 48, enabled: true, takeOverTotal: true }, 'de')
    expect(post).toHaveBeenLastCalledWith('/web/merges?lang=de', { name: 'N', parent: 40, definition, waitHours: 48, enabled: true, takeOverTotal: true })
    await updateMerge(http, 950, 'v1', { name: 'N', parent: 40, definition, waitHours: 24, enabled: false, takeOverTotal: true }, 'de')
    expect(put).toHaveBeenLastCalledWith('/web/merges/950?lang=de', { version: 'v1', name: 'N', definition, waitHours: 24, enabled: false })
    await deleteMerge(http, 950, 'v 1', 'de')
    expect(del).toHaveBeenLastCalledWith('/web/merges/950?version=v%201&lang=de')
    await loadMergeShares(http, 950, 'YEAR', 'de', '2022-01-01T00:00:00')
    expect(get).toHaveBeenLastCalledWith('/web/merges/950/shares?by=YEAR&from=2022-01-01T00%3A00%3A00&lang=de')
    await downloadMergeShares(http, 950, 'MONTH', 'xlsx', 'en')
    expect(getBlob).toHaveBeenLastCalledWith('/web/merges/950/shares?by=MONTH&format=xlsx&lang=en')
    expect(sharesPath(1, 'MONTH', 'de', null, '2026-12-01', 'csv')).toBe('/web/merges/1/shares?by=MONTH&to=2026-12-01&format=csv&lang=de')
  })
})

/* ------------------------------------------------------------------ wizard logic */

function filledDraft(): MergeDraft {
  const d = emptyDraft()
  d.name = 'Strom Hauptzähler'
  d.parent = 40
  const a = emptySource('ROW', [])
  a.key = 'GLT'
  a.label = 'Leittechnik'
  a.row = 501
  a.from = '2025-06-01'
  const b = emptySource('INVOICE', ['GLT'])
  b.directory = 600
  b.meterPoint = ' DE01 '
  b.factor = '0,5'
  d.sources.push(a, b)
  return d
}

describe('merge wizard logic', () => {
  it('suggests unique keys from names', () => {
    expect(suggestKey('Leittechnik', [])).toBe('LEITTECHNI')
    expect(suggestKey('GLT', ['glt'])).toBe('GLT2')
    expect(suggestKey('GLT', ['GLT', 'GLT2'])).toBe('GLT3')
    expect(suggestKey('Wärme Süd', [])).toBe('WARMESUD')
    expect(suggestKey('§$%', [])).toBe('QUELLE')
    expect(emptySource('INVOICE', ['RECHNUNG']).key).toBe('RECHNUNG2')
    expect(suggestKey('x', []).length).toBeLessThanOrEqual(12)
  })

  it('parses numbers with comma or point', () => {
    expect(parseNumber('0,5')).toBe(0.5)
    expect(parseNumber('1.000,25')).toBe(1000.25)
    expect(parseNumber('2.5')).toBe(2.5)
    expect(parseNumber(' ')).toBeNull()
    expect(parseNumber('abc')).toBeNull()
  })

  it('moves sources in the priority order', () => {
    const d = filledDraft()
    moveSource(d.sources, 1, -1)
    expect(d.sources.map((s) => s.type)).toEqual(['INVOICE', 'ROW'])
    moveSource(d.sources, 0, -1)
    moveSource(d.sources, 1, 1)
    expect(d.sources.map((s) => s.type)).toEqual(['INVOICE', 'ROW'])
  })

  it('builds the definition and the requests', () => {
    const d = filledDraft()
    expect(definitionOf(d)).toEqual({
      period: 'PT15M',
      unit: 'kWh',
      start: null,
      sources: [
        { key: 'GLT', label: 'Leittechnik', type: 'ROW', row: 501, from: '2025-06-01' },
        { key: 'RECHNUNG', type: 'INVOICE', directory: 600, meterPoint: 'DE01', factor: 0.5 },
      ],
    })
    const created = draftRequest(d, false)
    expect(created.problems).toEqual([])
    expect(created.request).toMatchObject({ name: 'Strom Hauptzähler', parent: 40, waitHours: 48, enabled: true, takeOverTotal: true })
    const edited = draftRequest(d, true)
    expect(edited.request).not.toHaveProperty('parent')
    expect(edited.request).not.toHaveProperty('takeOverTotal')
  })

  it('names the problems of the form', () => {
    const empty = emptyDraft()
    expect(draftRequest(empty, false).problems).toEqual(['merges.problem.noSources', 'merges.problem.name', 'merges.problem.parent'])
    const d = filledDraft()
    d.sources[1].key = 'glt'
    d.sources[1].meterPoint = ''
    d.sources[0].until = '2025-01-01'
    d.sources[1].factor = '0'
    d.unit = ''
    d.waitHours = '1,5'
    expect(sourceProblems(d)).toEqual([
      'merges.problem.unit',
      'merges.problem.validity|GLT',
      'merges.problem.keyDuplicate|glt',
      'merges.problem.invoice|glt',
      'merges.problem.factor|glt',
    ])
    expect(draftRequest(d, true).problems).toContain('merges.problem.wait')
    d.sources[0].key = 'zu langer Schlüssel'
    expect(sourceProblems(d)).toContain('merges.problem.key|zu langer Schlüssel')
    expect(problemText('merges.problem.row|GLT', t)).toBe('merges.problem.row{"detail":"GLT"}')
  })

  it('edits a stored series as a draft', () => {
    const d = draftOf(mergeOf(MERGE))
    expect(d.takeOverTotal).toBe(false)
    expect(d.sources.map((s) => [s.key, s.label, s.factor, s.rowName ?? s.directoryName])).toEqual([
      ['GLT', 'Leittechnik', '', 'Wirkenergie'],
      ['LG', 'Lastgang', '1', 'Lastgang'],
      ['RE', 'Rechnung', '', 'Rechnungen'],
    ])
    expect(draftRequest(d, true).request?.definition.sources[2]).toEqual({ key: 'RE', label: 'Rechnung', type: 'INVOICE', directory: 600, meterPoint: 'DE000000000000000000000000000001' })
  })

  it('formats shares', () => {
    expect(percent(0.72, 'de')).toBe('72 %')
    expect(percent(0.055, 'de')).toBe('5,5 %')
    expect(percent(0, 'de')).toBe('0 %')
    expect(percent(null, 'de')).toBe('–')
  })
})

/* ------------------------------------------------------------------ source marks */

describe('source marks with labels', () => {
  const labels = { GLT: 'Leittechnik', LG: 'Lastgang' }

  it('builds the text from the sources and the labels', () => {
    expect(sourceText([{ key: 'GLT', share: 1 }], labels, true)).toBe('Quelle: Leittechnik')
    expect(sourceText([{ key: 'GLT', share: 0.72 }, { key: 'LG', share: 0.28 }], labels, false)).toBe('Source: Leittechnik 72 %, Lastgang 28 %')
    expect(sourceText([{ key: 'XY', label: 'Ablesung', share: 1 }], labels, true)).toBe('Quelle: Ablesung')
    expect(sourceText([{ key: 'XY', share: 1 }], null, true)).toBe('Quelle: XY')
    expect(sourceText([], labels, true)).toBeNull()
  })

  it('replaces only the source part of the mark text', () => {
    const sources = [{ key: 'GLT', share: 0.72 }, { key: 'LG', share: 0.28 }]
    expect(labelledMarkText('Quelle: GLT 72 %, LG 28 %; 28 % geschätzt', sources, labels)).toBe('Quelle: Leittechnik 72 %, Lastgang 28 %; 28 % geschätzt')
    expect(labelledMarkText('Source: GLT 72 %, LG 28 %', sources, labels)).toBe('Source: Leittechnik 72 %, Lastgang 28 %')
    expect(labelledMarkText('Manuell geänderter Wert', sources, labels)).toBe('Quelle: Leittechnik 72 %, Lastgang 28 %; Manuell geänderter Wert')
    expect(labelledMarkText('Manuell geänderter Wert', [], labels)).toBe('Manuell geänderter Wert')
  })

  it('keeps the sources of a mark and relabels the samples', () => {
    const mark = { est: 0, kinds: ['source'], text: 'Quelle: GLT', sources: [{ key: 'GLT', share: 1 }, { bad: true }] }
    expect(asMark(mark)?.sources).toEqual([{ key: 'GLT', share: 1 }])
    expect(asMark({ est: 0, kinds: [], text: 'x' })).not.toHaveProperty('sources')
    const samples: Sample[] = [[1, 2, 'merge', mark as never], [2, 3, null]]
    const out = withSourceLabels(samples, labels)
    expect((out[0][3] as { text: string }).text).toBe('Quelle: Leittechnik')
    expect(out[1]).toBe(samples[1])
    expect(withSourceLabels(samples, {})).toBe(samples)
    expect(withSourceLabels(samples, undefined)).toBe(samples)
  })

  it('shows the labelled marks of a merged series in the chart views without the row switch', () => {
    const mark = { est: 0, kinds: ['source'], text: 'Quelle: GLT 72 %, LG 28 %', sources: [{ key: 'GLT', share: 0.72 }, { key: 'LG', share: 0.28 }] }
    const views = buildChartViews(
      config([chart(0, 'BAR', [row('a')])]),
      data([{ id: 0, rows: [{ key: 'a', status: 'OK', unit: 'kWh', samples: [[1, 2, 'merge', mark]] as never, sourceLabels: labels, stats: { min: 2, max: 2, avg: 2, sum: 2, count: 1 } }] }]),
      '–',
    )
    const sample = views[0].rows[0].samples[0]
    expect((sample[3] as { text: string }).text).toBe('Quelle: Leittechnik 72 %, Lastgang 28 %')
  })
})

/* ------------------------------------------------------------------ preview chart */

describe('merge preview chart', () => {
  it('colours each value by its main source and leaves gaps out', () => {
    const p = mergePreviewOf(PREVIEW)
    expect(p.values.map(mainSource)).toEqual(['GLT', 'LG', null])
    const points = pointsBySource(p, ['GLT', 'LG', 'RE'])
    expect(points.get('GLT')).toEqual([[Date.parse('2026-12-01T00:00:00'), 2, false]])
    expect(points.get('LG')).toEqual([[Date.parse('2026-12-01T00:15:00'), 3, true]])
    expect(points.get('RE')).toEqual([])
    const option = mergePreviewOption(p, { GLT: 'Leittechnik', LG: 'Lastgang', RE: 'Rechnung' }, ['GLT', 'LG', 'RE'], 'de') as { series: { name: string; data: { itemStyle?: { opacity: number } }[] }[] }
    expect(option.series.map((s) => s.name)).toEqual(['Leittechnik', 'Lastgang', 'Rechnung'])
    expect(option.series[1].data[0].itemStyle?.opacity).toBe(0.45)
  })
})

/* ------------------------------------------------------------------ page */

const NAV = {
  user: { id: 7, name: 'demo', sysAdmin: false },
  sites: [{ id: 1, name: 'Musterwerk', names: {}, className: 'Organization', parentId: null, analyses: [], dashboards: [] }],
  other: { analyses: [], dashboards: [] },
}
const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []
const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : '')).replace(/\?$/, '')

async function mountView(http: Partial<Record<'get' | 'post' | 'put' | 'delete', Fn>>) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'demo' } as never
  const wrapped: Record<string, unknown> = {}
  for (const [k, fn] of Object.entries(http)) wrapped[k] = (p: string, ...rest: unknown[]) => (fn as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest)
  Object.assign(auth.http, wrapped)
  useNavigationStore().data = NAV as never
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/analyses/row/:row', name: 'rowAnalysis', component: Stub },
    ],
  })
  await router.push('/')
  const wrapper = mount(MergesView, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
  vi.useRealTimers()
})

describe('page "Zusammengeführte Reihen"', () => {
  it('lists the series of the site, shows the sources and the origin per month', async () => {
    const get = vi.fn(async (p: string) => {
      if (p === '/web/merges?scope=1') return { merges: [{ id: 950, name: MERGE.name, parent: 40, parentName: 'Hauptzähler Strom', period: 'PT15M', unit: 'kWh', sources: 3, enabled: true, status: 'ERROR Quelle fehlt', output: 960 }] }
      if (p === '/web/merges/950') return MERGE
      if (p === '/web/merges/950/shares?by=MONTH') return SHARES
      throw new Error('unexpected GET ' + p)
    })
    const wrapper = await mountView({ get })
    await wrapper.find('#merges-site').setValue('1')
    await flushPromises()
    const item = wrapper.find('.merge-item')
    expect(item.text()).toContain(MERGE.name)
    expect(item.text()).toContain('Fehler')
    await item.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.merge-sources-table tbody tr').map((r) => r.find('td:nth-child(3)').text())).toEqual(['GLT', 'LG', 'RE'])
    const lines = wrapper.findAll('.merge-origin-table tbody tr').map((r) => r.findAll('th, td').map((c) => c.text()))
    expect(lines).toEqual([
      ['2026-11', '1.000', '72 %', '28 %'],
      ['2026-12', '500', '100 %', '–'],
    ])
    expect(wrapper.find('.merge-origin-table tfoot').text()).toContain('81 %')
    expect(wrapper.find('.merge-links a').attributes('href')).toBe('/analyses/row/961')
  })

  it('creates a series in the wizard with a live preview', async () => {
    vi.useFakeTimers()
    const get = vi.fn(async (p: string) => {
      if (p === '/web/merges?scope=1') return { merges: [] }
      if (p === '/web/merges/950') return MERGE
      if (p.startsWith('/web/merges/950/shares')) return SHARES
      throw new Error('unexpected GET ' + p)
    })
    const post = vi.fn(async (p: string) => {
      if (p === '/web/merges/preview') return PREVIEW
      if (p === '/web/merges') return MERGE
      throw new Error('unexpected POST ' + p)
    })
    const wrapper = await mountView({ get, post })
    await wrapper.find('#merges-site').setValue('1')
    await flushPromises()
    expect(wrapper.find('.merge-empty').exists()).toBe(true)
    await wrapper.find('.merge-new').trigger('click')
    await flushPromises()
    const dialog = document.body.querySelector('[role="dialog"]') as HTMLElement
    const wizard = wrapper.findComponent({ name: 'MergeWizard' })
    const state = (wizard.vm as unknown as { $: { setupState: Record<string, (...a: unknown[]) => void> } }).$.setupState
    /* the source comes from the row picker */
    ;(dialog.querySelector('.merge-add-row') as HTMLElement).click()
    await flushPromises()
    state.onPick([{ node: { id: 501, name: 'GLT', unit: 'kWh' }, attribute: 'Value' }])
    await flushPromises()
    expect(dialog.querySelector('.merge-source')!.textContent).toContain('GLT')
    ;(dialog.querySelector('.merge-next') as HTMLElement).click()
    ;(dialog.querySelector('.merge-next') as HTMLElement).click()
    ;(dialog.querySelector('.merge-next') as HTMLElement).click()
    await flushPromises()
    vi.advanceTimersByTime(500)
    await flushPromises()
    expect(post).toHaveBeenCalledWith(
      '/web/merges/preview',
      { definition: { period: 'PT15M', unit: 'kWh', start: null, sources: [{ key: 'GLT', label: 'GLT', type: 'ROW', row: 501 }] }, waitHours: 48 },
      expect.anything(),
    )
    expect(dialog.querySelector('.merge-share-table tbody')!.textContent).toContain('58 %')
    expect(dialog.querySelector('.merge-warnings')!.textContent).toContain('noch erwartet')
    ;(dialog.querySelector('.merge-next') as HTMLElement).click()
    await flushPromises()
    expect(dialog.querySelector('.merge-problems')!.textContent).toContain('Name fehlt.')
    const name = dialog.querySelector('input[type="text"]') as HTMLInputElement
    name.value = 'Strom Hauptzähler'
    name.dispatchEvent(new Event('input'))
    state.picker = { kind: 'parent' } as never
    state.onPick([{ node: { id: 40, name: 'Hauptzähler Strom' }, attribute: 'Value' }])
    await flushPromises()
    ;(dialog.querySelector('.merge-save') as HTMLElement).click()
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith('/web/merges', {
      name: 'Strom Hauptzähler',
      definition: { period: 'PT15M', unit: 'kWh', start: null, sources: [{ key: 'GLT', label: 'GLT', type: 'ROW', row: 501 }] },
      waitHours: 48,
      enabled: true,
      parent: 40,
      takeOverTotal: true,
    })
    expect(wrapper.find('.edit-result').text()).toContain('angelegt')
  })

  it('reports a conflict when the series changed meanwhile', async () => {
    const { HttpError } = await import('../src/api/http')
    const get = vi.fn(async (p: string) => {
      if (p === '/web/merges?scope=1') return { merges: [{ id: 950, name: MERGE.name, sources: 3, enabled: true, status: 'OK', output: 960 }] }
      if (p === '/web/merges/950') return MERGE
      if (p.startsWith('/web/merges/950/shares')) return SHARES
      throw new Error('unexpected GET ' + p)
    })
    const put = vi.fn(async () => {
      throw new HttpError(409, JSON.stringify({ messages: ['geändert'] }))
    })
    const wrapper = await mountView({ get, put })
    await wrapper.find('#merges-site').setValue('1')
    await flushPromises()
    await wrapper.find('.merge-item').trigger('click')
    await flushPromises()
    await wrapper.find('.merge-edit').trigger('click')
    await flushPromises()
    const dialog = document.body.querySelector('[role="dialog"]') as HTMLElement
    ;(dialog.querySelectorAll('.merge-step')[4] as HTMLElement).click()
    await flushPromises()
    ;(dialog.querySelector('.merge-save') as HTMLElement).click()
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/merges/950', expect.objectContaining({ version: 'v1', name: MERGE.name }))
    expect(document.body.textContent).toContain('inzwischen geändert')
  })
})
