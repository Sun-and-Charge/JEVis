/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it, vi } from 'vitest'
import { deleteValue } from '../src/api/entry'
import { loadRowCorrections } from '../src/api/corrections'
import { deleteSample, deleteSampleRange, writeAttribute } from '../src/api/objects'
import { buildChartViews } from '../src/analysis/model'
import {
  correctedCount,
  correctedTimes,
  correctionEntry,
  correctionList,
  correctionsAt,
  correctionsExportPath,
  correctionsQuery,
  defaultCorrectionFilter,
  exportFileName,
  importApplyExtras,
  importRowWarnings,
  isReasonRequired,
  overwriteConflict,
  pageCount,
  periodCheck,
  reasonField,
  reasonOk,
  reasonProblem,
  sourceKey,
  valuePeriod,
} from '../src/corrections/corrections'
import { groupOfRoute, groupPages, menuGroups } from '../src/nav/menu'
import { isoWithOffset } from '../src/edit/edit'
import { httpError } from './fixtures/edit'

/* R11 traceable corrections: pure logic (neutral data only) */

describe('reason', () => {
  it('is required, at most 1000 characters, without control characters', () => {
    expect(reasonProblem('')).toBe('required')
    expect(reasonProblem('   \n ')).toBe('required')
    expect(reasonProblem(null)).toBe('required')
    expect(reasonProblem('Tippfehler')).toBeNull()
    expect(reasonProblem('Zeile 1\nZeile 2')).toBeNull()
    expect(reasonProblem('x'.repeat(1000))).toBeNull()
    expect(reasonProblem('x'.repeat(1001))).toBe('tooLong')
    expect(reasonProblem('a\u0007b')).toBe('invalid')
    expect(reasonProblem('x'.repeat(501), 500)).toBe('tooLong')
    expect(reasonOk(' Ablesefehler ')).toBe(true)
    expect(reasonOk('')).toBe(false)
  })

  it('is sent trimmed only when needed', () => {
    expect(reasonField(true, '  Tippfehler ')).toEqual({ reason: 'Tippfehler' })
    expect(reasonField(true, '  ')).toEqual({})
    expect(reasonField(false, 'Tippfehler')).toEqual({})
  })

  it('reads 400 reasonRequired and the 409 overwrite warning', () => {
    expect(isReasonRequired(httpError(400, { error: 'reasonRequired' }))).toBe(true)
    expect(isReasonRequired(httpError(400, { error: 'other' }))).toBe(false)
    expect(isReasonRequired(httpError(409, { reasonRequired: true }))).toBe(false)
    expect(isReasonRequired(new Error('x'))).toBe(false)
    expect(overwriteConflict(httpError(409, { warnings: ['Es gibt bereits einen Wert.', ''], reasonRequired: true }))).toEqual({
      warnings: ['Es gibt bereits einen Wert.'],
      reasonRequired: true,
    })
    expect(overwriteConflict(httpError(409, { warnings: ['Auffällig'] }))).toEqual({ warnings: ['Auffällig'], reasonRequired: false })
    expect(overwriteConflict(httpError(400, {}))).toBeNull()
  })

  it('goes with the delete and write requests', () => {
    const http = { delete: vi.fn(async (_p: string) => undefined as never), put: vi.fn(async (_p: string, _b?: unknown) => undefined as never) }
    void deleteValue(http, 8100, '2026-11-12T00:00:00.000+01:00', ' Doppelt ')
    expect(http.delete).toHaveBeenLastCalledWith('/web/rows/8100/values?timestamp=2026-11-12T00%3A00%3A00.000%2B01%3A00&reason=Doppelt')
    void deleteValue(http, 8100, '2026-11-12T00:00:00.000+01:00')
    expect(http.delete).toHaveBeenLastCalledWith('/web/rows/8100/values?timestamp=2026-11-12T00%3A00%3A00.000%2B01%3A00')
    void deleteSample(http, 10, 'Value', '2026-11-01T00:00:00Z', 'Fehlmessung')
    expect(http.delete.mock.calls.at(-1)![0]).toContain('/web/admin/objects/10/attributes/Value/samples?ts=2026-11-01T00%3A00%3A00Z&reason=Fehlmessung')
    void deleteSampleRange(http, 10, 'Value', 'a', 'b', false, 'Fehlmessung')
    expect(http.delete.mock.calls.at(-1)![0]).toContain('?from=a&until=b&reason=Fehlmessung')
    void writeAttribute(http, 10, 'Value', { value: 5, from: '2026-11-01T00:00:00Z', version: null as never, reason: ' Tippfehler ' })
    expect(http.put.mock.calls.at(-1)![1]).toMatchObject({ value: 5, from: '2026-11-01T00:00:00Z', reason: 'Tippfehler' })
  })
})

describe('corrected marker', () => {
  it('counts the changes of a history sample', () => {
    expect(correctedCount({ corrected: 2 })).toBe(2)
    expect(correctedCount({})).toBe(0)
    expect(correctedCount({ corrected: 0 })).toBe(0)
    expect(correctedCount(null)).toBe(0)
  })

  it('maps the corrected time stamps of a series (ms or ISO)', () => {
    const iso = '2026-11-01T00:00:00.000+01:00'
    const set = correctedTimes([1_700_000_000_000, iso, 'kein Datum', null])
    expect(set.has(1_700_000_000_000)).toBe(true)
    expect(set.has(Date.parse(iso))).toBe(true)
    expect(set.size).toBe(2)
    expect(correctedTimes(undefined).size).toBe(0)
  })

  it('adds the set only to rows with corrected values', () => {
    const t1 = Date.UTC(2026, 10, 1)
    const config = { id: 1, name: 'A', charts: [{ id: 0, name: 'C', type: 'TABLE', rows: [{ key: 'a', objectId: 1, name: 'Strom' }, { key: 'b', objectId: 2, name: 'Gas' }] }] }
    const data = {
      from: '2026-11-01T00:00:00Z',
      to: '2026-11-02T00:00:00Z',
      charts: [{ id: 0, rows: [{ key: 'a', status: 'OK', samples: [[t1, 5, null]], corrected: [t1] }, { key: 'b', status: 'OK', samples: [[t1, 3, null]] }] }],
    }
    const [chart] = buildChartViews(config as never, data as never, '–')
    expect([...chart.rows[0].corrected!]).toEqual([t1])
    expect('corrected' in chart.rows[1]).toBe(false)
  })

  it('limits the changes to the time stamp or period, newest change first', () => {
    const list = [
      { timestamp: '2026-11-01T00:00:00Z', changedAt: '2026-11-03T10:00:00Z', id: 1 },
      { timestamp: '2026-11-01T00:00:00Z', changedAt: '2026-11-05T10:00:00Z', id: 2 },
      { timestamp: '2026-11-01T00:15:00Z', changedAt: '2026-11-04T10:00:00Z', id: 3 },
    ]
    expect(correctionsAt(list, '2026-11-01T00:00:00Z').map((c) => c.id)).toEqual([2, 1])
    expect(correctionsAt(list, '2026-11-01T00:00:00Z', '2026-11-01T00:59:59Z').map((c) => c.id)).toEqual([2, 3, 1])
    expect(correctionsAt(list, 'x')).toEqual([])
  })

  it('a table value covers the time until the next one', () => {
    const a = Date.UTC(2026, 10, 1)
    const b = Date.UTC(2026, 10, 2)
    expect(valuePeriod([a, b], 0)).toEqual({ from: new Date(a).toISOString(), until: new Date(b - 1).toISOString() })
    expect(valuePeriod([a, b], 1)).toEqual({ from: new Date(b).toISOString(), until: new Date(b).toISOString() })
  })

  it('loads the changes of a row', () => {
    const http = { get: vi.fn(async (_p: string) => ({}) as never) }
    void loadRowCorrections(http, 8100, { from: '2026-11-01T00:00:00Z', until: '2026-11-01T00:00:00Z' }, 'de')
    expect(http.get).toHaveBeenCalledWith('/web/rows/8100/corrections?from=2026-11-01T00%3A00%3A00Z&until=2026-11-01T00%3A00%3A00Z&lang=de')
  })
})

describe('overview filters', () => {
  const now = new Date(2026, 11, 9, 14, 30).getTime()

  it('defaults to the last 90 days', () => {
    expect(defaultCorrectionFilter(7, now)).toEqual({ site: 7, from: '2026-09-10', until: '2026-12-09', user: '', kind: '', source: '', text: '' })
    expect(periodCheck({ from: '2026-09-10', until: '2026-12-09' })).toBe('ok')
    expect(periodCheck({ from: '2026-12-10', until: '2026-12-09' })).toBe('order')
    expect(periodCheck({ from: '', until: '2026-12-09' })).toBe('invalid')
    expect(periodCheck({ from: '2026-02-30', until: '2026-12-09' })).toBe('invalid')
  })

  it('builds the query of a page from the filters', () => {
    const f = { ...defaultCorrectionFilter(7, now), user: ' muster ', kind: 'DELETE', source: 'web:entry', text: ' Strom ' }
    const q = new URLSearchParams(correctionsQuery(f, 'de', 2))
    expect(q.get('site')).toBe('7')
    expect(q.get('from')).toBe(isoWithOffset(new Date(2026, 8, 10).getTime()))
    expect(q.get('until')).toBe(isoWithOffset(new Date(2026, 11, 9, 23, 59, 59, 999).getTime()))
    expect(q.get('user')).toBe('muster')
    expect(q.get('kind')).toBe('DELETE')
    expect(q.get('source')).toBe('web:entry')
    expect(q.get('q')).toBe('Strom')
    expect(q.get('offset')).toBe('100')
    expect(q.get('limit')).toBe('50')
    expect(q.get('lang')).toBe('de')
    const all = new URLSearchParams(correctionsQuery(defaultCorrectionFilter('all', now), 'en'))
    expect(all.has('site')).toBe(false)
    expect(all.has('user')).toBe(false)
    expect(all.has('kind')).toBe(false)
    expect(all.get('offset')).toBe('0')
  })

  it('exports with the same filters, without paging', () => {
    const f = { ...defaultCorrectionFilter(7, now), kind: 'UPDATE' }
    const path = correctionsExportPath(f, 'xlsx', 'de')
    expect(path.startsWith('/web/corrections/export?')).toBe(true)
    const q = new URLSearchParams(path.split('?')[1])
    expect(q.get('format')).toBe('xlsx')
    expect(q.get('site')).toBe('7')
    expect(q.get('kind')).toBe('UPDATE')
    expect(q.has('offset')).toBe(false)
    expect(q.has('limit')).toBe(false)
    expect(exportFileName('csv', 'korrekturen', now)).toBe('korrekturen-2026-12-09.csv')
  })

  it('reads the overview answer (row fields flat or nested)', () => {
    const list = correctionList({
      total: 120,
      corrections: [
        { id: 1, timestamp: '2026-11-01T00:00:00Z', kind: 'UPDATE', oldValue: '12,0', newValue: '13,0', changedAt: '2026-11-02T08:00:00Z', user: 'Muster', reason: 'Tippfehler', source: 'web:entry', rowId: 5, rowName: 'Strom', path: ['Musterwerk', 'Halle 1'], unit: 'kWh' },
        { id: 2, timestamp: '2026-11-01T00:00:00Z', kind: 'DELETE', oldValue: '4', newValue: null, changedAt: '2026-11-02T09:00:00Z', user: null, reason: null, source: 'cc', row: { id: 6, name: 'Gas', path: 'Musterwerk › Halle 2' } },
        { id: 3 },
      ],
    })
    expect(list.total).toBe(120)
    expect(correctionList({ corrections: [], users: ['Muster', 3] }).users).toEqual(['Muster'])
    expect(list.corrections).toHaveLength(2)
    expect(list.corrections[0]).toMatchObject({ rowId: 5, rowName: 'Strom', path: 'Musterwerk › Halle 1', unit: 'kWh' })
    expect(list.corrections[1]).toMatchObject({ rowId: 6, rowName: 'Gas', path: 'Musterwerk › Halle 2', kind: 'DELETE' })
    expect(correctionEntry(null)).toBeNull()
    expect(correctionList([]).total).toBe(0)
    expect(pageCount(120)).toBe(3)
    expect(pageCount(0)).toBe(1)
    expect(sourceKey('web:entry')).toBe('webEntry')
    expect(sourceKey('cc')).toBe('cc')
  })
})

describe('CSV import plausibility', () => {
  it('reads the warnings of a preview row (first five)', () => {
    const warnings = Array.from({ length: 7 }, (_, i) => ({ timestamp: `2026-11-0${i + 1}T00:00:00Z`, value: i, text: 'Zählerstand fällt' }))
    const r = importRowWarnings({ warnings, warningCount: 12 })
    expect(r.count).toBe(12)
    expect(r.first).toHaveLength(5)
    expect(r.first[0]).toEqual({ timestamp: '2026-11-01T00:00:00Z', value: 0, text: 'Zählerstand fällt' })
    expect(importRowWarnings({ warnings: 3, warningList: ['außerhalb der Grenzwerte'] })).toEqual({ count: 3, first: [{ timestamp: null, value: null, text: 'außerhalb der Grenzwerte' }] })
    expect(importRowWarnings({})).toEqual({ count: 0, first: [] })
    /* the server's preview row and a row of the apply's 409 */
    expect(importRowWarnings({ warnings: 9, firstWarnings: warnings.slice(0, 5) })).toMatchObject({ count: 9, first: { length: 5 } })
    expect(importRowWarnings({ count: 2, first: [{ text: 'außerhalb der Grenzwerte' }] }).count).toBe(2)
  })

  it('needs the confirmation and, when overwriting conflicts, the reason', () => {
    const base = { conflict: 'keep' as const, conflicts: 3, warnings: 0, confirmed: false, reason: '' }
    expect(importApplyExtras(base)).toEqual({ extras: {} })
    expect(importApplyExtras({ ...base, warnings: 2 })).toEqual({ problem: 'corrections.import.confirmMissing' })
    expect(importApplyExtras({ ...base, warnings: 2, confirmed: true })).toEqual({ extras: { confirmWarnings: true } })
    expect(importApplyExtras({ ...base, conflict: 'overwrite' })).toEqual({ problem: 'corrections.reason.required' })
    expect(importApplyExtras({ ...base, conflict: 'overwrite', reason: ' Neue Datei ' })).toEqual({ extras: { reason: 'Neue Datei' } })
    expect(importApplyExtras({ ...base, conflict: 'overwrite', conflicts: 0 })).toEqual({ extras: {} })
  })
})

describe('menu', () => {
  it('"Korrekturen" is a page of "Zähler und Daten" for everyone (design system 4.1)', () => {
    const none = { appointments: 0, maintenance: 0, readings: 0, readingsReview: 0, actionPlans: 0, nonconformities: 0, legal: 0, meters: 0, basedata: 0, equipment: 0, notes: 0, alarms: 0, alarmsOpen: 0, reports: 0, contracts: 0, invoices: 0, costs: 0, certificates: 0 }
    expect(menuGroups(none as never)).toEqual([])
    const groups = menuGroups(none as never, { withPages: true })
    /* Auswertungen: Zielvergleich, Gruppenvergleich; Zähler und Daten: Karte, merged series, allocations, corrections */
    expect(groups.map((g) => g.id)).toEqual(['analytics', 'assets'])
    expect(groups[1].modules.at(-1)).toEqual({ key: 'corrections', route: 'corrections', count: 0, open: 0, page: true })
    /* tender point 14: "Steuerung" only with readable control points, placed after "Alarme" */
    expect(menuGroups({ ...none, alarms: 2, operation: 1 } as never, { withPages: true }).find((g) => g.id === 'operations')!.modules.map((m) => m.key)).toEqual(['alarms', 'operation'])
    expect(groupOfRoute('corrections')).toBe('assets')
    expect(groupPages()).toEqual([
      { key: 'compare', group: 'analytics' },
      { key: 'groupCompare', group: 'analytics' },
      { key: 'loadFigures', group: 'analytics' },
      { key: 'operation', group: 'operations' },
      { key: 'map', group: 'assets' },
      { key: 'merges', group: 'assets' },
      { key: 'allocations', group: 'assets' },
      { key: 'corrections', group: 'assets' },
    ])
    expect(groupOfRoute('compare')).toBe('analytics')
    /* R19: "Gruppenvergleich" and "Umlagen" */
    expect(groupOfRoute('groupCompare')).toBe('analytics')
    expect(groupOfRoute('allocations')).toBe('assets')
    expect(groups[0].modules.map((m) => m.key)).toEqual(['compare', 'groupCompare'])
    /* R07: "Zusammengeführte Reihen" */
    expect(groupOfRoute('merges')).toBe('assets')
    expect(groups[1].modules.map((m) => m.key)).toEqual(['map', 'merges', 'allocations', 'corrections'])
    /* R15: "Lastgang-Kennzahlen" only with meters, in "Auswertungen" */
    const all = menuGroups({ ...none, meters: 3, equipment: 1, reports: 2 } as never, { withPages: true, analyses: true })
    expect(all[0].modules.map((m) => m.key)).toEqual(['analyses', 'reports', 'compare', 'groupCompare', 'loadFigures'])
    expect(all.find((g) => g.id === 'assets')!.modules.map((m) => m.key)).toEqual(['meters', 'equipment', 'map', 'merges', 'allocations', 'corrections'])
    expect(groupOfRoute('loadFigures')).toBe('analytics')
    expect(groupOfRoute('analysis')).toBe('analytics')
  })
})
