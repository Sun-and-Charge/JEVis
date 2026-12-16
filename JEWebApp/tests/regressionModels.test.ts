/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Sample } from '../src/api/analysis'
import { HttpError } from '../src/api/http'
import { modelOf, modelsForRows, type RegressionModelInfo } from '../src/api/regressionModels'
import { buildChartViews, type ChartView } from '../src/analysis/model'
import { aggregationOfSamples, deviation, exclusiveEndDate, formProblems, isoDate, modelAggregation, modelsInChart, monthlyTable, periodOf, type ModelForm } from '../src/analysis/modelRows'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import ModelPanel from '../src/components/analysis/ModelPanel.vue'
import RegressionSummary from '../src/components/analysis/RegressionSummary.vue'
import { chart, config, data, row } from './fixtures/analysis'

vi.mock('vue-echarts', () => ({ default: defineComponent({ name: 'VChart', props: ['option'], setup: () => () => h('div', { class: 'vchart' }) }) }))

/* Item 04 A: regression model rows in the web app (API normalisers, deviation/CUSUM/monthly table, save dialog, model panel). */

const ZONE = 'Europe/Berlin'
const day = (d: string) => Date.parse(d + 'T00:00:00+01:00')

const MODEL = {
  calc: 500,
  name: 'Gas-Modell',
  target: 21,
  drivers: [{ id: 31, identifier: 'x1' }],
  aggregation: 'DAILY',
  period: { mode: 'FIXED', from: '2025-01-01', to: '2026-01-01' },
  coefficients: [5, 2],
  n: 365,
  rSquared: 0.987,
  cvRmse: 0.042,
  fittedAt: '2026-12-15T10:00:00+01:00',
  fittedBy: 'demo',
  version: '2026-12-15T10:00:00+01:00',
  canWrite: true,
  outputRows: { '600': 'EXPECTED', '601': 'EXPECTED', '602': 'DEVIATION', '603': 'DEVIATION' },
  targetRows: [21, 20],
}

function modelChart(kind: string, rows: { key: string; objectId: number; role?: string; samples: [number, number, null][] }[]): ChartView {
  const [view] = buildChartViews(
    config([chart(0, kind, rows.map((r) => row(r.key, { objectId: r.objectId, name: 'Reihe ' + r.key, bubbleType: r.role ?? 'NONE' })))]),
    data([{ id: 0, rows: rows.map((r) => ({ key: r.key, status: 'OK', samples: r.samples })) }]),
    '(kein Zugriff)',
  )
  return view
}

describe('model rows: logic', () => {
  it('normalises model answers tolerantly', () => {
    const m = modelOf({ ...MODEL, outputRows: { '600': 'EXPECTED', '9': 'OTHER' }, targetRows: [21, 'x'] })
    expect(m.outputRows).toEqual({ '600': 'EXPECTED' })
    expect(m.targetRows).toEqual([21])
    expect(m.changed).toBeNull()
    expect(modelOf(null).calc).toBe(0)
    expect(modelOf({ period: { mode: 'RELATIVE', months: 12 } }).period).toMatchObject({ mode: 'RELATIVE', months: 12 })
  })

  it('asks the server only for real row ids', async () => {
    const get = vi.fn(async () => ({ models: [MODEL] }))
    expect(await modelsForRows({ get } as never, [], 'de')).toEqual([])
    expect(get).not.toHaveBeenCalled()
    const list = await modelsForRows({ get } as never, [21, 21, 600, 0], 'de')
    expect(get).toHaveBeenCalledWith('/web/regression-models?row=21&row=600&lang=de')
    expect(list[0].name).toBe('Gas-Modell')
  })

  it('finds the models of a chart by target and output rows', () => {
    const models = [modelOf(MODEL)]
    const view = modelChart('LINE', [
      { key: 'a', objectId: 20, samples: [] },
      { key: 'b', objectId: 601, samples: [] },
    ])
    const [entry] = modelsInChart(view.rows, models)
    expect(entry.measured?.key).toBe('a')
    expect(entry.expected?.key).toBe('b')
    expect(modelsInChart(modelChart('LINE', [{ key: 'c', objectId: 77, samples: [] }]).rows, models)).toEqual([])
    const onlyDeviation = modelsInChart(modelChart('LINE', [{ key: 'd', objectId: 602, samples: [] }]).rows, models)
    expect(onlyDeviation[0].measured).toBeNull()
    expect(onlyDeviation[0].expected).toBeNull()
  })

  it('computes deviation, CUSUM and the monthly table', () => {
    const measured: [number, number | null, null][] = [
      [day('2026-01-30'), 10, null],
      [day('2026-01-31'), 12, null],
      [day('2026-02-01'), 8, null],
      [day('2026-02-02'), null, null],
    ]
    const expected: [number, number, null][] = [
      [day('2026-01-30'), 11, null],
      [day('2026-01-31'), 10, null],
      [day('2026-02-01'), 10, null],
      [day('2026-02-02'), 10, null],
    ]
    const points = deviation(measured as never, expected)
    expect(points.map((p) => p.delta)).toEqual([-1, 2, -2])
    expect(points.map((p) => p.cusum)).toEqual([-1, 1, -1])
    const months = monthlyTable(points, ZONE)
    expect(months).toEqual([
      { month: '2026-01', measured: 22, expected: 21, delta: 1, deltaPercent: 1 / 21, cusum: 1 },
      { month: '2026-02', measured: 8, expected: 10, delta: -2, deltaPercent: -0.2, cusum: -1 },
    ])
    expect(monthlyTable(deviation([[day('2026-03-01'), 1, null]], [[day('2026-03-01'), 0, null]]), ZONE)[0].deltaPercent).toBeNull()
  })

  it('checks the form and builds the period', () => {
    const form: ModelForm = { name: ' Modell ', aggregation: 'DAILY', mode: 'FIXED', from: '2025-01-01', to: '2026-01-01', count: 12, unit: 'months' }
    expect(formProblems(form, true)).toEqual([])
    expect(periodOf(form)).toEqual({ mode: 'FIXED', from: '2025-01-01', to: '2026-01-01' })
    expect(formProblems({ ...form, name: '  ' }, true)).toEqual(['name'])
    expect(formProblems({ ...form, name: '  ' }, false)).toEqual([])
    expect(formProblems({ ...form, name: 'x'.repeat(101) }, true)).toEqual(['nameLength'])
    expect(formProblems({ ...form, aggregation: '' }, true)).toEqual(['aggregation'])
    expect(formProblems({ ...form, to: '2024-01-01' }, true)).toEqual(['order'])
    expect(formProblems({ ...form, from: '' }, true)).toEqual(['dates'])
    const relative: ModelForm = { ...form, mode: 'RELATIVE', count: 3, unit: 'weeks' }
    expect(formProblems(relative, true)).toEqual([])
    expect(periodOf(relative)).toEqual({ mode: 'RELATIVE', weeks: 3 })
    expect(formProblems({ ...relative, count: 0 }, true)).toEqual(['count'])
    expect(formProblems({ ...relative, count: 1.5 }, true)).toEqual(['count'])
    expect(formProblems({ ...relative, count: 600 }, true)).toEqual(['count'])
    expect(modelAggregation('MONTHLY')).toBe('MONTHLY')
    expect(modelAggregation('HOURLY')).toBeNull()
    expect(isoDate(Date.parse('2025-12-31T23:30:00Z'), ZONE)).toBe('2026-01-01')
  })
})

/* ---- components ---- */

type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []
const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : '')).replace(/\?$/, '')

function install(http: Partial<Record<'get' | 'post', Fn>>) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'demo' }
  const wrapped: Record<string, unknown> = {}
  for (const [k, fn] of Object.entries(http)) wrapped[k] = (p: string, ...rest: unknown[]) => (fn as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest)
  Object.assign(auth.http, wrapped)
}

const dialog = () => document.body.querySelector<HTMLElement>('[role="dialog"]')
const buttonByText = (root: ParentNode, text: string) => Array.from(root.querySelectorAll('button')).find((b) => b.textContent!.trim() === text)
const click = async (el: Element | null | undefined) => {
  ;(el as HTMLElement).click()
  await flushPromises()
}
const typeInto = async (el: Element | null | undefined, value: string, event = 'input') => {
  const input = el as HTMLInputElement | HTMLSelectElement
  input.value = value
  input.dispatchEvent(new Event(event))
  await flushPromises()
}

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

function regressionView(): ChartView {
  const n = 12
  const x = Array.from({ length: n }, (_, i) => (i * 7) % 11)
  return modelChart('REGRESSION', [
    { key: 'y', objectId: 20, role: 'Y', samples: x.map((v, i) => [i + 1, 5 + 2 * v + (i % 3) * 0.1, null]) },
    { key: 'x', objectId: 31, role: 'X', samples: x.map((v, i) => [i + 1, v, null]) },
  ])
}

describe('model rows: save dialog', () => {
  it('previews and creates a model from the regression of the chart', async () => {
    const fit = { ok: true, period: { from: '2026-01-01', to: '2026-02-01' }, coefficients: [5, 2], p: [0, 0], n: 31, rSquared: 0.99, adjustedRSquared: 0.99, cvRmse: 0.01, expression: '5 + 2 * #{x1}' }
    const post = vi.fn(async (p: string) => (p === '/web/regression-models/preview' ? fit : { ...MODEL, calc: 501 }))
    install({ post })
    const wrapper = mount(RegressionSummary, {
      props: { chart: regressionView(), canSave: true, aggregation: 'DAILY', from: day('2026-01-01'), to: day('2026-02-01'), timeZone: ZONE },
      global: { plugins: [i18n] },
      attachTo: document.body,
    })
    mounted.push(wrapper)
    await click(buttonByText(wrapper.element, 'Als Modell speichern …'))
    const d = dialog()!
    expect(d.querySelector<HTMLInputElement>('.model-name')!.value).toBe('Reihe y')
    expect(d.querySelector<HTMLSelectElement>('.model-aggregation')!.value).toBe('DAILY')
    expect(d.querySelector<HTMLInputElement>('.model-from')!.value).toBe('2026-01-01')
    expect(d.querySelector<HTMLInputElement>('.model-to')!.value).toBe('2026-02-01')

    await typeInto(d.querySelector('.model-name'), 'Gas-Modell')
    await click(d.querySelector('.model-preview'))
    expect(post).toHaveBeenCalledWith('/web/regression-models/preview', {
      name: 'Gas-Modell',
      target: 20,
      drivers: [31],
      aggregation: 'DAILY',
      period: { mode: 'FIXED', from: '2026-01-01', to: '2026-02-01' },
    })
    expect(d.querySelector('.model-fit')!.textContent).toContain('5 + 2 * #{x1}')

    /* relative period */
    await click(d.querySelectorAll<HTMLInputElement>('input[type="radio"]')[1])
    await typeInto(d.querySelector('.model-count'), '6')
    await click(d.querySelector('.model-save'))
    expect(post).toHaveBeenLastCalledWith('/web/regression-models', expect.objectContaining({ period: { mode: 'RELATIVE', months: 6 } }))
    expect(wrapper.emitted('created')).toHaveLength(1)
    expect(dialog()).toBeNull()
  })

  it('shows server messages and offers nothing without the right to save', async () => {
    const post = vi.fn(async () => {
      throw new HttpError(400, JSON.stringify({ messages: ['A model named "Gas-Modell" exists already'] }))
    })
    install({ post })
    const wrapper = mount(RegressionSummary, {
      props: { chart: regressionView(), canSave: true, aggregation: 'HOURLY', from: day('2026-01-01'), to: day('2026-02-01'), timeZone: ZONE },
      global: { plugins: [i18n] },
      attachTo: document.body,
    })
    mounted.push(wrapper)
    expect(wrapper.text()).toContain('Tipp: Mit der Aggregation Tag')
    await click(buttonByText(wrapper.element, 'Als Modell speichern …'))
    const d = dialog()!
    expect(d.querySelector<HTMLButtonElement>('.model-save')!.disabled).toBe(true)
    await typeInto(d.querySelector('.model-aggregation'), 'MONTHLY', 'change')
    await click(d.querySelector('.model-save'))
    expect(d.textContent).toContain('exists already')

    const plain = mount(RegressionSummary, { props: { chart: regressionView() }, global: { plugins: [i18n] } })
    mounted.push(plain)
    expect(buttonByText(plain.element, 'Als Modell speichern …')).toBeUndefined()
  })
})

describe('model rows: panel', () => {
  function entry(model: RegressionModelInfo) {
    const view = modelChart('LINE', [
      { key: 'm', objectId: 20, samples: [[day('2026-01-30'), 10, null], [day('2026-02-01'), 8, null]] },
      { key: 'e', objectId: 600, samples: [[day('2026-01-30'), 11, null], [day('2026-02-01'), 10, null]] },
    ])
    return modelsInChart(view.rows, [model])[0]
  }

  it('notes changed data, recalculates and shows the monthly table', async () => {
    let version = MODEL.version
    const get = vi.fn(async () => ({ ...MODEL, version, changed: version === MODEL.version, current: { from: '2025-01-01', to: '2026-01-01' } }))
    const post = vi.fn(async (_p: string, body: { version: string }) => {
      expect(body.version).toBe(MODEL.version)
      version = '2026-12-15T11:00:00+01:00'
      return { ...MODEL, version }
    })
    install({ get, post })
    const wrapper = mount(ModelPanel, { props: { entry: entry(modelOf(MODEL)), timeZone: ZONE }, global: { plugins: [i18n] }, attachTo: document.body })
    mounted.push(wrapper)
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/web/regression-models/500')
    expect(wrapper.text()).toContain('Modell: Gas-Modell')
    expect(wrapper.find('.model-changed').exists()).toBe(true)
    expect(wrapper.find('.vchart').exists()).toBe(true)
    /* axis numbers and tooltip in German format like the table, not ECharts' 6,000 */
    const option = wrapper.findComponent({ name: 'VChart' }).props('option') as {
      yAxis: { axisLabel: { formatter: (v: number) => string } }[]
      tooltip: { valueFormatter: (v: unknown) => string }
    }
    expect(option.yAxis[0].axisLabel.formatter(6000)).toBe('6.000')
    expect(option.yAxis[1].axisLabel.formatter(-14000)).toBe('-14.000')
    expect(option.tooltip.valueFormatter(5513.25)).toMatch(/^5\.513,3/)

    await click(buttonByText(wrapper.element, 'Monatstabelle'))
    const rows = wrapper.findAll('.model-table tbody tr')
    expect(rows.map((r) => r.find('th').text())).toEqual(['2026-01', '2026-02'])
    expect(rows[1].text()).toContain('-20,0 %')

    await click(wrapper.find('.model-refit').element)
    expect(post).toHaveBeenCalledWith('/web/regression-models/500/refit', { version: MODEL.version })
    expect(wrapper.text()).toContain('Das Modell wurde neu berechnet')
    expect(wrapper.find('.model-changed').exists()).toBe(false)
    expect(wrapper.emitted('refitted')).toHaveLength(1)
  })

  it('reloads on a conflict and asks for both rows', async () => {
    const get = vi.fn(async () => ({ ...MODEL, changed: true }))
    const post = vi.fn(async () => {
      throw new HttpError(409, '{}')
    })
    install({ get, post })
    const wrapper = mount(ModelPanel, { props: { entry: entry(modelOf(MODEL)), timeZone: ZONE }, global: { plugins: [i18n] }, attachTo: document.body })
    mounted.push(wrapper)
    await flushPromises()
    await click(wrapper.find('.model-refit').element)
    expect(wrapper.text()).toContain('inzwischen geändert')
    expect(get).toHaveBeenCalledTimes(2)

    install({ get: vi.fn(async () => ({ ...MODEL, changed: true, canWrite: false })) })
    const view = modelChart('LINE', [{ key: 'd', objectId: 602, samples: [] }])
    const lone = mount(ModelPanel, { props: { entry: modelsInChart(view.rows, [modelOf({ ...MODEL, canWrite: false })])[0], timeZone: ZONE }, global: { plugins: [i18n] } })
    mounted.push(lone)
    await flushPromises()
    expect(lone.find('.model-missing').exists()).toBe(true)
    expect(lone.find('.model-refit').exists()).toBe(false)
  })
})

describe('exclusiveEndDate', () => {
  it('ends on the day after the last day of the view', () => {
    const tz = 'Europe/Berlin'
    expect(exclusiveEndDate(Date.parse('2026-11-30T23:59:59+01:00'), tz)).toBe('2026-12-01')
    expect(exclusiveEndDate(Date.parse('2026-12-01T00:00:00+01:00'), tz)).toBe('2026-12-01')
    expect(exclusiveEndDate(Date.parse('2026-03-29T12:00:00+02:00'), tz)).toBe('2026-03-30')
  })
})

describe('default model aggregation from the values', () => {
  const at = (iso: string[]): Sample[] => iso.map((d, i) => [Date.parse(d), i, null])

  it('takes day, week or month from the typical spacing, DST and month lengths included', () => {
    expect(aggregationOfSamples(at(['2026-03-28T00:00:00+01:00', '2026-03-29T00:00:00+01:00', '2026-03-30T00:00:00+02:00']))).toBe('DAILY')
    expect(aggregationOfSamples(at(['2026-01-05T00:00:00+01:00', '2026-01-12T00:00:00+01:00', '2026-01-19T00:00:00+01:00']))).toBe('WEEKLY')
    expect(aggregationOfSamples(at(['2026-01-01T00:00:00+01:00', '2026-02-01T00:00:00+01:00', '2026-03-01T00:00:00+01:00', '2026-04-01T00:00:00+02:00']))).toBe('MONTHLY')
  })

  it('gives nothing for 15-minute values or a single value', () => {
    expect(aggregationOfSamples(at(['2026-01-01T00:00:00+01:00', '2026-01-01T00:15:00+01:00', '2026-01-01T00:30:00+01:00']))).toBeNull()
    expect(aggregationOfSamples(at(['2026-01-01T00:00:00+01:00']))).toBeNull()
    expect(aggregationOfSamples([])).toBeNull()
  })
})
