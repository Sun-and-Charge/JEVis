/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import type { ReportConfig } from '../src/api/reports'
import { config } from './fixtures/reportConfig'
import {
  canRunNow,
  checkReport,
  cloneReportForm,
  defaultAggregation,
  hasProblems,
  joinPeriod,
  lastCompletePeriod,
  mergeReportForm,
  moveRow,
  newRowForm,
  optionsWith,
  recipientCount,
  reportBody,
  reportChanges,
  reportForm,
  runStatusDetail,
  runStatusKind,
  splitPeriod,
  templateFileName,
  zonedInput,
  zonedIso,
} from '../src/reports/edit'

const opts = (c: ReportConfig) => ({
  version: c.version,
  customSchedule: null,
  people: c.people ?? [],
  known: { users: c.recipients.users.map((u) => ({ ...u, kind: 'USER' })), groups: c.recipients.groups.map((g) => ({ ...g, kind: 'GROUP' })) },
})

describe('report editor helpers', () => {
  it('builds the form from the config (object as id or {id, name}, start in the report zone)', () => {
    const f = reportForm(config())
    expect(f.name).toBe('Monatsbericht Musterwerk')
    expect(f.startRecord).toBe('2026-12-01T00:00')
    expect(f.rows.map((r) => [r.object, r.objectName, r.linkId, r.variable])).toEqual([
      [9001, 'Strom - Gesamt', 24010, 'r1'],
      [9002, 'Gas - Gesamt', 24020, 'r2'],
    ])
    expect(f.recipients.people).toEqual([501, 601])
    expect(f.recipients.addresses).toBe('energie@example.org')
  })

  it('finds no changes in an untouched form and sends only the changed blocks', () => {
    const c = config()
    const initial = reportForm(c)
    const form = cloneReportForm(initial)
    expect(reportChanges(initial, form).size).toBe(0)
    expect(reportBody(initial, form, opts(c))).toBeNull()

    form.rows[0].title = 'Strom gesamt'
    form.recipients.people = [501, 601, 502]
    const body = reportBody(initial, form, opts(c))!
    expect(Object.keys(body).sort()).toEqual(['recipients', 'rows', 'version'])
    expect(body.rows![0]).toMatchObject({ linkId: 24010, object: 9001, title: 'Strom gesamt', variable: 'r1', previousYear: true })
    expect(body.recipients).toMatchObject({ users: [501, 502], groups: [601], addresses: ['energie@example.org'] })
  })

  it('sends the general block with the start as ISO in the report zone', () => {
    const c = config()
    const initial = reportForm(c)
    const form = cloneReportForm(initial)
    form.startRecord = '2027-07-01T00:00'
    form.enabled = false
    const body = reportBody(initial, form, opts(c))!
    expect(body.general).toEqual({ enabled: false, schedule: 'MONTHLY', startRecord: '2027-07-01T00:00:00+02:00', timeZone: 'Europe/Berlin', pdf: true, customSchedule: null })
    expect(body.rows).toBeUndefined()
  })

  it('converts wall times of a zone both ways (summer and winter time)', () => {
    expect(zonedIso('2026-01-15T06:30', 'Europe/Berlin')).toBe('2026-01-15T06:30:00+01:00')
    expect(zonedIso('2026-07-15T06:30', 'Europe/Berlin')).toBe('2026-07-15T06:30:00+02:00')
    expect(zonedIso('2026-07-15T06:30', 'UTC')).toBe('2026-07-15T06:30:00+00:00')
    expect(zonedIso('nonsense', 'UTC')).toBeNull()
    expect(zonedInput('2026-07-15T04:30:00Z', 'Europe/Berlin')).toBe('2026-07-15T06:30')
    expect(zonedInput('x', 'Europe/Berlin')).toBe('')
  })

  it('splits and joins periods', () => {
    expect(splitPeriod('FIXED/YEAR')).toEqual({ mode: 'FIXED', fixed: 'YEAR' })
    expect(splitPeriod('')).toEqual({ mode: 'CURRENT', fixed: '' })
    expect(joinPeriod('RELATIVE', '')).toBe('RELATIVE/YEAR')
    expect(joinPeriod('LAST', 'MONTH')).toBe('LAST')
    expect(optionsWith(['A', 'B'], 'C')).toEqual(['A', 'B', 'C'])
    expect(optionsWith(['A', 'B'], 'A')).toEqual(['A', 'B'])
  })

  it('creates new rows from the picker and moves rows', () => {
    const r = newRowForm({ id: 9003, name: 'Fernwärme' }, 'Value', 'MONTHLY')
    expect(r).toMatchObject({ linkId: null, object: 9003, title: 'Fernwärme', aggregation: 'DAILY', period: 'CURRENT', previousYear: false })
    expect(defaultAggregation('YEARLY')).toBe('MONTHLY')
    expect(defaultAggregation('DAILY')).toBe('HOURLY')
    expect(moveRow(['a', 'b', 'c'], 2, -1)).toEqual(['a', 'c', 'b'])
    expect(moveRow(['a', 'b', 'c'], 0, -1)).toEqual(['a', 'b', 'c'])
  })

  it('checks name, schedule, rows and addresses', () => {
    const f = reportForm(config())
    expect(hasProblems(checkReport(f, { customSchedule: false }))).toBe(false)
    f.name = ' '
    f.rows[1].title = ''
    f.recipients.cc = 'kein-mail'
    f.schedule = 'CUSTOM'
    const p = checkReport(f, { customSchedule: false })
    expect(p.name?.key).toBe('registerEdit.problem.nameRequired')
    expect(p.schedule?.key).toBe('reportEdit.problem.schedule')
    expect(p.row[f.rows[1].key]?.key).toBe('reportEdit.problem.rowTitle')
    expect(p.cc?.params).toEqual({ list: 'kein-mail' })
    expect(checkReport(f, { customSchedule: true }).schedule).toBeUndefined()
    f.rows = Array.from({ length: 101 }, (_, i) => newRowForm({ id: 9000 + i, name: 'Strom - Gesamt' }, 'Value'))
    expect(checkReport(f, { customSchedule: true }).rows?.key).toBe('reportEdit.problem.tooManyRows')
  })

  it('keeps own changed blocks on top of a newer version', () => {
    const c = config()
    const initial = reportForm(c)
    const form = cloneReportForm(initial)
    form.name = 'Monatsbericht neu'
    const server = reportForm(config({ version: 'v2', recipients: { ...c.recipients, subject: 'Neu' } }))
    const merged = mergeReportForm(initial, form, server)
    expect(merged.name).toBe('Monatsbericht neu')
    expect(merged.recipients.subject).toBe('Neu')
  })

  it('maps run status, detail text, recipients and the run-now period', () => {
    expect(runStatusKind(null)).toBeNull()
    expect(runStatusKind({ status: 'WAITING' })).toBe('waiting')
    expect(runStatusKind({ status: 'FAILED' })).toBe('failed')
    expect(runStatusKind({ status: 'WHATEVER' })).toBe('unknown')
    const t = (k: string, v?: Record<string, unknown>) => `${k}${v ? JSON.stringify(v) : ''}`
    const text = runStatusDetail({ status: 'WAITING', message: 'Gas ohne Daten', periodStart: '2026-11-01T00:00:00Z', at: '2026-12-01T06:00:00Z', kind: 'NOW' }, (ms) => String(ms), t)
    expect(text).toContain('reports.status.period')
    expect(text).toContain('reports.status.atNow')
    expect(text.endsWith('Gas ohne Daten')).toBe(true)
    expect(recipientCount(config().recipients)).toBe(3)
    expect(recipientCount({ ...config().recipients, enabled: false })).toBe(0)
    expect(canRunNow('MONTHLY')).toBe(true)
    expect(canRunNow('CUSTOM')).toBe(false)
    expect(lastCompletePeriod([{ start: 'b', end: '', current: true }, { start: 'a', end: 'b', current: false }])?.start).toBe('a')
    expect(templateFileName(null, 'Monatsbericht Musterwerk', 'xlsx')).toBe('Monatsbericht_Musterwerk_Vorlage.xlsx')
    expect(templateFileName('Vorlage.docx', 'X', 'docx')).toBe('Vorlage.docx')
  })
})
