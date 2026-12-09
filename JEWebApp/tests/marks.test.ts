/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { ValueMark } from '../src/api/analysis'
import { asMark, estimatedShareText, isEstimated, markOf, marksByTime, markTag, sharePercent, valueTitle } from '../src/analysis/marks'
import { buildChartViews, type ChartView } from '../src/analysis/model'
import { chartOption, ESTIMATED_DECAL, markedData, type OptionContext } from '../src/analysis/options'
import { buildTimeTable } from '../src/analysis/table'
import DataTable from '../src/components/analysis/DataTable.vue'
import SummaryTable from '../src/components/analysis/SummaryTable.vue'
import TableWidget from '../src/components/dashboard/TableWidget.vue'
import TextWidget from '../src/components/dashboard/TextWidget.vue'
import EstimatedTag from '../src/components/marks/EstimatedTag.vue'
import RegisterDetails from '../src/components/registers/RegisterDetails.vue'
import { useAuthStore } from '../src/stores/auth'
import { baseData } from './fixtures/registers'
import { i18n } from '../src/i18n'
import { at, chart, config, data, row } from './fixtures/analysis'
import { drow, widget } from './fixtures/dashboard'

/* R12 marks of estimated values (neutral data only) */

const SPLIT: ValueMark = { est: 0.38, kinds: ['split'], text: '38 % anteilig aus Ablesungen verteilt' }
const USER: ValueMark = { est: 0, kinds: ['user'], text: 'Manuell geänderter Wert' }
const ctx: OptionContext = { locale: 'de', labels: { noData: 'Keine Daten', noPermission: 'Keine Berechtigung', error: 'Fehler', count: 'Anzahl' } }
type Any = any

function views(type: string, samples: unknown[], est?: number): ChartView[] {
  return buildChartViews(
    config([chart(0, type, [row('a')])]),
    data([{ id: 0, rows: [{ key: 'a', status: 'OK', unit: 'kWh', samples: samples as never, stats: { min: 1, max: 4, avg: 2, sum: 10, count: 3, ...(est ? { est } : {}) } }] }]),
    '–',
  )
}

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})

describe('marks', () => {
  it('reads only valid marks from the 4th tuple element', () => {
    expect(markOf([at(1), 5, 'split(38)', SPLIT])).toEqual(SPLIT)
    expect(markOf([at(1), 5, 'split(38)'])).toBeNull()
    expect(asMark({ est: 'x', text: 'a' })).toBeNull()
    expect(asMark({ est: 2, text: 'a' })).toEqual({ est: 1, kinds: [], text: 'a' })
    expect(isEstimated(SPLIT)).toBe(true)
    expect(isEstimated(USER)).toBe(false)
  })

  it('formats the share and the tag texts', () => {
    expect(sharePercent(0.38, 'de')).toBe('38 %')
    expect(sharePercent(0.002, 'de')).toBe('1 %')
    const t = i18n.global.t as never
    expect(markTag(SPLIT, 'de', t)).toBe('geschätzt 38 %')
    expect(markTag(USER, 'de', t)).toBe('markiert')
    expect(estimatedShareText(0.233, 'de', t)).toBe('davon geschätzt 23 %')
    expect(estimatedShareText(0, 'de', t)).toBeNull()
    expect(estimatedShareText(undefined, 'de', t)).toBeNull()
    i18n.global.locale.value = 'en'
    expect(markTag(SPLIT, 'en', i18n.global.t as never)).toBe('estimated 38 %')
  })

  it('uses the mark text instead of raw note tokens, keeps other notes', () => {
    expect(valueTitle('split(38)', SPLIT)).toBe(SPLIT.text)
    expect(valueTitle('Ablesung vor Ort', null)).toBe('Ablesung vor Ort')
    expect(valueTitle(null, null)).toBeUndefined()
  })

  it('collects the marks by time stamp and in the time table', () => {
    const samples = [[at(1), 5, null], [at(2), 6, 'split(38)', SPLIT]] as [number, number, string | null, ValueMark?][]
    expect([...marksByTime(samples).keys()]).toEqual([at(2)])
    const table = buildTimeTable([{ samples }])
    expect(table.marks[0]).toEqual([null, SPLIT])
  })
})

describe('chart options', () => {
  it('draws estimated bars lighter and hatched, unmarked values stay tuples', () => {
    const [view] = views('COLUMN', [[at(1), 4, null], [at(2), 6, 'split(38)', SPLIT], [at(3), 2, 'userValue', USER]])
    const option = chartOption(view, ctx) as Any
    const items = option.series[0].data
    expect(items[0]).toEqual([at(1), 4, null])
    expect(items[1]).toEqual({ value: [at(2), 6, 'split(38)'], itemStyle: { opacity: 0.55, decal: ESTIMATED_DECAL } })
    expect(items[2]).toEqual([at(3), 2, 'userValue'])
  })

  it('draws estimated line points hollow', () => {
    const items = markedData([[at(1), 4, null], [at(2), 6, null]], new Map([[at(2), SPLIT]]), 'line') as Any[]
    expect(items[1]).toMatchObject({ symbol: 'emptyCircle' })
    const [view] = views('LINE', [[at(1), 4, null], [at(2), 6, 'split(38)', SPLIT]])
    expect((chartOption(view, ctx) as Any).series[0].data[1].symbol).toBe('emptyCircle')
  })

  it('shows the mark text in the tooltip instead of the raw tokens', () => {
    const [view] = views('LINE', [[at(1), 4, null], [at(2), 6, 'split(38)', SPLIT]])
    const option = chartOption(view, ctx) as Any
    const html: string = option.tooltip.formatter([{ seriesIndex: 0, value: [at(2), 6, 'split(38)'], axisValue: at(2), marker: '' }])
    expect(html).toContain(SPLIT.text)
    expect(html).not.toContain('split(38)')
    const plain: string = option.tooltip.formatter([{ seriesIndex: 0, value: [at(1), 4, null], axisValue: at(1), marker: '' }])
    expect(plain).not.toContain('anteilig')
  })

  it('adds the estimated share to the legend when the context asks for it', () => {
    const [view] = views('LINE', [[at(1), 4, null]], 0.23)
    const plain = chartOption(view, ctx) as Any
    expect(plain.legend.formatter('Meter a')).toBe('Meter a')
    const withShare = chartOption(view, { ...ctx, estimatedShare: (est) => `davon geschätzt ${Math.round(est * 100)} %` }) as Any
    expect(withShare.legend.formatter('Meter a')).toBe('Meter a {est|(davon geschätzt 23 %)}')
  })
})

describe('components', () => {
  it('EstimatedTag has text, not only colour', () => {
    const w = mount(EstimatedTag, { props: { mark: SPLIT }, global: { plugins: [i18n] } })
    expect(w.text()).toBe('geschätzt 38 %: 38 % anteilig aus Ablesungen verteilt')
    expect(w.attributes('title')).toBe(SPLIT.text)
    const marked = mount(EstimatedTag, { props: { mark: USER }, global: { plugins: [i18n] } })
    expect(marked.classes()).toContain('is-marked')
  })

  it('the analysis table tags estimated values and titles them with the mark text', () => {
    const [view] = views('TABLE', [[at(1), 4, 'Ablesung vor Ort'], [at(2), 6, 'split(38)', SPLIT]])
    const w = mount(DataTable, { props: { chart: view, ctx }, global: { plugins: [i18n] } })
    const cells = w.findAll('tbody td')
    expect(cells[0].attributes('title')).toBe('Ablesung vor Ort')
    expect(cells[0].find('.est-tag').exists()).toBe(false)
    expect(cells[1].attributes('title')).toBe(SPLIT.text)
    expect(cells[1].find('.est-tag').text()).toContain('geschätzt 38 %')
    expect(cells[1].find('.est-value').exists()).toBe(true)
  })

  it('the statistics show the estimated share', () => {
    const [view] = views('LINE', [[at(1), 4, null]], 0.23)
    const w = mount(SummaryTable, { props: { chart: view, ctx }, global: { plugins: [i18n] } })
    expect(w.find('.est-share').text()).toBe('davon geschätzt 23 %')
    const [none] = views('LINE', [[at(1), 4, null]])
    expect(mount(SummaryTable, { props: { chart: none, ctx }, global: { plugins: [i18n] } }).find('.est-share').exists()).toBe(false)
  })

  it('dashboard table and value widgets tag an estimated value', () => {
    const wctx = { dashboardId: 7, locale: 'de', scale: 1, values: new Map(), data: null, state: {}, shown: null, chart: ctx, now: at(2) } as never
    const table = mount(TableWidget, {
      props: { widget: widget('1', 'Table', { rows: [drow('a'), drow('b')] }), data: { rows: [{ key: 'a', status: 'OK', value: 10, mark: SPLIT }, { key: 'b', status: 'OK', value: 2 }] }, ctx: wctx },
      global: { plugins: [i18n] },
    })
    const tags = table.findAll('.est-tag')
    expect(tags).toHaveLength(1)
    expect(tags[0].attributes('title')).toBe(SPLIT.text)
    const value = mount(TextWidget, {
      props: { widget: widget('2', 'Value', { rows: [drow('a')] }), data: { rows: [{ key: 'a', status: 'OK', value: 10, mark: SPLIT }] }, ctx: wctx },
      global: { plugins: [i18n] },
    })
    expect(value.find('.est-tag').text()).toContain('geschätzt 38 %')
  })

  it('the row history of the meter pages tags marked values and asks for the texts in the app language', async () => {
    const history = { unit: 'kWh', rowId: 5100, samples: [
      { timestamp: '2026-11-02T00:00:00.000+01:00', value: 46, note: 'gap(Default)', mark: { est: 1, kinds: ['gap'], text: 'Lücke gefüllt (Vorgabewert)' } },
      { timestamp: '2026-11-01T00:00:00.000+01:00', value: 45, note: null },
    ] }
    const get = vi.fn(async () => history)
    Object.assign(useAuthStore().http, { get })
    const w = mount(RegisterDetails, { props: { kind: 'basedata', row: baseData(5100), columns: [], today: '2026-11-12' }, global: { plugins: [i18n] } })
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/web/registers/objects/5100/history?limit=12&lang=de')
    const tags = w.findAll('.reg-history .est-tag')
    expect(tags).toHaveLength(1)
    expect(tags[0].text()).toContain('geschätzt 100 %')
    w.unmount()
  })
})
