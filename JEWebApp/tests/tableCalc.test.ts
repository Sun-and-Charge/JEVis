/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AnalysisChartConfig, AnalysisConfig, AnalysisData, FormulaColumn } from '../src/api/analysis'
import { chartToDraft, draftConfig, formulaProblems, newFormula, previewKey, toDefinition, toDraft, validateDraft } from '../src/analysis/editor'
import { checkExpression, insertAt, nextFormulaId, readableExpression, referenceText } from '../src/analysis/formulas'
import { buildChartViews, drawnRows, tableColumns, type ChartView } from '../src/analysis/model'
import { chartOption, type OptionContext } from '../src/analysis/options'
import { copyText, quickValues, rangeStats, rowStats, selectedValues, zoomRange } from '../src/analysis/quickValues'
import { buildTimeTable } from '../src/analysis/table'
import { exportContent, exportCsv, exportXlsx, type ExportOptions, type ExportTexts } from '../src/analysis/tableExport'
import AnalysisChart from '../src/components/analysis/AnalysisChart.vue'
import DataTable from '../src/components/analysis/DataTable.vue'
import SummaryTable from '../src/components/analysis/SummaryTable.vue'
import EditFormulas from '../src/components/analysis/edit/EditFormulas.vue'
import { i18n } from '../src/i18n'
import { at, chart, config, data } from './fixtures/analysis'
import { editRow } from './fixtures/analysisEdit'

/* Table calculations (item 04 C): calculated columns, quick values, zoom statistics, export. Neutral data only. */

/* no canvas in jsdom: the chart is a placeholder that offers getOption / dispatchAction and can emit "datazoom" */
const zoomState = { current: {} as Record<string, unknown> }
const dispatched: Record<string, unknown>[] = []
vi.mock('vue-echarts', () => ({
  default: defineComponent({
    name: 'VChart',
    props: ['option'],
    emits: ['datazoom', 'click'],
    setup(_, { expose }) {
      expose({ getOption: () => ({ dataZoom: [zoomState.current] }), dispatchAction: (a: Record<string, unknown>) => dispatched.push(a) })
      return () => h('div', { class: 'vchart' })
    },
  }),
}))

type Any = any
const ctx: OptionContext = { locale: 'de', labels: { noData: 'Keine Daten', noPermission: 'Keine Berechtigung', error: 'Fehler', count: 'Anzahl' } }
const mounted: VueWrapper[] = []

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
  zoomState.current = {}
  dispatched.length = 0
})

afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
})

const DIFF: FormulaColumn = { id: 'f1', name: 'Differenz', expression: '[2001] - [2002:Value]', unit: 'kWh', decimalDigits: 1, color: '#8a94a6', showInChart: true }

/** a chart with "Halle 1" (2001), "Halle 2" (2002) and the calculated column "Differenz" */
function calcConfig(type: string, formulas: FormulaColumn[] = [DIFF], overrides: Partial<AnalysisChartConfig> = {}): AnalysisConfig {
  return config([
    chart(0, type, [editRow('0-2001-Value', 2001, { name: 'Halle 1' }), editRow('0-2002-Value', 2002, { name: 'Halle 2' })], {
      minFractionDigits: 0,
      maxFractionDigits: 1,
      formulaColumns: formulas,
      ...overrides,
    }),
  ])
}

function calcData(): AnalysisData {
  return data([
    {
      id: 0,
      rows: [
        { key: '0-2001-Value', status: 'OK', unit: 'kWh', samples: [[at(1), 10, null], [at(2), 20, 'Zählerwechsel'], [at(3), 30, null]], stats: { min: 10, max: 30, avg: 20, sum: 60, count: 3 } },
        { key: '0-2002-Value', status: 'OK', unit: 'kWh', samples: [[at(1), 4, null], [at(2), 5, null], [at(3), 6, null]], stats: { min: 4, max: 6, avg: 5, sum: 15, count: 3 } },
      ],
      formulas: [
        {
          key: '0-f1',
          id: 'f1',
          name: 'Differenz',
          formula: true,
          status: 'OK',
          unit: 'kWh',
          samples: [[at(1), 6, null], [at(2), 15, null], [at(3), 24, null]],
          stats: { min: 6, max: 24, avg: 15, sum: 45, count: 3, first: 6, firstTs: at(1), last: 24, lastTs: at(3) },
        },
      ],
    },
  ])
}

const view = (type = 'TABLE_V', formulas: FormulaColumn[] = [DIFF], overrides: Partial<AnalysisChartConfig> = {}): ChartView =>
  buildChartViews(calcConfig(type, formulas, overrides), calcData(), '–')[0]

/* ------------------------------------------------------------------ expression check */

describe('calculated columns: expression check', () => {
  const rows = [
    { objectId: 2001, attribute: 'Value', name: 'Halle 1' },
    { objectId: 2002, attribute: 'Value', name: 'Halle 2' },
    { objectId: 2003, attribute: 'Value', name: 'Status', text: true },
  ]

  it('accepts references, numbers with point or comma, operators, unary minus and brackets', () => {
    for (const ok of ['[2001] - [2002:Value]', '([2001] + [2002]) / 2', '-[2001] * 1,5', '[2001] × 0.5 ÷ 2 − 3', '-(-[2001])']) {
      expect(checkExpression(ok, rows).ok, ok).toBe(true)
    }
    /* as the server: a formula needs a row, and at most 1000 characters */
    const bad = checkExpression('42', rows)
    expect(!bad.ok && bad.problem.key).toBe('tableCalc.problem.noRef')
    const long = checkExpression('[2001]' + ' + 1'.repeat(300), rows)
    expect(!long.ok && long.problem.key).toBe('tableCalc.problem.tooLong')
    const result = checkExpression('[2001] + [2002:Value]', rows)
    expect(result.ok && result.references.map((r) => [r.objectId, r.attribute])).toEqual([
      [2001, 'Value'],
      [2002, 'Value'],
    ])
  })

  it('reports syntax errors with their position', () => {
    const problem = (text: string) => {
      const r = checkExpression(text, rows)
      return r.ok ? null : [r.problem.key.replace('tableCalc.problem.', ''), r.problem.params.pos]
    }
    expect(problem('')).toEqual(['empty', undefined])
    expect(problem('[2001] +')).toEqual(['end', 9])
    expect(problem('[2001] [2002]')).toEqual(['operator', 8])
    expect(problem('([2001] + 1')).toEqual(['bracketOpen', 1])
    expect(problem('[2001])')).toEqual(['bracketClose', 7])
    expect(problem('[2001] * * 2')).toEqual(['operand', 10])
    expect(problem('sum([2001])')).toEqual(['function', 1])
    expect(problem('[2001] % 2')).toEqual(['unexpected', 8])
    expect(problem('[2001 + 1')).toEqual(['refOpen', 1])
    expect(problem('[abc]')).toEqual(['refSyntax', 1])
    expect(problem('1,5,3')).toEqual(['unexpected', 4])
  })

  it('references must be rows of the chart and not text rows', () => {
    const unknown = checkExpression('[2001] - [9999]', rows)
    expect(unknown.ok).toBe(false)
    expect(!unknown.ok && unknown.problem).toEqual({ key: 'tableCalc.problem.unknownRef', params: { pos: 10, ref: '[9999]' } })
    const otherAttribute = checkExpression('[2001:Value Normalized]', rows)
    expect(!otherAttribute.ok && otherAttribute.problem.key).toBe('tableCalc.problem.unknownRef')
    const text = checkExpression('[2003] * 2', rows)
    expect(!text.ok && text.problem.key).toBe('tableCalc.problem.textRef')
    // without rows only the syntax is checked
    expect(checkExpression('[9999] * 2').ok).toBe(true)
  })

  it('readable form, reference text, insertion at the cursor and the next id', () => {
    expect(readableExpression('[2001] - [2002:Value] + [7]', rows)).toBe('[Halle 1] - [Halle 2] + [7]')
    expect(referenceText({ objectId: 5, attribute: 'Value' })).toBe('[5]')
    expect(referenceText({ objectId: 5, attribute: 'Counter' })).toBe('[5:Counter]')
    expect(insertAt('', '[1]', 0)).toEqual({ value: '[1]', cursor: 3 })
    expect(insertAt('[1] -', '[2]', 5)).toEqual({ value: '[1] - [2]', cursor: 9 })
    expect(insertAt('( + 2)', '[3]', 1, 1)).toEqual({ value: '([3] + 2)', cursor: 4 })
    expect(nextFormulaId([])).toBe('f1')
    expect(nextFormulaId([{ id: 'f1' }, { id: 'f4' }, { id: 'x' }])).toBe('f5')
  })
})

/* ------------------------------------------------------------------ mapping */

describe('calculated columns: draft and definition', () => {
  it('round trip GET answer -> draft -> definition keeps every key', () => {
    const cfg = calcConfig('LINE', [DIFF, { id: 'f2', name: 'Summe', expression: '[2001]+[2002]', unit: null, decimalDigits: -1, color: null, showInChart: false }])
    const draft = toDraft(cfg, 'Analyse')
    expect(draft.charts[0].formulas.map((f) => [f.id, f.name, f.unit, f.decimalDigits, f.color, f.showInChart])).toEqual([
      ['f1', 'Differenz', 'kWh', 1, '#8a94a6', true],
      ['f2', 'Summe', '', -1, '', false],
    ])
    const definition = toDefinition(draft)
    expect(definition.charts[0].formulaColumns).toEqual([
      DIFF,
      { id: 'f2', name: 'Summe', expression: '[2001]+[2002]', unit: null, decimalDigits: -1, color: null, showInChart: false },
    ])
    // a chart without calculated columns sends an empty list (removing the last one must reach the server)
    expect(toDefinition(toDraft(calcConfig('LINE', []), 'A')).charts[0].formulaColumns).toEqual([])
    expect(chartToDraft({ ...calcConfig('LINE').charts[0], formulaColumns: undefined }).formulas).toEqual([])
  })

  it('the preview config carries them; the preview reloads only when an expression changes', () => {
    const draft = toDraft(calcConfig('LINE'), 'Analyse')
    const cfg = draftConfig(draft, calcConfig('LINE'))
    expect(cfg.charts[0].formulaColumns?.[0]).toMatchObject({ id: 'f1', expression: '[2001] - [2002:Value]', showInChart: true })
    const before = previewKey(toDefinition(draft))
    draft.charts[0].formulas[0].name = 'Neu'
    draft.charts[0].formulas[0].color = '#000000'
    expect(previewKey(toDefinition(draft))).toBe(before)
    draft.charts[0].formulas[0].expression = '[2001] + [2002]'
    expect(previewKey(toDefinition(draft))).not.toBe(before)
  })

  it('validation: name, duplicate, expression, decimals, colour and at most 20 columns', () => {
    const draft = toDraft(calcConfig('TABLE_V'), 'Analyse')
    const c = draft.charts[0]
    expect(validateDraft(draft)).toEqual([])
    c.formulas.push({ ...newFormula(c, 'differenz'), expression: '[2001] / [4711]', decimalDigits: 25, color: 'rot' })
    const second = newFormula(c, '')
    second.expression = '[2001] +'
    c.formulas.push(second)
    const problems = formulaProblems(c, 0).map((p) => `${p.path} ${p.key}`)
    expect(problems).toEqual([
      'charts.0.formulas.1.name tableCalc.problem.nameTaken',
      'charts.0.formulas.1.expression tableCalc.problem.unknownRef',
      'charts.0.formulas.1.decimalDigits analysisEdit.problem.decimals',
      'charts.0.formulas.1.color analysisEdit.problem.color',
      'charts.0.formulas.2.name analysisEdit.problem.required',
      'charts.0.formulas.2.expression tableCalc.problem.end',
    ])
    expect(c.formulas.map((f) => f.id)).toEqual(['f1', 'f2', 'f3'])
    for (let i = 0; i < 18; i++) c.formulas.push({ ...newFormula(c, `F${i}`), expression: '[2001]' })
    expect(formulaProblems(c, 0).some((p) => p.path === 'charts.0.formulas' && p.key === 'tableCalc.problem.tooMany')).toBe(true)
  })

  it('a text row cannot be referenced', () => {
    const cfg = calcConfig('TABLE_V', [{ ...DIFF, expression: '[2002] * 2' }])
    cfg.charts[0].rows[1].rowClass = 'String Data'
    expect(formulaProblems(toDraft(cfg, 'A').charts[0], 0).map((p) => p.key)).toEqual(['tableCalc.problem.textRef'])
  })
})

/* ------------------------------------------------------------------ view model and charts */

describe('calculated columns: view model and charts', () => {
  it('joins configuration and data answer; other chart types ignore them', () => {
    const v = view('LINE')
    expect(v.formulas).toHaveLength(1)
    expect(v.formulas![0]).toMatchObject({ key: '0-f1', name: 'Differenz', unit: 'kWh', state: 'OK', decimals: { min: 1, max: 1 }, formula: { id: 'f1', showInChart: true } })
    expect(tableColumns(v).map((r) => r.name)).toEqual(['Halle 1', 'Halle 2', 'Differenz'])
    expect(drawnRows(v).map((r) => r.name)).toEqual(['Halle 1', 'Halle 2', 'Differenz'])
    expect(drawnRows(view('LINE', [{ ...DIFF, showInChart: false }])).map((r) => r.name)).toEqual(['Halle 1', 'Halle 2'])
    for (const type of ['PIE', 'HEAT_MAP', 'SCATTER', 'BUBBLE', 'LOGICAL', 'REGRESSION']) expect(view(type).formulas, type).toEqual([])
    // tables always show them, but never draw them
    expect(view('TABLE_V').formulas![0].formula!.showInChart).toBe(false)
  })

  it('a column without answer (older server) has no data; one named like a row gets a unique name', () => {
    const cfg = calcConfig('TABLE_V', [{ ...DIFF, id: 'f9', name: 'Halle 1' }])
    const v = buildChartViews(cfg, calcData(), '–')[0]
    expect(v.formulas![0]).toMatchObject({ name: 'Halle 1 (2)', state: 'NO_DATA', samples: [] })
  })

  it('line charts draw them as dashed series, bar charts as bars', () => {
    const option = chartOption(view('LINE'), ctx) as Any
    const series = option.series.filter((s: Any) => !String(s.id).startsWith('limits'))
    expect(series.map((s: Any) => s.name)).toEqual(['Halle 1', 'Halle 2', 'Differenz'])
    expect(series[2].lineStyle).toEqual({ width: 2, type: 'dashed' })
    expect(series[0].lineStyle).toEqual({ width: 2 })
    const columns = chartOption(view('COLUMN'), ctx) as Any
    expect(columns.series[2]).toMatchObject({ type: 'bar', name: 'Differenz', color: '#8a94a6' })
    const bar = chartOption(view('BAR'), ctx) as Any
    expect(bar.yAxis.data).toEqual(['Halle 1', 'Halle 2', 'Differenz'])
    expect(bar.series[0].data[2].value).toBe(24)
  })
})

/* ------------------------------------------------------------------ tables */

describe('calculated columns in tables, quick values', () => {
  function mountTable(chart: ChartView) {
    const w = mount(DataTable, { props: { chart, ctx }, global: { plugins: [i18n] }, attachTo: document.body })
    mounted.push(w)
    return w
  }

  it('shows them like rows: header with unit and mark, formula as tooltip, own column sum, not in the line sum', () => {
    const w = mountTable(view('TABLE_V', [DIFF], { showRowSums: true, showColumnSums: true }))
    const head = w.findAll('thead th')
    expect(head[3].text()).toContain('Differenz [kWh]')
    const badge = head[3].find('.fx-badge')
    expect(badge.attributes('title')).toBe('Berechnete Spalte: [Halle 1] - [Halle 2]')
    expect(w.findAll('tbody tr')[0].findAll('td').map((td) => td.text())).toEqual(['10', '4', '6,0', '14'])
    expect(w.findAll('tbody tr')[0].findAll('td')[2].classes()).toContain('fx')
    // sums of the columns (all quantities) and the corner (without the calculated column)
    expect(w.findAll('tfoot th, tfoot td').map((c) => c.text())).toEqual(['Summe', '60', '15', '45,0', '75'])
  })

  it('horizontal tables: one line per row and calculated column', () => {
    const w = mountTable(view('TABLE_H'))
    expect(w.findAll('tbody th').map((th) => th.text())).toEqual(['Halle 1 [kWh]', 'Halle 2 [kWh]', 'ƒBerechnete Spalte: [Halle 1] - [Halle 2]Differenz [kWh]'])
  })

  it('drag, Shift+click, headings, Ctrl+A and Escape select cells; the bar shows the quick values', async () => {
    const w = mountTable(view('TABLE_V'))
    const cell = (tr: number, td: number) => w.findAll('tbody tr')[tr].findAll('td')[td]
    await cell(0, 0).trigger('mousedown', { button: 0 })
    await cell(1, 1).trigger('mouseenter')
    window.dispatchEvent(new MouseEvent('mouseup'))
    expect(w.findAll('td.sel')).toHaveLength(4)
    const bar = () => w.find('.quick-bar')
    const value = (key: string) => bar().find(`.qv-${key} dd`).text()
    expect(bar().find('.qv-cells').text()).toBe('4 Zellen')
    expect(value('sum')).toBe('39 kWh')
    expect(value('avg')).toBe('9,8 kWh')
    expect(value('min')).toBe('4 kWh')
    expect(value('max')).toBe('20 kWh')
    expect(value('count')).toBe('4')
    // first, last and their difference only within one row: two columns selected, so they are left out
    expect(bar().find('.qv-first').exists()).toBe(false)
    expect(bar().find('.qv-diff').exists()).toBe(false)

    // Shift+click extends from the anchor to the calculated column of day 3
    await cell(2, 2).trigger('mousedown', { button: 0, shiftKey: true })
    expect(w.findAll('td.sel')).toHaveLength(9)
    expect(value('sum')).toBe('120 kWh')

    // click on a column heading: the whole column, with first, last and last − first in time order
    await w.findAll('thead th')[2].trigger('click')
    expect(w.findAll('td.sel').map((td) => td.text())).toEqual(['4', '5', '6'])
    expect(value('first')).toBe('4 kWh')
    expect(value('last')).toBe('6 kWh')
    expect(value('diff')).toBe('2 kWh')
    // click on a time heading: all values of that timestamp
    await w.findAll('tbody th')[1].trigger('click')
    expect(w.findAll('td.sel').map((td) => td.text())).toEqual(['20', '5', '15,0'])

    const scroll = w.find('.scroll')
    await scroll.trigger('keydown', { key: 'a', ctrlKey: true })
    expect(w.findAll('td.sel')).toHaveLength(9)
    await scroll.trigger('keydown', { key: 'Escape' })
    expect(w.find('td.sel').exists()).toBe(false)
    expect(bar().exists()).toBe(false)
  })

  it('keyboard: Shift+arrow keys start and extend the selection, plain arrows move it', async () => {
    const w = mountTable(view('TABLE_V'))
    const scroll = w.find('.scroll')
    await scroll.trigger('keydown', { key: 'ArrowDown' })
    expect(w.find('td.sel').exists()).toBe(false) // plain arrows scroll until something is selected
    await scroll.trigger('keydown', { key: 'ArrowDown', shiftKey: true })
    expect(w.findAll('td.sel').map((td) => td.text())).toEqual(['10'])
    await scroll.trigger('keydown', { key: 'ArrowDown', shiftKey: true })
    await scroll.trigger('keydown', { key: 'ArrowRight', shiftKey: true })
    expect(w.findAll('td.sel').map((td) => td.text())).toEqual(['10', '4', '20', '5'])
    await scroll.trigger('keydown', { key: 'ArrowRight' })
    expect(w.findAll('td.sel').map((td) => td.text())).toEqual(['15,0'])
    expect(w.find('td.focus').text()).toBe('15,0')
    await scroll.trigger('keydown', { key: ' ', ctrlKey: true })
    expect(w.findAll('td.sel').map((td) => td.text())).toEqual(['6,0', '15,0', '24,0'])
  })

  it('Ctrl+C copies the selection tab-separated in the number format of the language', async () => {
    const writeText = vi.fn(async () => undefined)
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
    try {
      const w = mountTable(view('TABLE_V'))
      await w.find('.scroll').trigger('keydown', { key: 'a', ctrlKey: true })
      await w.find('.scroll').trigger('keydown', { key: 'c', ctrlKey: true })
      await flushPromises()
      expect(writeText).toHaveBeenCalledWith('10\t4\t6,0\r\n20\t5\t15,0\r\n30\t6\t24,0')
      expect(w.find('.qv-copied').text()).toBe('Kopiert.')
    } finally {
      Reflect.deleteProperty(navigator, 'clipboard')
    }
  })

  it('pure helpers: selected values, quick values and copy text (English, horizontal)', () => {
    const v = view('TABLE_H')
    const columns = tableColumns(v)
    const table = buildTimeTable(columns)
    const sel = { anchor: { c: 0, t: 0 }, focus: { c: 2, t: 1 } }
    expect(selectedValues(table, [0, 1, 2], [0, 1, 2], sel)).toEqual([10, 4, 6, 20, 5, 15])
    expect(quickValues([3, 'Text', null, 1.5])).toEqual({ cells: 4, count: 2, sum: 4.5, avg: 2.25, min: 1.5, max: 3, first: 3, last: 1.5, diff: -1.5 })
    expect(quickValues(['a', null])).toMatchObject({ cells: 2, count: 0, sum: null, diff: null })
    const big = { ...table, values: [[12345.678, null, null], [1, 2, 3], [null, null, null]] }
    expect(copyText(big, [0, 1], [0, 1], sel, false, 'en', () => ({ min: 0, max: 2 }))).toBe('12345.68\t\r\n1\t2')
    expect(copyText(big, [0, 1], [0, 1], sel, false, 'de', () => ({ min: 0, max: 2 }))).toBe('12345,68\t\r\n1\t2')
  })
})

/* ------------------------------------------------------------------ statistics and zoom */

describe('statistics: count, first, last and the zoomed range', () => {
  it('first / last of the server, else from the samples; range statistics', () => {
    const v = view('LINE')
    expect(rowStats(v.rows[0])).toEqual({ min: 10, max: 30, avg: 20, sum: 60, count: 3, first: 10, firstTs: at(1), last: 30, lastTs: at(3) })
    expect(rowStats(v.formulas![0])).toMatchObject({ first: 6, last: 24, sum: 45 })
    expect(rangeStats(v.rows[0], at(2), at(3))).toEqual({ min: 20, max: 30, avg: 25, sum: 50, count: 2, first: 20, firstTs: at(2), last: 30, lastTs: at(3) })
    expect(rangeStats({ samples: [[at(1), 1, null]], stats: { min: 1, max: 1, avg: 1, sum: null, count: 1 } }, at(1), at(2)).sum).toBeNull()
  })

  it('zoom range from the dataZoom state (values or percent); whole range = none', () => {
    const extent: [number, number] = [at(1), at(3)]
    expect(zoomRange({ startValue: at(2), endValue: at(3) }, extent)).toEqual({ from: at(2), to: at(3) })
    expect(zoomRange({ start: 50, end: 100 }, extent)).toEqual({ from: at(2), to: at(3) })
    expect(zoomRange({ start: 0, end: 100 }, extent)).toBeNull()
    expect(zoomRange({ startValue: at(1) - 5000, endValue: at(3) + 5000 }, extent)).toBeNull()
    expect(zoomRange(undefined, extent)).toBeNull()
  })

  it('the statistics table lists calculated columns, count, first, last and last − first', () => {
    const w = mount(SummaryTable, { props: { chart: view('LINE'), ctx }, global: { plugins: [i18n] } })
    mounted.push(w)
    expect(w.findAll('thead th').map((th) => th.text())).toEqual([
      'Datenreihe',
      'Minimum',
      'Maximum',
      'Mittelwert',
      'Summe',
      'Anzahl',
      'Erster Wert',
      'Letzter Wert',
      'Letzter − erster',
      'Einheit',
    ])
    const lines = w.findAll('tbody tr')
    expect(lines).toHaveLength(3)
    expect(lines[2].classes()).toContain('formula')
    expect(lines[2].find('.fx-badge').exists()).toBe(true)
    expect(lines[2].findAll('td').map((td) => td.text())).toEqual(['6,0', '24,0', '15,0', '45,0', '3', '6,0', '24,0', '18,0', 'kWh'])
    expect(lines[0].find('td.first').attributes('title')).toContain('am 01.09.2026')
    expect(w.find('.zoom-hint').exists()).toBe(false)
  })

  it('zoomed: the values of the range, a hint and a reset', async () => {
    const w = mount(SummaryTable, { props: { chart: view('LINE'), ctx, zoom: { from: at(2), to: at(3) } }, global: { plugins: [i18n] } })
    mounted.push(w)
    expect(w.find('.zoom-hint').text()).toContain('Zoombereich 02.09.2026, 00:00 – 03.09.2026, 00:00')
    expect(w.findAll('tbody tr')[0].findAll('td').map((td) => td.text())).toEqual(['20', '30', '25', '50', '2', '20', '30', '10', 'kWh'])
    await w.find('.zoom-reset').trigger('click')
    expect(w.emitted('resetZoom')).toHaveLength(1)
  })

  it('the chart passes the zoomed range of ECharts to the statistics and resets it', async () => {
    const w = mount(AnalysisChart, { props: { chart: view('LINE'), ctx, from: at(1), to: at(4), exportName: 'Analyse' }, global: { plugins: [i18n] } })
    mounted.push(w)
    await flushPromises()
    zoomState.current = { start: 50, end: 100, startValue: at(2), endValue: at(3) }
    w.findComponent({ name: 'VChart' }).vm.$emit('datazoom', {})
    await flushPromises()
    expect(w.find('.zoom-hint').exists()).toBe(true)
    expect(w.findAll('tbody tr')[2].findAll('td')[0].text()).toBe('15,0')
    await w.find('.zoom-reset').trigger('click')
    expect(dispatched).toEqual([{ type: 'dataZoom', start: 0, end: 100 }])
    expect(w.find('.zoom-hint').exists()).toBe(false)
  })
})

/* ------------------------------------------------------------------ export */

describe('export dialog: CSV and XLSX content', () => {
  const texts: ExportTexts = {
    time: 'Zeit',
    sum: 'Summe',
    noteOf: (name) => `Notiz ${name}`,
    values: 'Werte',
    statistics: 'Statistik',
    stats: { name: 'Datenreihe', min: 'Minimum', max: 'Maximum', avg: 'Mittelwert', sum: 'Summe', count: 'Anzahl', first: 'Erster Wert', last: 'Letzter Wert', unit: 'Einheit' },
  }
  const all: ExportOptions = { formulas: true, sums: true, statistics: true, notes: true }
  const latin = (b: Uint8Array) => new TextDecoder('utf-8').decode(b)

  it('values only, without calculated columns', () => {
    const csv = exportCsv(exportContent(view('TABLE_V'), { formulas: false, sums: false, statistics: false, notes: false }, texts), 'de')
    expect(csv.charCodeAt(0)).toBe(0xfeff)
    expect(csv.slice(1).split('\r\n')).toEqual(['Zeit;Halle 1 [kWh];Halle 2 [kWh]', '2026-09-01 00:00:00;10;4', '2026-09-02 00:00:00;20;5', '2026-09-03 00:00:00;30;6', ''])
  })

  it('CSV with calculated columns, notes, sums and the statistics after an empty line', () => {
    const lines = exportCsv(exportContent(view('TABLE_V'), all, texts), 'de').slice(1).split('\r\n')
    expect(lines[0]).toBe('Zeit;Halle 1 [kWh];Notiz Halle 1;Halle 2 [kWh];Notiz Halle 2;Differenz [kWh];Notiz Differenz;Summe [kWh]')
    expect(lines[2]).toBe('2026-09-02 00:00:00;20;Zählerwechsel;5;;15;;25')
    expect(lines[4]).toBe('Summe;60;;15;;45;;75')
    expect(lines[5]).toBe('')
    expect(lines[6]).toBe('Datenreihe;Minimum;Maximum;Mittelwert;Summe;Anzahl;Erster Wert;Letzter Wert;Einheit')
    expect(lines[7]).toBe('Halle 1;10;30;20;60;3;10;30;kWh')
    expect(lines[9]).toBe('Differenz;6;24;15;45;3;6;24;kWh')
    expect(lines[10]).toBe('')
  })

  it('English CSV uses comma and point', () => {
    const csv = exportCsv(exportContent(view('TABLE_V', [{ ...DIFF }]), { formulas: true, sums: false, statistics: true, notes: false }, texts), 'en')
    expect(csv).toContain('2026-09-01 00:00:00,10,4,6\r\n')
    expect(csv).toContain('\r\n\r\nDatenreihe,Minimum')
  })

  it('XLSX: sheet "Werte" and, with statistics, sheet "Statistik"', () => {
    const only = latin(exportXlsx(exportContent(view('TABLE_V'), { formulas: true, sums: false, statistics: false, notes: false }, texts)))
    expect(only).toContain('<sheet name="Werte" sheetId="1" r:id="rId1"/>')
    expect(only).not.toContain('sheet2.xml')
    const both = latin(exportXlsx(exportContent(view('TABLE_V'), all, texts)))
    expect(both).toContain('<sheet name="Werte" sheetId="1" r:id="rId1"/><sheet name="Statistik" sheetId="2" r:id="rId2"/>')
    expect(both).toContain('Target="worksheets/sheet2.xml"')
    expect(both).toContain('<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>')
    // time stamps as dates, the calculated column, the note, the sum line
    expect(both).toMatch(/<c r="A2" s="2"><v>[\d.]+<\/v><\/c>/)
    expect(both).toContain('Differenz [kWh]')
    expect(both).toContain('<c r="C3" t="inlineStr"><is><t>Zählerwechsel</t></is></c>')
    expect(both).toContain('<c r="A5" t="inlineStr"><is><t>Summe</t></is></c><c r="B5"><v>60</v></c>')
    // statistics sheet: count and first / last
    expect(both).toContain('<c r="A4" t="inlineStr"><is><t>Differenz</t></is></c><c r="B4"><v>6</v></c><c r="C4"><v>24</v></c><c r="D4"><v>15</v></c><c r="E4"><v>45</v></c><c r="F4"><v>3</v></c><c r="G4"><v>6</v></c><c r="H4"><v>24</v></c>')
  })

  it('the chart opens the dialog instead of the direct CSV / XLSX buttons and downloads the file', async () => {
    const created: Blob[] = []
    const origCreate = URL.createObjectURL
    const origRevoke = URL.revokeObjectURL
    URL.createObjectURL = vi.fn((b: Blob) => {
      created.push(b)
      return 'blob:x'
    }) as Any
    URL.revokeObjectURL = vi.fn()
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    try {
      const w = mount(AnalysisChart, { props: { chart: view('LINE'), ctx, from: at(1), to: at(4), exportName: 'Analyse' }, global: { plugins: [i18n] }, attachTo: document.body })
      mounted.push(w)
      await flushPromises()
      expect(w.findAll('.export').map((b) => b.text())).toEqual(['PNG', 'JPEG', 'PDF', 'Daten…'])
      await w.find('.export-data').trigger('click')
      const dialog = () => document.body.querySelector('[role="dialog"]') as HTMLElement
      expect(dialog().textContent).toContain('Werte exportieren')
      ;(dialog().querySelector('.export-csv') as HTMLInputElement).click()
      ;(dialog().querySelector('.export-statistics') as HTMLInputElement).click()
      expect((dialog().querySelector('.export-formulas') as HTMLInputElement).checked).toBe(true)
      ;(dialog().querySelector('.export-submit') as HTMLButtonElement).click()
      await flushPromises()
      expect(created).toHaveLength(1)
      const text = await created[0].text()
      expect(text).toContain('Differenz [kWh]')
      expect(text).toContain('Datenreihe;Minimum')
      expect(click).toHaveBeenCalled()
      expect(document.body.querySelector('[role="dialog"]')).toBeNull()
    } finally {
      URL.createObjectURL = origCreate
      URL.revokeObjectURL = origRevoke
      click.mockRestore()
    }
  })
})

/* ------------------------------------------------------------------ editor */

describe('editor: "Berechnete Spalten" of a chart', () => {
  function mountEditor(type = 'LINE', formulas: FormulaColumn[] = []) {
    const draft = reactive(toDraft(calcConfig(type, formulas), 'Analyse'))
    const chartDraft = draft.charts[0]
    const w = mount(EditFormulas, {
      props: { chart: chartDraft, index: 0, problems: validateDraft(draft), uid: 'ae-t' },
      global: { plugins: [i18n] },
      attachTo: document.body,
    })
    mounted.push(w)
    return { w, chartDraft, draft }
  }

  it('adds a column, inserts row references at the cursor and shows the formula with names', async () => {
    const { w, chartDraft } = mountEditor()
    expect(w.find('.ae-fx-none').exists()).toBe(true)
    await w.find('.ae-fx-add').trigger('click')
    expect(chartDraft.formulas.map((f) => [f.id, f.name])).toEqual([['f1', 'Berechnung 1']])
    const options = w.findAll('.ae-fx-insert option').map((o) => o.text())
    expect(options).toEqual(['Datenreihe einfügen …', 'Halle 1 [2001]', 'Halle 2 [2002]'])
    const select = w.find('.ae-fx-insert')
    await select.setValue(chartDraft.rows[0].uid)
    expect(chartDraft.formulas[0].expression).toBe('[2001]')
    const input = w.find('.ae-fx-expression').element as HTMLInputElement
    await w.find('.ae-fx-expression').setValue('[2001] - ')
    input.setSelectionRange(9, 9)
    await select.setValue(chartDraft.rows[1].uid)
    expect(chartDraft.formulas[0].expression).toBe('[2001] - [2002]')
    expect(w.find('.ae-fx-readable').text()).toBe('Lesbar: [Halle 1] - [Halle 2]')
    expect(w.find('.ae-fx-chart').exists()).toBe(true)
  })

  it('shows the problem of the formula and removes a column', async () => {
    const { w, chartDraft, draft } = mountEditor('LINE', [{ ...DIFF, expression: '[2001] - [9999]' }])
    await w.setProps({ problems: validateDraft(draft) })
    expect(w.find('.ae-fx-error').text()).toBe('[9999] ist keine Datenreihe dieses Diagramms.')
    expect(w.find('.ae-fx-expression').attributes('aria-invalid')).toBe('true')
    await w.find('.ae-fx-remove').trigger('click')
    expect(chartDraft.formulas).toEqual([])
  })

  it('chart types without calculated columns say so; tables offer no "Auch im Diagramm zeigen"', () => {
    expect(mountEditor('PIE', [DIFF]).w.text()).toContain('Dieser Diagrammtyp zeigt keine berechneten Spalten')
    expect(mountEditor('TABLE_V', [DIFF]).w.find('.ae-fx-chart').exists()).toBe(false)
  })
})

describe('calculated columns: sums across columns', () => {
  it('leave calculated columns out of the sum per timestamp, so values do not count twice', async () => {
    const { timestampSum } = await import('../src/analysis/table')
    const table = { timestamps: [1, 2], values: [[10, 20], [4, 5], [6, 15]], notes: [], marks: [] } as never
    expect(timestampSum(table, 0)).toBe(20)
    expect(timestampSum(table, 0, (c) => c === 2)).toBe(14)
    expect(timestampSum(table, 1, (c) => c === 2)).toBe(25)
  })
})

describe('calculated columns: axis in charts', () => {
  it('a unit of a row shares its axis, another unit gets the free right axis', async () => {
    const { formulaAxis } = await import('../src/analysis/model')
    const rows = [{ unit: 'kWh', axis: 0 as const }, { unit: '°C', axis: 1 as const }]
    expect(formulaAxis('kWh', rows)).toBe(0)
    expect(formulaAxis('°C', rows)).toBe(1)
    expect(formulaAxis('MWh', [{ unit: 'kWh', axis: 0 }])).toBe(1)
    expect(formulaAxis('MWh', rows)).toBe(0)
  })
})

describe('zoom hint and expected band of calculated columns', () => {
  it('names the first and last value inside the zoomed range', async () => {
    const { shownRange } = await import('../src/analysis/quickValues')
    const rows = [{ samples: [[100, 1, null], [200, 2, null], [300, 3, null]] }] as never
    expect(shownRange(rows, { from: 150, to: 320 })).toEqual({ from: 200, to: 300 })
    expect(shownRange(rows, { from: 210, to: 290 })).toEqual({ from: 210, to: 290 })
  })

  it('offers no expected band for calculated columns', async () => {
    const { rowOffersBand } = await import('../src/analysis/expected')
    const row = { type: 'LINE', state: 'OK', readable: true } as never
    expect(rowOffersBand(row)).toBe(true)
    expect(rowOffersBand({ ...(row as object), formula: { id: 'f1', expression: '[1]', showInChart: true } } as never)).toBe(false)
  })
})
