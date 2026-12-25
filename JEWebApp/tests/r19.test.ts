/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { allocationOf, allocationPreviewOf, areaChoicesOf } from '../src/api/allocations'
import { groupCompareOf, groupOf, groupPreviewOf } from '../src/api/groups'
import { savingsOf, type Action, type ActionPlan } from '../src/api/iso'
import { draftOf, draftRequest, emptyDraft, emptyTarget, restPercent, shareAt, shareTable } from '../src/allocations/allocations'
import { addMembers, emptyGroupDraft, groupChartOption, groupExportGrid, groupRequest, groupYear, memberOf, shownUnit } from '../src/groups/groups'
import { ACTION_COLUMNS } from '../src/iso/actions'
import { baselineDraftOf, baselineWrite, ensureSavings, measuredText, plannedUnitOf, savingsCache, savingsChartOption, savingsStatusText, type CachedSavings } from '../src/iso/savings'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { useNavigationStore } from '../src/stores/navigation'
import ActionSavings from '../src/components/iso/ActionSavings.vue'
import AllocationsView from '../src/views/AllocationsView.vue'
import GroupCompareView from '../src/views/GroupCompareView.vue'

vi.mock('vue-echarts', () => ({ default: defineComponent({ name: 'VChart', props: ['option'], setup: () => () => h('div', { class: 'vchart' }) }) }))

/* R19: allocation by area, object groups and their comparison, measured savings of actions; neutral demo data only */

const t = (key: string, values?: Record<string, unknown>) => key + (values ? JSON.stringify(values) : '')

/* ------------------------------------------------------------------ pure logic */

describe('allocation shares', () => {
  it('takes the last step valid at a date and builds the table over all dates', () => {
    const a = [
      { validFrom: null, percent: 40 },
      { validFrom: '2026-07-01', percent: 30 },
    ]
    expect(shareAt(a, null)).toBe(40)
    expect(shareAt(a, '2026-06-30')).toBe(40)
    expect(shareAt(a, '2026-07-01')).toBe(30)
    expect(shareAt([{ validFrom: '2026-03-01', percent: 10 }], '2026-01-01')).toBeNull()
    const table = shareTable([
      { key: 't1', name: 'Büro EG', history: a },
      { key: 't2', name: 'Büro OG', history: [{ validFrom: null, percent: 35 }] },
      { key: 'rest', name: 'Rest / Allgemeinfläche', history: [{ validFrom: null, percent: 25 }, { validFrom: '2026-07-01', percent: 35 }], rest: true },
    ])
    expect(table.dates).toEqual([null, '2026-07-01'])
    expect(table.rows.map((r) => r.percents)).toEqual([
      [40, 30],
      [35, 35],
      [25, 35],
    ])
    expect(table.rows[2].rest).toBe(true)
    expect(table.sums).toEqual([100, 100])
  })

  it('checks the draft and builds the request (areas, new areas, percentages)', () => {
    const d = emptyDraft()
    expect(draftRequest(d, 'de').problems).toEqual([
      'allocations.problem.name',
      'allocations.problem.source',
      'allocations.problem.targetName|1',
      'allocations.problem.targetName|2',
    ])
    d.name = 'Heizung Verwaltung'
    d.source = { id: 501, name: 'Gas Verwaltung', unit: 'kWh' }
    d.total = 600
    d.targets[0].name = 'Büro EG'
    d.targets[0].area = 601
    d.targets[1].name = 'Kantine'
    d.targets[1].areaMode = 'NEW'
    d.targets[1].newValue = '1.250,5'
    expect(draftRequest(d, 'de').problems).toEqual(['allocations.problem.newValidFrom|Kantine'])
    d.targets[1].newValidFrom = '2026-01-01'
    expect(draftRequest(d, 'de')).toEqual({
      request: {
        name: 'Heizung Verwaltung',
        source: 501,
        basis: 'AREA',
        total: 600,
        targets: [
          { name: 'Büro EG', area: 601 },
          { name: 'Kantine', newArea: { name: 'Kantine', value: 1250.5, validFrom: '2026-01-01' } },
        ],
      },
      problems: [],
    })
    d.totalNew = { name: 'Werk gesamt', value: '0', validFrom: '' }
    expect(draftRequest(d, 'de').problems).toEqual(['allocations.problem.totalValue', 'allocations.problem.totalValidFrom'])
    d.totalNew = { name: 'Werk gesamt', value: '3250', validFrom: '2025-01-01' }
    const withNew = draftRequest(d, 'de').request
    expect(withNew?.totalNew).toEqual({ name: 'Werk gesamt', value: 3250, validFrom: '2025-01-01' })
    expect(withNew?.total).toBeUndefined()
    d.totalNew = null
    d.targets.push({ ...emptyTarget('büro eg'), area: 602 })
    expect(draftRequest(d, 'de').problems).toEqual(['allocations.problem.targetDuplicate|büro eg'])

    const p = emptyDraft()
    p.name = 'Strom nach Prozent'
    p.source = { id: 501, name: 'Strom', unit: 'kWh' }
    p.basis = 'PERCENT'
    p.targets[0].name = 'A'
    p.targets[0].percent = '60'
    p.targets[1].name = 'B'
    p.targets[1].percent = '30,5'
    expect(restPercent(p, 'de')).toBe(9.5)
    expect(draftRequest(p, 'de').request?.targets).toEqual([
      { name: 'A', percent: 60 },
      { name: 'B', percent: 30.5 },
    ])
    p.targets[1].percent = '50'
    expect(draftRequest(p, 'de').problems).toEqual(['allocations.problem.over100'])
  })

  it('normalises answers and makes a draft of a stored allocation', () => {
    const a = allocationOf(ALLOCATION)
    expect(a.targets[0]).toMatchObject({ key: 't1', name: 'Büro EG', area: { id: 601, name: 'Fläche – Büro EG', unit: 'm²' }, outputClean: 711 })
    expect(a.rest?.share).toEqual([{ validFrom: null, percent: 25 }])
    const d = draftOf(a, 'de')
    expect(d.source).toEqual({ id: 501, name: 'Gas Verwaltung', unit: 'kWh' })
    expect(d.targets.map((x) => [x.key, x.name, x.area])).toEqual([
      ['t1', 'Büro EG', 601],
      ['t2', 'Büro OG', 602],
    ])
    expect(draftRequest({ ...d }, 'de').request?.targets[0]).toEqual({ key: 't1', name: 'Büro EG', area: 601 })
    expect(areaChoicesOf({ areas: [{ id: 601, name: 'Fläche', path: 'A / B', unit: 'm²', value: 120, validFrom: '2026-01-01' }], suggestions: [{ buildingId: 3, name: 'Verwaltung', value: 900 }] })).toEqual({
      areas: [{ id: 601, name: 'Fläche', path: 'A / B', unit: 'm²', value: 120, validFrom: '2026-01-01' }],
      suggestions: [{ buildingId: 3, name: 'Verwaltung', value: 900 }],
    })
    expect(allocationPreviewOf({ shares: [], rest: null, warnings: [{ code: 'AREA_MISSING', message: 'fehlt' }], problems: ['X'] })).toMatchObject({
      warnings: [{ code: 'AREA_MISSING', message: 'fehlt' }],
      problems: [{ code: 'X', message: 'X' }],
      rest: null,
    })
  })
})

describe('groups', () => {
  it('builds the draft request and the members from picked nodes', () => {
    const d = emptyGroupDraft()
    expect(groupRequest(d, true).problems).toEqual(['groups.problem.name', 'groups.problem.members'])
    d.name = 'Bürogebäude'
    d.members = addMembers(d.members, [memberOf({ id: 10, name: 'Verwaltung', selectable: false }), memberOf({ id: 20, name: 'Strom Kantine', selectable: true })])
    d.members = addMembers(d.members, [memberOf({ id: 10, name: 'Verwaltung', selectable: false })])
    expect(d.members.map((m) => [m.id, m.kind])).toEqual([
      [10, 'OBJECT'],
      [20, 'ROW'],
    ])
    expect(groupRequest(d, true).problems).toEqual(['groups.problem.medium'])
    d.medium = 'ELECTRICITY'
    d.unit = 'kWh'
    d.area = { id: 30, name: 'Fläche Verwaltung' }
    expect(groupRequest(d, true)).toEqual({
      request: { name: 'Bürogebäude', medium: 'ELECTRICITY', unit: 'kWh', area: 30, members: [{ id: 10, kind: 'OBJECT' }, { id: 20, kind: 'ROW' }] },
      problems: [],
    })
  })

  it('normalises the group, the preview and the comparison', () => {
    const g = groupOf({ id: 5, name: 'Bürogebäude', members: [{ id: 10, kind: 'OBJECT', name: 'Verwaltung' }], status: 'CHANGED', added: [77], removed: [], canWrite: true, version: 'v1' })
    expect(g).toMatchObject({ status: 'CHANGED', added: [77], removed: [], canWrite: true, members: [{ id: 10, kind: 'OBJECT', name: 'Verwaltung', missing: false }] })
    const p = groupPreviewOf({ rows: [{ id: 1, name: 'A', unit: 'MWh', factor: 1000, members: [10] }], unit: 'kWh', problems: [{ code: 'UNITS', message: 'u', units: ['kWh', 'm³'] }] })
    expect(p.rows[0]).toMatchObject({ factor: 1000, members: [10] })
    expect(p.problems).toEqual([{ code: 'UNITS', message: 'u', units: ['kWh', 'm³'] }])
    const c = groupCompareOf(COMPARE)
    expect(c.groups).toHaveLength(2)
    expect(groupYear(c.groups[0], 2025)).toHaveLength(12)
    expect(groupYear(c.groups[0], 2025)[1]).toMatchObject({ month: '2025-02', actual: null })
    expect(shownUnit('kWh', true)).toBe('kWh/m²')
  })

  it('charts one series per group and exports per group columns', () => {
    const c = groupCompareOf(COMPARE)
    const option = groupChartOption(c, false, 'de', t) as { series: { name: string; data: unknown[] }[] }
    expect(option.series.map((s) => s.name)).toEqual(['Bürogebäude', 'Produktionshallen'])
    expect(option.series[0].data[0]).toBe(1200)
    expect(option.series[1].data[0]).toMatchObject({ value: 3000, itemStyle: { borderType: 'dashed' } })
    const perArea = groupChartOption({ ...c, perArea: true }, true, 'de', t) as { series: { data: unknown[] }[] }
    expect(perArea.series[0].data[0]).toBe(2)
    const grid = groupExportGrid(c, { month: 'Monat', actual: 'Ist', previous: 'Vorjahr', delta: 'Δ', deltaPct: 'Δ %', perArea: 'pro m²', status: 'Hinweis' }, 'de', t)
    expect(grid.header.slice(0, 6)).toEqual(['Monat', 'Bürogebäude – Ist [kWh]', 'Bürogebäude – Vorjahr [kWh]', 'Bürogebäude – Δ [kWh]', 'Bürogebäude – Δ %', 'Bürogebäude – Hinweis'])
    expect(grid.rows).toHaveLength(13)
    expect(grid.rows[0].slice(1, 6)).toEqual([1200, 1000, 200, 20, null])
    expect(grid.rows[0][10]).toBe('compare.status.INCOMPLETE{"with":1,"count":2}')
  })
})

describe('measured savings', () => {
  it('builds the baseline field and checks it', () => {
    expect(baselineWrite(baselineDraftOf(null)).problems).toEqual(['savings.problem.model'])
    const d = baselineDraftOf({ mode: 'MODEL', model: 31, row: null, measured: null, from: null, baselineMonths: 12, note: null })
    expect(d.writeNote).toBe(true)
    expect(baselineWrite(d)).toEqual({ value: { mode: 'MODEL', model: 31, from: null, writeNote: true }, problems: [] })
    const r = { ...baselineDraftOf(null), mode: 'ROW' as const, row: { id: 44, name: 'Gas normiert' }, from: '2026-03-01', baselineMonths: '40', writeNote: false }
    expect(baselineWrite(r).problems).toEqual(['savings.problem.months'])
    expect(baselineWrite({ ...r, baselineMonths: '12' }).value).toEqual({ mode: 'ROW', row: 44, baselineMonths: 12, from: '2026-03-01', writeNote: false })
    expect(baselineDraftOf({ mode: 'ROW', model: null, row: 44, measured: null, from: '2026-03-01', baselineMonths: 6, note: '9-1' }).writeNote).toBe(false)
  })

  it('normalises the answer, texts the status and charts expected, measured and the cumulative saving', () => {
    const s = savingsOf(SAVINGS)
    expect(s.months).toHaveLength(3)
    expect(s.total).toEqual({ saving: 330, savingPct: 14.3, days: 61, perYear: 1974.6 })
    expect(s.model?.name).toBe('Gas Verwaltung')
    expect(savingsStatusText(s, t)).toBeNull()
    expect(savingsStatusText({ status: 'NOT_STARTED', from: '2027-01-01', forecastOnly: true }, t)).toBe('savings.status.NOT_STARTED{"date":"2027-01-01"}')
    const option = savingsChartOption(s, { expected: 'E', measured: 'M', cumulative: 'C' }, 'de', t) as { series: { name: string; data: unknown[]; yAxisIndex?: number }[] }
    expect(option.series.map((x) => x.name)).toEqual(['E', 'M', 'C'])
    expect(plannedUnitOf(null, 'm³')).toEqual({ unit: 'kWh', comparable: false })
    expect(plannedUnitOf('kWh', 'kWh')).toEqual({ unit: 'kWh', comparable: true })
    expect(plannedUnitOf(undefined, null)).toEqual({ unit: 'kWh', comparable: true })
    // same unit, so the cumulative line shares the axis of the columns (a second axis read wrongly)
    expect(option.series[2].yAxisIndex).toBeUndefined()
    expect((option as unknown as { yAxis: unknown[] }).yAxis).toHaveLength(1)
    expect(option.series[2].data).toEqual([190, 330, null])
    expect(option.series[1].data[2]).toMatchObject({ value: 400, itemStyle: { borderType: 'dashed' } })
    expect(savingsOf({}).status).toBe('NO_BASELINE')
  })

  it('loads the list column lazily, a few at a time, and shows the measured total', async () => {
    const cache = new Map<number, CachedSavings>()
    const get = vi.fn(async (p: string) => (p.includes('/2/') ? Promise.reject(new Error('x')) : SAVINGS))
    await ensureSavings({ get } as never, [1, 2, 1], cache)
    expect(get).toHaveBeenCalledTimes(2)
    expect(cache.get(2)).toBe('error')
    expect(measuredText(cache.get(1), 'de')).toBe('330 kWh')
    await ensureSavings({ get } as never, [1], cache)
    expect(get).toHaveBeenCalledTimes(2)
    expect(measuredText(savingsOf({ status: 'NO_BASELINE' }), 'de')).toBe('')
    const column = ACTION_COLUMNS.find((c) => c.id === 'measuredSaving')!
    savingsCache.set(99, savingsOf(SAVINGS))
    expect(column.text({ item: { id: 99 } } as never, { locale: 'de', t: t as never })).toBe('330 kWh')
    savingsCache.delete(99)
  })
})

/* ------------------------------------------------------------------ views */

const ALLOCATION = {
  id: 900,
  name: 'Heizung Verwaltung nach Fläche',
  source: { id: 501, name: 'Gas Verwaltung', unit: 'kWh' },
  basis: 'AREA',
  total: { id: 600, name: 'Fläche – Verwaltung gesamt', unit: 'm²' },
  targets: [
    { key: 't1', name: 'Büro EG', area: { id: 601, name: 'Fläche – Büro EG', unit: 'm²' }, percent: null, output: 710, outputClean: 711, calc: 712, share: [{ validFrom: null, percent: 40 }, { validFrom: '2026-07-01', percent: 30 }] },
    { key: 't2', name: 'Büro OG', area: { id: 602, name: 'Fläche – Büro OG', unit: 'm²' }, percent: null, output: 720, outputClean: 721, calc: 722, share: [{ validFrom: null, percent: 35 }] },
  ],
  rest: { name: 'Rest / Allgemeinfläche', output: 730, outputClean: 731, calc: 732, share: [{ validFrom: null, percent: 25 }] },
  dataDir: 740,
  enabled: true,
  status: 'CHANGED',
  canWrite: true,
  canDelete: true,
  version: '2026-12-25T10:00:00.000+01:00',
}

const NAV = {
  user: { id: 7, name: 'demo', sysAdmin: false },
  sites: [{ id: 1, name: 'Musterwerk', names: {}, className: 'Organization', parentId: null, analyses: [], dashboards: [] }],
  other: { analyses: [], dashboards: [] },
}

const MONTH = (month: string, over: Record<string, unknown> = {}) => ({
  month,
  actual: null,
  previousYear: null,
  deltaPrevious: null,
  deltaPreviousPct: null,
  est: null,
  status: null,
  rowsWithValue: null,
  rowCount: null,
  perArea: null,
  ...over,
})

const COMPARE = {
  unit: 'kWh',
  kind: 'CONSUMPTION',
  year: 2025,
  perArea: false,
  groups: [
    { id: 5, name: 'Bürogebäude', unit: 'kWh', area: [{ validFrom: '2025-01-01', value: 600 }], rowCount: 2, months: [MONTH('2025-01', { actual: 1200, previousYear: 1000, deltaPrevious: 200, deltaPreviousPct: 20, perArea: 2 })], year: { actual: 1200, previousYear: 1000, deltaPrevious: 200, deltaPreviousPct: 20, lastMonth: '2025-01' } },
    { id: 6, name: 'Produktionshallen', unit: 'kWh', area: [], rowCount: 2, months: [MONTH('2025-01', { actual: 3000, status: 'INCOMPLETE', rowsWithValue: 1, rowCount: 2 })], year: { actual: null, lastMonth: null } },
  ],
  notes: ['Produktionshallen: Januar 2025 unvollständig, es fehlt: Strom Halle 2'],
}

const SAVINGS = {
  mode: 'MODEL',
  unit: 'kWh',
  from: '2026-10-01',
  until: '2026-12-25',
  status: 'OK',
  forecastOnly: false,
  measuredRow: 44,
  months: [
    { month: '2026-10', expected: 1200, measured: 1010, saving: 190, savingPct: 15.8, cumulative: 190, status: null },
    { month: '2026-11', expected: 1100, measured: 960, saving: 140, savingPct: 12.7, cumulative: 330, status: null },
    { month: '2026-12', expected: 500, measured: 400, saving: 100, savingPct: 20, cumulative: null, status: 'RUNNING' },
  ],
  total: { saving: 330, savingPct: 14.3, days: 61, perYear: 1974.6 },
  planned: { diff: 2000 },
  model: { id: 31, name: 'Gas Verwaltung', rSquared: 0.91, cvRmse: 0.08, period: { from: '2025-01-01', to: '2026-01-01' }, expectedRow: 45 },
  warnings: [],
}

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []
const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : '')).replace(/\?$/, '')

function install(http: Partial<Record<'get' | 'post' | 'put' | 'delete', Fn>>) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'demo' }
  const wrapped: Record<string, unknown> = {}
  for (const [k, fn] of Object.entries(http)) wrapped[k] = (p: string, ...rest: unknown[]) => (fn as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest)
  Object.assign(auth.http, wrapped)
}

async function mountView<C>(component: C, http: Partial<Record<'get' | 'post' | 'put' | 'delete', Fn>>, props: Record<string, unknown> = {}) {
  install(http)
  useNavigationStore().data = NAV as never
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/analyses/row/:row', name: 'rowAnalysis', component: Stub },
    ],
  })
  await router.push('/')
  const wrapper = mount(component as never, { props: props as never, global: { plugins: [router, i18n] }, attachTo: document.body })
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

describe('page "Umlagen"', () => {
  it('lists the allocations of the site and shows the share table with the rest row', async () => {
    const get = vi.fn(async (p: string) => {
      if (p === '/web/allocations?site=1') return { allocations: [{ id: 900, name: ALLOCATION.name, source: ALLOCATION.source, basis: 'AREA', targets: 2, rest: true, enabled: true, status: 'CHANGED' }] }
      if (p === '/web/allocations/900') return ALLOCATION
      throw new Error('unexpected GET ' + p)
    })
    const wrapper = await mountView(AllocationsView, { get })
    expect(wrapper.find('#alloc-site').element).toBeTruthy()
    await wrapper.find('#alloc-site').setValue('1')
    await flushPromises()
    const item = wrapper.find('.alloc-item')
    expect(item.text()).toContain('Heizung Verwaltung nach Fläche')
    expect(item.text()).toContain('geändert')
    await item.trigger('click')
    await flushPromises()
    const rows = wrapper.findAll('.alloc-share-table tbody tr')
    expect(rows.map((r) => r.findAll('td').map((c) => c.text()))).toEqual([
      ['Fläche – Büro EG', '40 %', '30 %'],
      ['Fläche – Büro OG', '35 %', '35 %'],
      ['', '25 %', '25 %'],
    ])
    expect(rows[2].classes()).toContain('is-rest')
    expect(wrapper.find('.alloc-share-table thead').text()).toContain('ab 01.07.2026')
    expect(wrapper.find('.alloc-status-hint').exists()).toBe(true)
    expect(wrapper.findAll('.alloc-links a').map((a) => a.attributes('href'))).toEqual(['/analyses/row/501', '/analyses/row/711', '/analyses/row/721', '/analyses/row/731'])
  })

  it('previews and creates an allocation in the wizard', async () => {
    vi.useFakeTimers()
    const get = vi.fn(async (p: string) => {
      if (p === '/web/allocations?site=1') return { allocations: [] }
      if (p === '/web/allocations/areas?site=1') return { areas: [{ id: 601, name: 'Fläche – Büro EG', path: '', unit: 'm²', value: 120, validFrom: '2026-01-01' }], suggestions: [] }
      if (p === '/web/allocations/900') return ALLOCATION
      throw new Error('unexpected GET ' + p)
    })
    const post = vi.fn(async (p: string) => {
      if (p === '/web/allocations/preview') return { shares: [{ key: 't1', name: 'A', history: [{ validFrom: null, percent: 60 }] }], rest: { name: 'Rest / Allgemeinfläche', history: [{ validFrom: null, percent: 40 }] }, warnings: [], problems: [], objects: [{ action: 'CREATE', kind: 'Calculation', name: 'x', path: 'y' }] }
      if (p === '/web/allocations') return ALLOCATION
      throw new Error('unexpected POST ' + p)
    })
    const wrapper = await mountView(AllocationsView, { get, post })
    await wrapper.find('#alloc-site').setValue('1')
    await flushPromises()
    expect(wrapper.find('.alloc-empty').exists()).toBe(true)
    await wrapper.find('.alloc-new').trigger('click')
    await flushPromises()
    const dialog = document.body.querySelector('[role="dialog"]') as HTMLElement
    expect(dialog.querySelector('.alloc-missing')!.textContent).toContain('Der Name fehlt.')
    /* fill in: name, source (set through the draft by the picker in the app), percentage basis */
    const input = (sel: string, value: string) => {
      const el = dialog.querySelector(sel) as HTMLInputElement
      el.value = value
      el.dispatchEvent(new Event('input'))
    }
    input('input[type="text"]', 'Strom nach Prozent')
    ;(dialog.querySelector('input[value="PERCENT"]') as HTMLInputElement).click()
    await flushPromises()
    const texts = Array.from(dialog.querySelectorAll<HTMLInputElement>('.alloc-target input[type="text"]'))
    texts[0].value = 'A'
    texts[0].dispatchEvent(new Event('input'))
    texts[1].value = '60'
    texts[1].dispatchEvent(new Event('input'))
    ;(dialog.querySelectorAll('.alloc-remove-target')[1] as HTMLElement).click()
    await flushPromises()
    expect(dialog.querySelector('.alloc-missing')!.textContent).toContain('Die Quelle fehlt.')
    expect(post).not.toHaveBeenCalled()
    /* the source comes from the row picker */
    const picker = wrapper.findComponent({ name: 'AllocationWizard' })
    ;(picker.vm as unknown as { $: { setupState: { onPick: (l: unknown[]) => void } } }).$.setupState.onPick([{ node: { id: 501, name: 'Strom', unit: 'kWh' }, attribute: 'Value' }])
    await flushPromises()
    vi.advanceTimersByTime(500)
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/allocations/preview', { name: 'Strom nach Prozent', source: 501, basis: 'PERCENT', targets: [{ name: 'A', percent: 60 }] }, expect.anything())
    const cells = Array.from(dialog.querySelectorAll('.alloc-share-table tbody tr')).map((r) => Array.from(r.children).map((c) => c.textContent!.trim()).join(' '))
    expect(cells).toEqual(['A 60 %', 'Rest / Allgemeinfläche 40 %'])
    ;(dialog.querySelector('.alloc-save') as HTMLElement).click()
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/allocations', { name: 'Strom nach Prozent', source: 501, basis: 'PERCENT', targets: [{ name: 'A', percent: 60 }] })
    expect(wrapper.find('.edit-result').text()).toContain('wurde angelegt')
  })
})

describe('page "Gruppenvergleich"', () => {
  it('compares the chosen groups with chart and table', async () => {
    const get = vi.fn(async (p: string) => {
      if (p === '/web/groups?scope=1') {
        return { groups: [{ id: 5, name: 'Bürogebäude', medium: 'ELECTRICITY', unit: 'kWh', members: 2, rows: 3, status: 'OK' }, { id: 6, name: 'Produktionshallen', medium: 'ELECTRICITY', unit: 'kWh', members: 1, rows: 2, status: 'CHANGED' }] }
      }
      throw new Error('unexpected GET ' + p)
    })
    const post = vi.fn(async () => COMPARE)
    const wrapper = await mountView(GroupCompareView, { get, post })
    expect(wrapper.findAll('.grp-list li')).toHaveLength(2)
    expect(wrapper.find('.grp-list').text()).toContain('geändert')
    await wrapper.find('#grp-year').setValue('2025')
    await wrapper.find('form.grp-form').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/groups/compare', { groupIds: [5, 6], year: 2025, kind: 'CONSUMPTION', perArea: false })
    expect(wrapper.find('.vchart').exists()).toBe(true)
    const first = wrapper.findAll('.grp-table tbody tr')[0].findAll('td').map((c) => c.text())
    expect(first.slice(0, 4)).toEqual(['1.200', '1.000', '+200', '+20,0 %'])
    expect(first[4]).toContain('3.000')
    expect(first[4]).toContain('unvollständig')
    expect(wrapper.find('.grp-notes').text()).toContain('Strom Halle 2')
    /* one group only: not sent */
    await wrapper.findAll('.grp-list input[type="checkbox"]')[1].setValue(false)
    await wrapper.find('form.grp-form').trigger('submit')
    expect(post).toHaveBeenCalledTimes(1)
  })

  it('opens the editor of a changed group and synchronises it', async () => {
    const group = { id: 6, name: 'Produktionshallen', medium: 'ELECTRICITY', unit: 'kWh', members: [{ id: 10, kind: 'OBJECT', name: 'Halle 1' }], status: 'CHANGED', added: [77], removed: [], canWrite: true, canDelete: true, version: 'v1', resolved: [] }
    const get = vi.fn(async (p: string) => {
      if (p === '/web/groups?scope=1') return { groups: [{ id: 6, name: 'Produktionshallen', medium: 'ELECTRICITY', unit: 'kWh', members: 1, rows: 2, status: 'CHANGED' }] }
      if (p === '/web/groups/6') return group
      throw new Error('unexpected GET ' + p)
    })
    const post = vi.fn(async (p: string) => {
      if (p === '/web/groups/preview') return { rows: [{ id: 77, name: 'Strom Halle 1', unit: 'kWh', factor: 1, members: [10] }], unit: 'kWh', problems: [], notes: [], hiddenMembers: 0, aggregation: 'QUARTER_HOURLY' }
      if (p === '/web/groups/6/sync') return { ...group, status: 'OK', added: [] }
      throw new Error('unexpected POST ' + p)
    })
    const wrapper = await mountView(GroupCompareView, { get, post })
    await wrapper.find('.grp-edit').trigger('click')
    await flushPromises()
    const dialog = document.body.querySelector('[role="dialog"]') as HTMLElement
    expect(dialog.querySelector('.grp-status')!.textContent).toContain('1 neu')
    ;(dialog.querySelector('.grp-sync') as HTMLElement).click()
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/groups/6/sync', { version: 'v1' })
    expect(wrapper.find('.edit-result').text()).toContain('wurde gespeichert')
  })
})

describe('section "Einsparung" of an action', () => {
  const plan = { id: 3, name: 'Maßnahmenplan', site: { id: 1, name: 'Musterwerk', names: {} } } as unknown as ActionPlan
  const action = (over: Partial<Action> = {}) =>
    ({ id: 70, number: 'MW 001', title: 'Heizung erneuert', consumption: { diff: 2000, unit: 'kWh' }, doneDate: '2026-10-01T00:00:00+02:00', canWrite: true, version: 'v7', baseline: null, ...over }) as unknown as Action

  it('shows planned vs measured, the chart and the months', async () => {
    const get = vi.fn(async () => SAVINGS)
    const wrapper = await mountView(ActionSavings, { get }, { row: { plan, item: action({ baseline: { mode: 'MODEL', model: 31, row: null, measured: null, from: null, baselineMonths: 12, note: null } }) } })
    expect(get).toHaveBeenCalledWith('/web/actions/items/70/savings')
    const text = wrapper.find('.sav-figures').text()
    expect(text).toContain('2.000 kWh/a')
    expect(text).toContain('330 kWh')
    expect(text).toContain('Gas Verwaltung')
    expect(wrapper.find('.vchart').exists()).toBe(true)
    const rows = wrapper.findAll('.sav-table tbody tr')
    expect(rows).toHaveLength(3)
    expect(rows[2].text()).toContain('läuft noch')
    expect(wrapper.find('.sav-edit').text()).toBe('Basislinie bearbeiten …')
  })

  it('sets a baseline with a regression model of the site', async () => {
    const get = vi.fn(async (p: string) => {
      if (p.endsWith('/savings')) return { status: 'NO_BASELINE', months: [], planned: { diff: 2000 } }
      if (p === '/web/regression-models?site=1') return { models: [{ calc: 31, name: 'Gas Verwaltung', rSquared: 0.91 }] }
      throw new Error('unexpected GET ' + p)
    })
    const put = vi.fn(async () => action({ baseline: { mode: 'MODEL', model: 31, row: null, measured: null, from: null, baselineMonths: 12, note: '9-1' } }))
    const wrapper = await mountView(ActionSavings, { get, put }, { row: { plan, item: action() } })
    expect(wrapper.find('.sav-status').text()).toContain('Ohne Basislinie')
    await wrapper.find('.sav-edit').trigger('click')
    await flushPromises()
    await wrapper.find('form.sav-form').trigger('submit')
    expect(wrapper.find('.sav-problems').text()).toContain('Bitte ein Modell wählen.')
    await wrapper.find('.sav-form select').setValue('31')
    await wrapper.find('form.sav-form').trigger('submit')
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/actions/items/70', { version: 'v7', fields: { Baseline: { mode: 'MODEL', model: 31, from: null, writeNote: true } } })
    expect(wrapper.emitted('updated')).toHaveLength(1)
  })
})
