/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it, vi } from 'vitest'
import { co2SiteOf, compare, compareResultOf, loadCo2Site, loadTargets, previewSetup, rowTargetsOf, runSetup, saveFactors, saveTargets, setCountsToTotal, type CompareResult } from '../src/api/co2'
import { buildXlsxGrid } from '../src/analysis/fileExport'
import { factorDraft, factorWrite, isSetupCandidate, newValueDraft, planMediumMatch, statusBadge, suggestionWrite, valueAt } from '../src/co2/co2'
import { compareChartOption, compareCsv, deltaText, exportGrid, fullYear, lastActualMonth, pctCell, percentText, statusText, yearLabel } from '../src/co2/compare'
import { parsePlanMedia, planMediaText, sourceOf, withCo2, withDataMedium } from '../src/co2/planMedia'
import { newTargetDraft, targetDrafts, targetsDirty, targetsFromDrafts } from '../src/co2/targets'
import { i18n } from '../src/i18n'

/* R17 CO₂ factors, targets and comparison: pure logic and API mapping (neutral data only). */

const t = (key: string, values?: Record<string, unknown>) => i18n.global.t(key, values ?? {})
i18n.global.locale.value = 'de'

const empty = { actual: null, previousYear: null, target: null, deltaPrevious: null, deltaPreviousPct: null, deltaTarget: null, deltaTargetPct: null, est: null }

function result(over: Partial<CompareResult> = {}): CompareResult {
  return {
    unit: 'kWh',
    rows: [{ id: 5, name: 'Gas - Werkstatt' }],
    months: [
      { month: '2026-01', actual: 1200, previousYear: 1000, target: 1100, deltaPrevious: 200, deltaPreviousPct: 20, deltaTarget: 100, deltaTargetPct: 9.0909, est: null },
      { month: '2026-02', actual: 800, previousYear: 0, target: 900, deltaPrevious: 800, deltaPreviousPct: null, deltaTarget: -100, deltaTargetPct: -11.111, est: 0.25 },
      { month: '2026-03', actual: 500, previousYear: null, target: null, deltaPrevious: null, deltaPreviousPct: null, deltaTarget: null, deltaTargetPct: null, est: null },
    ],
    year: { actual: 2500, previousYear: 1000, target: 2000, deltaPrevious: 1500, deltaPreviousPct: 150, deltaTarget: 500, deltaTargetPct: 25, est: 0.08 },
    notes: ['bis einschließlich März'],
    ...over,
  }
}

describe('comparison texts', () => {
  it('shows "–" for a missing percentage and keeps the sign', () => {
    expect(percentText(null, 'de')).toBe('–')
    expect(percentText(undefined, 'de')).toBe('–')
    expect(percentText(5.26, 'de')).toBe('+5,3 %')
    expect(percentText(-3, 'de')).toBe('−3,0 %')
    expect(percentText(0, 'de')).toBe('0,0 %')
    expect(percentText(-0.01, 'de')).toBe('0,0 %')
    expect(percentText(12.5, 'en')).toBe('+12.5 %')
  })

  it('leaves the percentage cell empty without a deviation, "–" when only the percentage is missing', () => {
    expect(pctCell(null, null, 'de')).toBe('')
    expect(pctCell(800, null, 'de')).toBe('–')
    expect(pctCell(-100, -11.111, 'de')).toBe('−11,1 %')
  })

  it('writes deviations with sign', () => {
    expect(deltaText(1234.5, 'de')).toBe('+1.234,5')
    expect(deltaText(-56, 'de')).toBe('−56')
    expect(deltaText(0, 'de')).toBe('0')
    expect(deltaText(null, 'de')).toBe('')
  })

  it('names the year row up to the last month with a value', () => {
    const r = result()
    expect(lastActualMonth(r.months)).toBe('2026-03')
    expect(yearLabel(2026, r.months, 'de', t)).toBe('Jahr 2026 (bis einschließlich März)')
    const all = Array.from({ length: 12 }, (_, i) => ({ month: `2025-${String(i + 1).padStart(2, '0')}`, ...empty, actual: 1 }))
    expect(yearLabel(2025, all, 'de', t)).toBe('Jahr 2025')
    expect(yearLabel(2026, [], 'de', t)).toBe('Jahr 2026')
    i18n.global.locale.value = 'en'
    expect(yearLabel(2026, r.months, 'en', t)).toBe('Year 2026 (up to and including March)')
    i18n.global.locale.value = 'de'
  })

  it('marks running and incomplete months and ends the year where the server says', () => {
    expect(statusText({ status: 'RUNNING' }, t)).toBe('läuft noch')
    expect(statusText({ status: 'INCOMPLETE', rowsWithValue: 1, rowCount: 2 }, t)).toBe('unvollständig (1 von 2 Zeilen)')
    expect(statusText({ status: null }, t)).toBeNull()
    expect(statusText({}, t)).toBeNull()
    const r = result()
    expect(yearLabel(2026, r.months, 'de', t, '2026-02')).toBe('Jahr 2026 (bis einschließlich Februar)')
    expect(yearLabel(2026, r.months, 'de', t, '2026-12')).toBe('Jahr 2026')
    expect(yearLabel(2026, r.months, 'de', t, null), 'no month in the year').toBe('Jahr 2026')
  })

  it('fills the twelve months', () => {
    const months = fullYear(result(), 2026)
    expect(months).toHaveLength(12)
    expect(months[1].actual).toBe(800)
    expect(months[11]).toEqual({ month: '2026-12', ...empty })
  })
})

describe('comparison export and chart', () => {
  const header = { month: 'Monat', actual: 'Ist', previous: 'Vorjahr', deltaPrevious: 'Δ Vorjahr', deltaPreviousPct: 'Δ Vorjahr in %', target: 'Ziel', deltaTarget: 'Δ Ziel', deltaTargetPct: 'Δ Ziel in %', est: 'Anteil geschätzt in %' }

  it('exports months and the year row as CSV with empty cells for null', () => {
    const grid = exportGrid(result(), 2026, header, 'Jahr 2026 (bis einschließlich März)', 'de')
    expect(grid.header[1]).toBe('Ist [kWh]')
    expect(grid.header[4]).toBe('Δ Vorjahr in %')
    expect(grid.rows).toHaveLength(13)
    expect(grid.rows[1]).toEqual(['Februar 2026', 800, 0, 800, null, 900, -100, -11.1, 25])
    expect(grid.rows[12][0]).toBe('Jahr 2026 (bis einschließlich März)')
    const csv = compareCsv(grid, 'de')
    const lines = csv.replace(/^﻿/, '').split('\r\n')
    expect(lines[0]).toBe('Monat;Ist [kWh];Vorjahr [kWh];Δ Vorjahr [kWh];Δ Vorjahr in %;Ziel [kWh];Δ Ziel [kWh];Δ Ziel in %;Anteil geschätzt in %')
    expect(lines[1]).toBe('Januar 2026;1200;1000;200;20;1100;100;9,1;')
    expect(lines[2]).toBe('Februar 2026;800;0;800;;900;-100;-11,1;25')
    expect(lines[4]).toBe('April 2026;;;;;;;;')
    expect(lines[13]).toBe('Jahr 2026 (bis einschließlich März);2500;1000;1500;150;2000;500;25;8')
  })

  it('exports the note of marked months in its own column', () => {
    const months = result().months.map((m) => (m.month === '2026-03' ? { ...m, status: 'RUNNING' as const } : m))
    const grid = exportGrid(result({ months }), 2026, { ...header, status: 'Hinweis' }, 'Jahr 2026 (bis einschließlich Februar)', 'de', (v) => statusText(v, t))
    expect(grid.header).toHaveLength(10)
    expect(grid.header[9]).toBe('Hinweis')
    expect(grid.rows[2][9]).toBe('läuft noch')
    expect(grid.rows[0][9]).toBeNull()
    expect(exportGrid(result(), 2026, header, 'Jahr', 'de').header, 'without the column as before').toHaveLength(9)
  })

  it('builds an XLSX grid with numbers and texts', () => {
    const bytes = buildXlsxGrid(['Monat', 'Ist'], [['Januar 2026', 1200], ['Februar 2026', null]], 'Zielvergleich')
    const text = new TextDecoder().decode(bytes)
    expect(text.startsWith('PK')).toBe(true)
    expect(text).toContain('<c r="B2"><v>1200</v></c>')
    expect(text).toContain('<t>Februar 2026</t>')
    expect(text).not.toContain('r="B3"')
    expect(text).toContain('<sheet name="Zielvergleich"')
  })

  it('draws columns actual (estimated months hatched) and lines previous year and target', () => {
    const option = compareChartOption(result(), 2026, { actual: 'Ist', previous: 'Vorjahr', target: 'Ziel' }, 'de', t) as { series: { type: string; name: string; data: unknown[] }[]; xAxis: { data: string[] } }
    expect(option.xAxis.data).toHaveLength(12)
    expect(option.series.map((s) => [s.type, s.name])).toEqual([
      ['bar', 'Ist'],
      ['line', 'Vorjahr'],
      ['line', 'Ziel'],
    ])
    expect(option.series[0].data[0]).toBe(1200)
    expect(option.series[0].data[1]).toMatchObject({ value: 800, itemStyle: { opacity: 0.55 } })
    expect((option.series[0].data[1] as { itemStyle: { decal: unknown } }).itemStyle.decal).toBeTruthy()
    expect(option.series[0].data[5]).toBeNull()
    expect(option.series[1].data.slice(0, 3)).toEqual([1000, 0, null])
    expect(option.series[2].data[2]).toBeNull()
    const marked = result().months.map((m) => (m.month === '2026-01' ? { ...m, status: 'INCOMPLETE' as const, rowsWithValue: 1, rowCount: 2 } : m))
    const o2 = compareChartOption(result({ months: marked }), 2026, { actual: 'Ist', previous: 'Vorjahr', target: 'Ziel' }, 'de', t) as { series: { data: unknown[] }[] }
    expect(o2.series[0].data[0], 'a marked month is lighter with a dashed outline').toMatchObject({ value: 1200, itemStyle: { opacity: 0.4, borderType: 'dashed' } })
  })
})

describe('API mapping', () => {
  it('posts the comparison with lang and only the given options', async () => {
    const post = vi.fn(async () => result())
    await compare({ post } as never, { objectId: 7, kind: 'CONSUMPTION', year: 2026, medium: 'GAS' }, 'de')
    expect(post).toHaveBeenCalledWith('/web/targets/compare?lang=de', { objectId: 7, kind: 'CONSUMPTION', year: 2026, medium: 'GAS' })
    await compare({ post } as never, { objectId: 8, kind: 'CO2', year: 2025, normalisedRowId: 9 }, 'en')
    expect(post).toHaveBeenLastCalledWith('/web/targets/compare?lang=en', { objectId: 8, kind: 'CO2', year: 2025, normalisedRowId: 9 })
  })

  it('tolerates missing keys in the comparison answer', () => {
    const r = compareResultOf({ months: [{ month: '2026-02-01', actual: 3 }, { month: 'x' }, { month: '2026-01', actual: 'n' }], rows: [{ id: 1 }, { name: 'ohne id' }] })
    expect(r.unit).toBeNull()
    expect(r.months.map((m) => [m.month, m.actual])).toEqual([
      ['2026-01', null],
      ['2026-02', 3],
    ])
    expect(r.rows).toEqual([{ id: 1, name: '1' }])
    expect(r.year).toEqual({ ...empty, status: null, rowsWithValue: null, rowCount: null })
    expect(r.year.lastMonth, 'an older server: the client counts itself').toBeUndefined()
    expect(r.notes).toEqual([])
  })

  it('maps the marks of months and the last month of the year', () => {
    const r = compareResultOf({
      months: [
        { month: '2026-10', actual: 4, status: 'INCOMPLETE', rowsWithValue: 1, rowCount: 2 },
        { month: '2026-12', actual: 3, status: 'RUNNING' },
        { month: '2026-11', actual: 5, status: 'SOMETHING' },
      ],
      year: { actual: 90, lastMonth: '2026-09' },
    })
    expect(r.months.map((m) => [m.month, m.status, m.rowsWithValue ?? null, m.rowCount ?? null])).toEqual([
      ['2026-10', 'INCOMPLETE', 1, 2],
      ['2026-11', null, null, null],
      ['2026-12', 'RUNNING', null, null],
    ])
    expect(r.year.lastMonth).toBe('2026-09')
  })

  it('maps the site answer (paths, values, suggestions)', () => {
    const site = co2SiteOf(
      {
        site: { id: 1, name: 'Musterwerk' },
        factors: [{ id: 10, name: 'Strommix', medium: 'ELECTRICITY', source: 'UBA', unit: 'g/kWh', values: [{ validFrom: '2026-01-01T00:00:00+01:00', value: 363 }, { validFrom: '2025-01-01', value: 380 }], conflict: false }],
        rows: [{ id: 20, dataId: 19, name: 'Gas - Werkstatt', path: ['Musterwerk', 'Halle 1'], medium: 'GAS', unit: 'kWh', kwhFactor: 1, countsToTotal: true, factorId: 11, factorReason: 'SITE_TABLE', co2RowId: null, co2CalcId: null, status: 'MISSING' }],
        planSuggestions: [{ planId: 4, planName: 'Aktionsplan 2026', mediumId: 'Wärme', mediumName: 'Wärme', dataMedium: 'HEAT', co2: 0.2 }, { dataMedium: 'GAS' }],
      },
      1,
    )
    expect(site.factors[0].values.map((v) => v.validFrom)).toEqual(['2025-01-01', '2026-01-01'])
    expect(site.rows[0]).toMatchObject({ path: 'Musterwerk › Halle 1', countsToTotal: true, status: 'MISSING' })
    expect(site.planSuggestions).toEqual([{ planId: 4, planName: 'Aktionsplan 2026', mediumId: 'Wärme', mediumName: 'Wärme', dataMedium: 'HEAT', co2: 0.2 }])
    expect(site.rows[0]).toMatchObject({ nested: false, canWrite: true })
    expect(site.canEditFactors).toBe(true)
    expect(co2SiteOf(null, 3)).toEqual({ site: { id: 3, name: '' }, factors: [], rows: [], planSuggestions: [], canEditFactors: true })
    const limited = co2SiteOf({ canEditFactors: false, factors: [{ id: 1, canWrite: false }], rows: [{ id: 2, status: 'OK', nested: true, canWrite: false }] }, 1)
    expect(limited.canEditFactors).toBe(false)
    expect(limited.factors[0].canWrite).toBe(false)
    expect(limited.rows[0]).toMatchObject({ status: 'OK', nested: true, canWrite: false })
  })

  it('calls the endpoints of the contract', async () => {
    const http = { get: vi.fn(async () => ({})), put: vi.fn(async () => ({})), post: vi.fn(async () => []) }
    await loadCo2Site(http as never, 1, 'de')
    expect(http.get).toHaveBeenLastCalledWith('/web/co2/sites/1?lang=de')
    await saveFactors(http as never, 1, [{ medium: 'GAS', values: [] }], 'de')
    expect(http.put).toHaveBeenLastCalledWith('/web/co2/sites/1/factors?lang=de', [{ medium: 'GAS', values: [] }])
    await previewSetup(http as never, 1, [], 'de')
    expect(http.post).toHaveBeenLastCalledWith('/web/co2/sites/1/setup/preview?lang=de', { rowIds: [] })
    await runSetup(http as never, 1, [20], 'de')
    expect(http.post).toHaveBeenLastCalledWith('/web/co2/sites/1/setup?lang=de', { rowIds: [20] })
    await setCountsToTotal(http as never, 20, true, 'de')
    expect(http.put).toHaveBeenLastCalledWith('/web/rows/20/counts-to-total?lang=de', { value: true })
    await loadTargets(http as never, 20, 'de')
    expect(http.get).toHaveBeenLastCalledWith('/web/targets/rows/20?lang=de')
    await saveTargets(http as never, 20, [{ year: 2026, mode: 'ABSOLUTE', value: 5 }], 'de')
    expect(http.put).toHaveBeenLastCalledWith('/web/targets/rows/20?lang=de', { targets: [{ year: 2026, mode: 'ABSOLUTE', value: 5 }] })
  })

  it('keeps unknown keys of stored targets', () => {
    const r = rowTargetsOf({ targets: [{ year: 2027, mode: 'ABSOLUTE', value: 1, note: 'bleibt' }, { year: 2026, mode: 'REDUCTION', baseYear: 2024, percent: 10 }, { mode: 'X' }], unit: 'kWh' })
    expect(r.unit).toBe('kWh')
    expect(r.canWrite).toBe(true)
    expect(rowTargetsOf({ targets: [], canWrite: false }).canWrite).toBe(false)
    expect(r.targets.map((x) => x.year)).toEqual([2026, 2027])
    expect(r.targets[1].note).toBe('bleibt')
  })
})

describe('factor table', () => {
  it('maps statuses to badges and wizard candidates', () => {
    expect(statusBadge('OK')).toEqual({ key: 'OK', cls: 'is-done' })
    expect(statusBadge('NESTED').key).toBe('NESTED')
    expect(statusBadge('whatever').key).toBe('UNKNOWN')
    expect(isSetupCandidate('MISSING')).toBe(true)
    expect(isSetupCandidate('CHANGED')).toBe(true)
    expect(isSetupCandidate('NO_FACTOR')).toBe(false)
  })

  it('finds the value valid on a day', () => {
    const values = [
      { validFrom: '2026-01-01', value: 363 },
      { validFrom: '2025-01-01', value: 380 },
    ]
    expect(valueAt(values, '2024-12-31')).toBeNull()
    expect(valueAt(values, '2025-06-01')?.value).toBe(380)
    expect(valueAt(values, '2026-01-01')?.value).toBe(363)
  })

  it('writes only new, changed and deleted values', () => {
    const factor = { id: 10, name: 'Strommix', medium: 'ELECTRICITY', source: 'UBA', unit: 'g/kWh', values: [{ validFrom: '2025-01-01', value: 380 }, { validFrom: '2026-01-01', value: 363 }], conflict: false, canWrite: true }
    const d = factorDraft(factor, 'de')
    expect(factorWrite(d, 'de')).toEqual({ write: { id: 10, medium: 'ELECTRICITY', name: 'Strommix', source: 'UBA', values: [] } })
    d.values[0].deleted = true
    d.values[1].value = '350,5'
    d.values.push({ ...newValueDraft('2027-01-01'), value: '340' })
    expect(factorWrite(d, 'de')).toEqual({
      write: {
        id: 10,
        medium: 'ELECTRICITY',
        name: 'Strommix',
        source: 'UBA',
        values: [
          { validFrom: '2026-01-01', value: 350.5 },
          { validFrom: '2027-01-01', value: 340 },
          { validFrom: '2025-01-01', delete: true },
        ],
      },
    })
  })

  it('moves a date: the old sample goes, the new one is written', () => {
    const d = factorDraft({ id: 10, name: '', medium: 'GAS', source: null, unit: null, values: [{ validFrom: '2025-01-01', value: 201 }], conflict: false, canWrite: true }, 'de')
    d.values[0].validFrom = '2025-02-01'
    const w = factorWrite(d, 'de')
    expect('write' in w && w.write.values).toEqual([
      { validFrom: '2025-02-01', value: 201 },
      { validFrom: '2025-01-01', delete: true },
    ])
  })

  it('reports problems instead of writing', () => {
    const d = factorDraft(null, 'de')
    const w = factorWrite(d, 'de')
    expect('problems' in w && w.problems.map((p) => p.key)).toEqual(['co2.problem.medium', 'co2.problem.validFrom'])
    d.medium = 'GAS'
    d.values = [
      { ...newValueDraft('2026-01-01'), value: '-1' },
      { ...newValueDraft('2026-01-01'), value: 'abc' },
    ]
    expect('problems' in factorWrite(d, 'de')).toBe(true)
    d.values = [
      { ...newValueDraft('2026-01-01'), value: '200' },
      { ...newValueDraft('2026-01-01'), value: '210' },
    ]
    const twice = factorWrite(d, 'de')
    expect('problems' in twice && twice.problems[0].key).toBe('co2.problem.twice')
  })

  it('takes a plan factor in g/kWh from 1 January', () => {
    expect(suggestionWrite({ planId: 4, planName: 'Aktionsplan', mediumId: 'Strom', mediumName: 'Strom', dataMedium: 'ELECTRICITY', co2: 0.366 }, 2026, 'Aktionsplan Aktionsplan')).toEqual({
      medium: 'ELECTRICITY',
      name: 'Strom',
      source: 'Aktionsplan Aktionsplan',
      values: [{ validFrom: '2026-01-01', value: 366 }],
    })
  })

  it('matches plan media names like the server', () => {
    expect(planMediumMatch('Strom')).toBe('ELECTRICITY')
    expect(planMediumMatch(' Fernwärme ')).toBe('HEAT')
    expect(planMediumMatch('HEIZÖL')).toBe('OIL')
    expect(planMediumMatch('Öl')).toBe('OIL')
    expect(planMediumMatch('Erdgas')).toBe('GAS')
    expect(planMediumMatch('Druckluft')).toBe('COMPRESSED_AIR')
    expect(planMediumMatch('Kälte')).toBe('COLD')
    expect(planMediumMatch('Diesel')).toBeNull()
    expect(planMediumMatch(null)).toBeNull()
  })
})

describe('targets editor', () => {
  it('builds targets, keeps unknown keys, sorts by year', () => {
    const drafts = targetDrafts([{ year: 2026, mode: 'REDUCTION', baseYear: 2024, percent: 10, note: 'bleibt' }], 'de')
    drafts.push({ ...newTargetDraft(drafts, 2026), mode: 'ABSOLUTE', baseYear: '', value: '120.000,5' })
    drafts.unshift({ original: null, year: '2025', mode: 'REDUCTION', baseYear: '2024', percent: '-5', value: '' })
    const r = targetsFromDrafts(drafts, 'de')
    expect(r).toEqual({
      targets: [
        { year: 2025, mode: 'REDUCTION', baseYear: 2024, percent: -5 },
        { year: 2026, mode: 'REDUCTION', baseYear: 2024, percent: 10, note: 'bleibt' },
        { year: 2027, mode: 'ABSOLUTE', value: 120000.5 },
      ],
    })
  })

  it('checks year, base year, percent and value like the server', () => {
    const line = (over: Record<string, string>) => ({ original: null, year: '2026', mode: 'REDUCTION' as const, baseYear: '2025', percent: '10', value: '', ...over })
    const keys = (drafts: ReturnType<typeof line>[]) => {
      const r = targetsFromDrafts(drafts, 'de')
      return 'problems' in r ? r.problems.map((p) => p.key) : []
    }
    expect(keys([line({ year: '1999' })])).toEqual(['targets.problem.year'])
    expect(keys([line({}), line({})])).toEqual(['targets.problem.twice'])
    expect(keys([line({ baseYear: '2026' })])).toEqual(['targets.problem.baseYear'])
    expect(keys([line({ baseYear: '' })])).toEqual(['targets.problem.baseYearRequired'])
    expect(keys([line({ percent: '101' })])).toEqual(['targets.problem.percent'])
    expect(keys([line({ mode: 'ABSOLUTE', value: '-1' } as never)])).toEqual(['targets.problem.value'])
    expect(keys([line({ mode: 'ABSOLUTE', value: '5', baseYear: '' } as never)])).toEqual([])
  })

  it('knows when the lines differ from the stored targets', () => {
    const stored = [{ year: 2026, mode: 'REDUCTION' as const, baseYear: 2024, percent: 10 }]
    const drafts = targetDrafts(stored, 'de')
    expect(targetsDirty(drafts, stored, 'de')).toBe(false)
    drafts[0].percent = '12'
    expect(targetsDirty(drafts, stored, 'de')).toBe(true)
    expect(targetsDirty([], stored, 'de')).toBe(true)
  })
})

describe('action plan media', () => {
  const text = JSON.stringify([
    { id: 'Strom', name: 'Strom', co2: 0.366, extra: 1 },
    { id: 'Wärme', name: 'Wärme', co2: 0.2, dataMedium: 'HEAT' },
  ])

  it('reads only JSON lists of objects', () => {
    expect(parsePlanMedia(text)).toHaveLength(2)
    expect(parsePlanMedia('')).toEqual([])
    expect(parsePlanMedia(';Strom;Gas')).toBeNull()
    expect(parsePlanMedia('[1,2]')).toBeNull()
    expect(parsePlanMedia('[{')).toBeNull()
  })

  it('sets the data medium and the own factor, keeping unknown keys', () => {
    const media = parsePlanMedia(text)!
    const a = withDataMedium(media, 0, 'ELECTRICITY')
    expect(a[0]).toEqual({ id: 'Strom', name: 'Strom', co2: 0.366, extra: 1, dataMedium: 'ELECTRICITY' })
    expect(withDataMedium(media, 1, '')[1]).toEqual({ id: 'Wärme', name: 'Wärme', co2: 0.2 })
    const b = withCo2(media, 0, '0,4', 'de')
    expect('media' in b && b.media[0]).toEqual({ id: 'Strom', name: 'Strom', co2: 0.4, extra: 1 })
    expect(withCo2(media, 0, 'x', 'de')).toEqual({ problem: 'planMedia.problem.co2' })
    expect(JSON.parse(planMediaText(a))[0].extra).toBe(1)
  })

  it('finds the factor source of the served plan', () => {
    const served = [
      { id: 'Strom', name: 'Strom', co2: 0.363, co2Source: { kind: 'TABLE' as const, factorId: 10, validFrom: '2026-01-01', name: 'Strommix' } },
      { id: 'Wärme', name: 'Wärme', co2: 0.2, co2Source: { kind: 'PLAN' as const } },
    ]
    const media = parsePlanMedia(text)!
    expect(sourceOf(media[0], served)).toEqual({ co2: 0.363, source: served[0].co2Source })
    expect(sourceOf(media[1], served)?.source.kind).toBe('PLAN')
    expect(sourceOf(media[0], null)).toBeNull()
    expect(sourceOf({ id: 'Gas' }, served)).toBeNull()
  })
})
