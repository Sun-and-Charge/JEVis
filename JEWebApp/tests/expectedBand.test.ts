/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  OUTSIDE_COLOR,
  bandDayLookup,
  bandDayText,
  bandDaysByRow,
  bandHint,
  bandPoints,
  bandTemperatureNote,
  bandsByRow,
  expectedSeries,
  localDate,
  outsidePoints,
  type Translate,
} from '../src/analysis/expected'
import { browserTimeZone } from '../src/analysis/settings'
import { buildChartViews } from '../src/analysis/model'
import { xyOption, type OptionContext } from '../src/analysis/options'
import type { AnalysisData, ExpectedBand } from '../src/api/analysis'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import AnalysisView from '../src/views/AnalysisView.vue'
import AlarmDetails from '../src/components/alarms/AlarmDetails.vue'
import { alarm } from './fixtures/alarms'
import { at, chart, config, data, row } from './fixtures/analysis'

/* Expected band ("Erwartungsbereich") of a row in the analysis view (docs/WEB-API.md "Anomaly detection"). */

const options: { option: Record<string, unknown> }[] = []
vi.mock('vue-echarts', () => ({
  default: defineComponent({
    name: 'VChart',
    props: ['option'],
    setup: (props) => () => {
      options.push({ option: props.option as Record<string, unknown> })
      return h('div', { class: 'vchart' })
    },
  }),
}))

const band = (overrides: Partial<ExpectedBand> = {}): ExpectedBand => ({
  row: 'a',
  status: 'OK',
  learning: false,
  fromRule: true,
  settings: { weeks: 8, sensitivity: 'MEDIUM' },
  points: [
    [at(1), 10, 8, 12],
    [at(2), 11, null, 13],
    [at(3), 9, 10, 7],
  ],
  ...overrides,
})

const ctx: OptionContext = { locale: 'de', labels: { noData: 'Keine Daten', noPermission: 'Keine Berechtigung', error: 'Fehler', count: 'Anzahl', expected: 'Erwartet' } }

describe('band points and series', () => {
  it('leaves out gaps and orders lower / upper', () => {
    expect(bandPoints(band())).toEqual([
      [at(1), 10, 8, 12],
      [at(3), 9, 7, 10],
    ])
    expect(bandPoints(null)).toEqual([])
  })

  it('hints while learning, without points and on errors', () => {
    expect(bandHint(undefined)).toBeNull()
    expect(bandHint({ state: 'loading' })).toBeNull()
    expect(bandHint({ state: 'ready', band: band() })).toBeNull()
    expect(bandHint({ state: 'ready', band: band({ learning: true }) })).toBe('learning')
    expect(bandHint({ state: 'ready', band: band({ points: [] }) })).toBe('learning')
    expect(bandHint({ state: 'ready', band: band({ status: 'NO_DATA', points: [] }) })).toBe('learning')
    expect(bandHint({ state: 'ready', band: band({ status: 'ERROR', points: [] }) })).toBe('error')
    expect(bandHint({ state: 'error' })).toBe('error')
    expect(Object.keys(bandsByRow({ a: { state: 'ready', band: band() }, b: { state: 'loading' }, c: { state: 'ready', band: band({ points: [] }) } }))).toEqual(['a'])
  })

  it('draws a transparent lower series, the stacked width as area and the dashed expected line', () => {
    const [lower, range, value] = expectedSeries({ key: 'a', name: 'Meter a', color: '#00538a', axis: 1 }, bandPoints(band()))
    expect(lower).toMatchObject({ type: 'line', stack: 'expected-a', name: 'Meter a', yAxisIndex: 1, silent: true, data: [[at(1), 8], [at(3), 7]] })
    expect(lower.areaStyle).toBeUndefined()
    expect(range).toMatchObject({ stack: 'expected-a', areaStyle: { color: '#00538a' }, data: [[at(1), 4], [at(3), 3]] })
    expect(value).toMatchObject({ lineStyle: { type: 'dashed', color: '#00538a' }, data: [[at(1), 10, 8, 12], [at(3), 9, 7, 10]] })
    expect(value.stack).toBeUndefined()
  })

  it('marks the shown values outside the band in red, only if there are any', () => {
    const points = bandPoints(band({ points: [[at(1), 10, 8, 12, 13], [at(2), 10, 8, 12, 11], [at(3), 10, 8, 12, 7], [at(4), 10, 8, 12, null]] }))
    expect(points[3]).toEqual([at(4), 10, 8, 12])
    expect(outsidePoints(points)).toEqual([[at(1), 13], [at(3), 7]])
    const series = expectedSeries({ key: 'a', name: 'Meter a', color: '#00538a', axis: 0 }, points)
    expect(series).toHaveLength(4)
    expect(series[2]).toMatchObject({ id: 'expected-a-outside', type: 'scatter', itemStyle: { color: OUTSIDE_COLOR }, data: [[at(1), 13], [at(3), 7]] })
    /* the dashed expected line stays last (tooltip) */
    expect(series[3]).toMatchObject({ id: 'expected-a-value' })
    expect(expectedSeries({ key: 'a', name: 'Meter a', color: '#00538a', axis: 0 }, bandPoints(band()))).toHaveLength(3)
  })

  it('adds the band behind the row in a chart with a time axis, with the band in the tooltip', () => {
    const cfg = config([chart(0, 'LINE', [row('a'), row('b')])])
    const answer: AnalysisData = data([
      {
        id: 0,
        rows: [
          { key: 'a', status: 'OK', unit: 'kWh', samples: [[at(1), 11, null], [at(3), 20, null]] },
          { key: 'b', status: 'OK', unit: 'kWh', samples: [[at(1), 1, null]] },
        ],
      },
    ])
    const view = buildChartViews(cfg, answer, '(kein Zugriff)')[0]
    const plain = xyOption(view, ctx).series as Record<string, unknown>[]
    const option = xyOption(view, { ...ctx, bands: bandsByRow({ a: { state: 'ready', band: band() } }) })
    const series = option.series as Record<string, unknown>[]
    expect(series).toHaveLength(plain.length + 3)
    expect(series.slice(-3).map((s) => s.id)).toEqual(['expected-a-lower', 'expected-a-range', 'expected-a-value'])
    expect(series.slice(-3).every((s) => (s.z as number) < 2)).toBe(true)
    /* the tooltip shows the expected value with its range */
    const formatter = (option.tooltip as { formatter: (p: unknown) => string }).formatter
    const html = formatter([
      { seriesIndex: 0, value: [at(1), 11, null], marker: '' },
      { seriesIndex: series.length - 1, value: [at(1), 10, 8, 12], marker: '' },
    ])
    expect(html).toContain('Erwartet: <b>10,00</b> kWh (8,00 – 12,00)')
    /* sorted values (load duration curve) get no band */
    const sorted = xyOption(view, { ...ctx, duration: { label: 'Stunden' }, bands: bandsByRow({ a: { state: 'ready', band: band() } }) })
    expect((sorted.series as unknown[]).length).toBe(plain.length)
  })
})

describe('temperature-adjusted band', () => {
  const tr: Translate = (key, params) => i18n.global.t(key, params ?? {})
  /* Intl separates number and percent sign with a no-break space in German */
  const plain = (text: string | null) => text?.replace(/\u00a0|\u202f/g, ' ') ?? null
  beforeEach(() => {
    i18n.global.locale.value = 'de'
  })

  it('notes the model with mode and R² in the locale format, only on a drawn band', () => {
    const adjusted = band({ temperature: { mode: 'HEATING', r2: 0.8712 } })
    expect(bandTemperatureNote({ state: 'ready', band: adjusted }, 'Meter a', 'de', tr)).toBe('Erwartungsbereich „Meter a“: temperaturbereinigt (Heizung, R² 0,87)')
    expect(bandTemperatureNote({ state: 'ready', band: band({ temperature: { mode: 'BOTH', r2: 0.5 } }) }, 'Meter a', 'de', tr)).toContain('(Heizung und Kühlung, R² 0,50)')
    i18n.global.locale.value = 'en'
    expect(bandTemperatureNote({ state: 'ready', band: band({ temperature: { mode: 'COOLING', r2: 0.4 } }) }, 'Meter a', 'en', tr)).toBe(
      'Expected range “Meter a”: temperature-adjusted (cooling, R² 0.40)',
    )
    /* no model, an unknown mode, learning, loading or errors: no note */
    expect(bandTemperatureNote({ state: 'ready', band: band() }, 'Meter a', 'de', tr)).toBeNull()
    expect(bandTemperatureNote({ state: 'ready', band: band({ temperature: { mode: 'NONE', r2: 0 } }) }, 'Meter a', 'de', tr)).toBeNull()
    expect(bandTemperatureNote({ state: 'ready', band: band({ learning: true, points: [], temperature: { mode: 'HEATING', r2: 0.9 } }) }, 'Meter a', 'de', tr)).toBeNull()
    expect(bandTemperatureNote({ state: 'loading' }, 'Meter a', 'de', tr)).toBeNull()
    expect(bandTemperatureNote(undefined, 'Meter a', 'de', tr)).toBeNull()
  })

  it('formats a day as daily mean and change of the expected values', () => {
    expect(plain(bandDayText({ date: '2026-01-12', factor: 1.18, temperature: 2.43 }, 'de', tr))).toBe('Tagesmittel 2,4 °C · erwartet +18 %')
    expect(plain(bandDayText({ date: '2026-07-02', factor: 0.9, temperature: 24 }, 'de', tr))).toBe('Tagesmittel 24,0 °C · erwartet -10 %')
    /* factor 1 (or rounded to 0 %): only the temperature; no temperature: only the factor */
    expect(plain(bandDayText({ date: '2026-04-02', factor: 1.002, temperature: -3.25 }, 'de', tr))).toBe('Tagesmittel -3,3 °C')
    expect(plain(bandDayText({ date: '2026-04-02', factor: 1.05, temperature: null }, 'de', tr))).toBe('erwartet +5 %')
    expect(bandDayText({ date: '2026-04-02', factor: 1, temperature: null }, 'de', tr)).toBeNull()
    expect(bandDayText(undefined, 'de', tr)).toBeNull()
    i18n.global.locale.value = 'en'
    expect(bandDayText({ date: '2026-01-12', factor: 1.18, temperature: 2.43 }, 'en', tr)).toBe('Daily mean 2.4 °C · expected +18%')
  })

  it('finds the day of a time stamp in the time zone of the request', () => {
    const ts = Date.parse('2026-01-12T23:30:00Z')
    expect(localDate(ts, 'UTC')).toBe('2026-01-12')
    expect(localDate(ts, 'Europe/Berlin')).toBe('2026-01-13')
    const adjusted = band({ days: [{ date: '2026-01-13', factor: 1.2, temperature: -1 }], temperature: { mode: 'HEATING', r2: 0.8 } })
    const lookup = bandDayLookup(adjusted, 'de', tr, 'Europe/Berlin')!
    expect(plain(lookup(ts))).toBe('Tagesmittel -1,0 °C · erwartet +20 %')
    expect(lookup(ts - 86_400_000)).toBeNull()
    expect(bandDayLookup(band(), 'de', tr)).toBeNull()
    expect(Object.keys(bandDaysByRow({ a: { state: 'ready', band: adjusted }, b: { state: 'ready', band: band() }, c: { state: 'loading' } }, 'de', tr))).toEqual(['a'])
  })

  it('shows the day in the band tooltip of the chart', () => {
    const cfg = config([chart(0, 'LINE', [row('a')])])
    const answer: AnalysisData = data([{ id: 0, rows: [{ key: 'a', status: 'OK', unit: 'kWh', samples: [[at(1), 11, null], [at(3), 20, null]] }] }])
    const view = buildChartViews(cfg, answer, '(kein Zugriff)')[0]
    const adjusted = band({ days: [{ date: localDate(at(1), 'UTC'), factor: 1.18, temperature: 2.4 }], temperature: { mode: 'HEATING', r2: 0.87 } })
    const states = { a: { state: 'ready' as const, band: adjusted } }
    const option = xyOption(view, { ...ctx, bands: bandsByRow(states), bandDays: bandDaysByRow(states, 'de', tr, 'UTC') })
    const series = option.series as Record<string, unknown>[]
    const formatter = (option.tooltip as { formatter: (p: unknown) => string }).formatter
    const html = plain(formatter([{ seriesIndex: series.length - 1, value: [at(1), 10, 8, 12], marker: '' }]))!
    expect(html).toContain('Erwartet: <b>10,00</b> kWh (8,00 – 12,00)</div><div style="color:#5b6576;margin-left:14px">Tagesmittel 2,4 °C · erwartet +18 %</div>')
    /* a day without an entry shows only the band */
    const other = formatter([{ seriesIndex: series.length - 1, value: [at(3), 9, 7, 10], marker: '' }])
    expect(other).not.toContain('Tagesmittel')
  })
})

describe('band in the analysis view (mocked API)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    i18n.global.locale.value = 'de'
    options.length = 0
  })

  async function mountView(expected: () => Promise<ExpectedBand>) {
    const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/analyses/:id', component: AnalysisView }] })
    await router.push({ path: '/analyses/1', query: { tf: 'LAST_MONTH', agg: 'HOURLY' } })
    const auth = useAuthStore()
    const get = vi.fn(async () => config([chart(0, 'LINE', [row('a'), row('b', { chartType: 'STACKED_AREA' })]), chart(1, 'PIE', [row('c')])]))
    const post = vi.fn(async (path: string) => {
      if (path.endsWith('/expected')) return expected()
      return data([
        {
          id: 0,
          rows: [
            { key: 'a', status: 'OK', unit: 'kWh', samples: [[at(1), 11, null], [at(3), 20, null]], stats: { min: 11, max: 20, avg: 15.5, sum: 31, count: 2 } },
            { key: 'b', status: 'OK', unit: 'kWh', samples: [[at(1), 1, null]], stats: { min: 1, max: 1, avg: 1, sum: 1, count: 1 } },
          ],
        },
        { id: 1, rows: [{ key: 'c', status: 'OK', pieValue: 5 }] },
      ])
    })
    Object.assign(auth.http, { get, post })
    const wrapper = mount(AnalysisView, { props: { id: 1 }, global: { plugins: [router, i18n] } })
    await flushPromises()
    return { wrapper, post, router }
  }

  /** series of the last drawn option of the time chart (its row "a" is series id "a") */
  const lastSeries = () => {
    const found = [...options].reverse().find((o) => ((o.option?.series as Record<string, unknown>[] | undefined) ?? []).some((s) => s.id === 'a'))
    return (found?.option.series ?? []) as Record<string, unknown>[]
  }

  it('loads the band of a row with the data request, draws it and reloads it with the time frame', async () => {
    const { wrapper, post, router } = await mountView(async () => band())
    const buttons = wrapper.findAll('button.row-band')
    /* only the line row of the time chart offers it (not the stacked row, not the pie) */
    expect(buttons).toHaveLength(1)
    expect(buttons[0].attributes('aria-pressed')).toBe('false')
    await buttons[0].trigger('click')
    await flushPromises()
    const call = post.mock.calls.find((c) => c[0] === '/web/analyses/1/expected') as unknown as [string, Record<string, unknown>]
    expect(call[1]).toMatchObject({ timeFrame: 'LAST_MONTH', aggregation: 'HOURLY', manipulation: 'NONE', from: null, to: null, row: 'a' })
    expect(typeof call[1].timeZone).toBe('string')
    expect(wrapper.find('button.row-band').attributes('aria-pressed')).toBe('true')
    expect(lastSeries().some((s) => s.id === 'expected-a-range')).toBe(true)

    /* another time frame: the band is loaded again with it */
    await router.replace({ query: { tf: 'LAST_7_DAYS', agg: 'HOURLY' } })
    await flushPromises()
    const calls = post.mock.calls.filter((c) => c[0] === '/web/analyses/1/expected') as unknown as [string, Record<string, unknown>][]
    expect(calls).toHaveLength(2)
    expect(calls[1][1]).toMatchObject({ timeFrame: 'LAST_7_DAYS', row: 'a' })

    /* off again: no band, no request */
    await wrapper.find('button.row-band').trigger('click')
    await flushPromises()
    expect(wrapper.find('button.row-band').attributes('aria-pressed')).toBe('false')
    expect(lastSeries().some((s) => String(s.id).startsWith('expected-'))).toBe(false)
  })

  it('shows a hint while the rule still learns', async () => {
    const { wrapper } = await mountView(async () => band({ learning: true, points: [] }))
    await wrapper.find('button.row-band').trigger('click')
    await flushPromises()
    expect(wrapper.find('.band-hint').text()).toBe('Erwartungsbereich „Meter a“: lernt noch (zu wenig Verlauf)')
    expect(wrapper.find('.band-temperature').exists()).toBe(false)
  })

  it('notes a temperature-adjusted band under the chart', async () => {
    const { wrapper } = await mountView(async () => band({ temperature: { mode: 'HEATING', r2: 0.87 }, days: [] }))
    expect(wrapper.find('.band-temperature').exists()).toBe(false)
    await wrapper.find('button.row-band').trigger('click')
    await flushPromises()
    expect(wrapper.find('.band-temperature').text()).toBe('Erwartungsbereich „Meter a“: temperaturbereinigt (Heizung, R² 0,87)')
  })
})

describe('band in the alarm detail', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    i18n.global.locale.value = 'de'
    options.length = 0
  })

  const ts = Date.parse('2026-11-10T14:15:00.000+01:00')
  const H = 3_600_000

  async function mountDetail(type: string, expected: () => Promise<ExpectedBand>) {
    const get = vi.fn(async (path: string) => {
      if (path.startsWith('/web/rows/8100/samples')) return { unit: 'kWh', samples: [[ts - H, 5, null], [ts, 9, null], [ts + H, 6, null]], truncated: false }
      if (path.startsWith('/web/rows/8100/expected')) return expected()
      throw new Error('unexpected ' + path)
    })
    Object.assign(useAuthStore().http, { get })
    const wrapper = mount(AlarmDetails, { props: { alarm: alarm('a1', { type, typeName: 'Erwartungswert (Verlauf)' }) }, global: { plugins: [i18n] } })
    await flushPromises()
    return { wrapper, get }
  }

  const chartSeries = () => (options[options.length - 1]?.option.series ?? []) as Record<string, unknown>[]

  it('loads the band of a pattern alarm for the period of the chart and draws it', async () => {
    const { get } = await mountDetail('PATTERN', async () =>
      band({ row: '8100', points: [[ts - H, 5, 4, 6], [ts, 5, 4, 6], [ts + H, 5, 4, 6]] }),
    )
    const path = get.mock.calls.map((c) => c[0] as string).find((p) => p.startsWith('/web/rows/8100/expected'))!
    const q = new URL(path, 'http://x').searchParams
    expect(Date.parse(q.get('from')!)).toBe(ts - 86_400_000)
    expect(Date.parse(q.get('to')!)).toBe(ts + 86_400_000)
    expect(q.get('timeZone')).toBeTruthy()
    const series = chartSeries()
    expect(series.map((s) => s.id).slice(1)).toEqual(['expected-row-lower', 'expected-row-range', 'expected-row-value'])
    const formatter = (options[options.length - 1].option.tooltip as { formatter: (p: unknown) => string }).formatter
    const html = formatter([
      { seriesIndex: 0, value: [ts, 9] },
      { seriesIndex: 3, value: [ts, 5, 4, 6] },
    ])
    expect(html).toContain('Strom - Gesamt: <b>9</b> kWh')
    expect(html).toContain('Erwartet: <b>5</b> kWh (4 – 6)')
  })

  it('notes the temperature model and shows the day in the tooltip', async () => {
    const day = localDate(ts, browserTimeZone())
    const { wrapper } = await mountDetail('PATTERN_DAY', async () =>
      band({
        row: '8100',
        points: [[ts - H, 5, 4, 6], [ts, 5, 4, 6], [ts + H, 5, 4, 6]],
        temperature: { mode: 'COOLING', r2: 0.62 },
        days: [{ date: day, factor: 1.25, temperature: 27.5 }],
      }),
    )
    expect(wrapper.find('.alarm-band-hint').text()).toBe('Erwartungsbereich „Strom - Gesamt“: temperaturbereinigt (Kühlung, R² 0,62)')
    const formatter = (options[options.length - 1].option.tooltip as { formatter: (p: unknown) => string }).formatter
    const html = formatter([
      { seriesIndex: 0, value: [ts, 9] },
      { seriesIndex: 3, value: [ts, 5, 4, 6] },
    ]).replace(/\u00a0|\u202f/g, ' ')
    expect(html).toContain('Tagesmittel 27,5 °C · erwartet +25 %')
  })

  it('shows the hint while the rule learns (also for daily total alarms)', async () => {
    const { wrapper } = await mountDetail('PATTERN_DAY', async () => band({ learning: true, points: [] }))
    expect(wrapper.find('.alarm-band-hint').text()).toBe('Erwartungsbereich „Strom - Gesamt“: lernt noch (zu wenig Verlauf)')
    expect(chartSeries()).toHaveLength(1)
  })

  it('other alarm types request no band', async () => {
    const { get, wrapper } = await mountDetail('L1', async () => band())
    expect(get.mock.calls.some((c) => String(c[0]).includes('/expected'))).toBe(false)
    expect(wrapper.find('.alarm-band-hint').exists()).toBe(false)
    expect(chartSeries()).toHaveLength(1)
  })
})
