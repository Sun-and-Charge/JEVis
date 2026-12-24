/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import { HttpError } from '../src/api/http'
import type { AttributeField } from '../src/api/objects'
import {
  channelParents,
  cycleText,
  dataSourceErrorText,
  emptyChannelForm,
  initialDrafts,
  errorCode,
  newChannelRequest,
  missingDaysText,
  overdueReasonText,
  sourceDetailOf,
  sourcesOf,
  stateBadge,
  targetClassesOf,
  targetClassOptions,
  targetField,
  targetText,
  targetValue,
} from '../src/admin/datasources'
import {
  acceptedFile,
  columnsProblem,
  fileProblem,
  formatProblem,
  importRequest,
  importTargetText,
  initialColumns,
  initialFormat,
  mergeColumns,
  parseRequest,
  resultTotals,
  timestampSpec,
  type ColumnSetting,
} from '../src/admin/csvImport'
import { i18n } from '../src/i18n'

/* E10.4 pure helpers of the data source pages and the CSV import; neutral data. */

const t = (key: string, values?: Record<string, unknown>, plural?: number) =>
  plural == null ? i18n.global.t(key, values ?? {}) : i18n.global.t(key, values ?? {}, plural)

describe('overdue reason (ReadoutCheck)', () => {
  it('explains why a channel or data point is overdue', () => {
    i18n.global.locale.value = 'de'
    expect(overdueReasonText('NO_READOUT', 24, t)).toBe('Noch nie ausgelesen')
    expect(overdueReasonText('READOUT_LATE', 48, t)).toBe('Letzte Auslesung zu alt (Grenze 48 h)')
    expect(overdueReasonText('ROW_LATE', null, t)).toBe('Eine Datenreihe bekommt keine neuen Werte (Grenze 24 h)')
    expect(overdueReasonText(null, 24, t)).toBeNull()
    expect(overdueReasonText('SOMETHING', 24, t)).toBeNull()
  })
})

describe('missing days of a target row (R08)', () => {
  it('says complete or lists the days with gaps', () => {
    i18n.global.locale.value = 'de'
    expect(missingDaysText(null, 'de-DE', t)).toBeNull()
    expect(missingDaysText({ from: '2026-11-23', until: '2026-12-23', count: 0, days: [] }, 'de-DE', t)).toEqual({ text: 'Vollständig (letzte 31 Tage)', title: null, gaps: false })
    const m = missingDaysText(
      { from: '2026-11-23', until: '2026-12-23', count: 2, days: [{ date: '2026-12-05', found: 0, expected: 96 }, { date: '2026-12-06', found: 95, expected: 96 }] },
      'de-DE',
      t,
    )
    expect(m?.text).toBe('2 Tage mit Lücken (letzte 31 Tage)')
    expect(m?.title).toBe('05.12.2026: 0 von 96 Werten\n06.12.2026: 95 von 96 Werten')
    expect(m?.gaps).toBe(true)
  })
})

describe('data source state and cycle', () => {
  it('maps the run state to a badge', () => {
    expect(stateBadge('OK')).toEqual({ key: 'ok', cls: 'is-done' })
    expect(stateBadge('ERROR')).toEqual({ key: 'error', cls: 'is-overdue' })
    expect(stateBadge('idle').key).toBe('idle')
    expect(stateBadge(null).key).toBe('none')
    expect(stateBadge('SOMETHING').key).toBe('none')
  })

  it('formats the cycle', () => {
    i18n.global.locale.value = 'de'
    expect(cycleText(15 * 60_000, t)).toBe('alle 15 Minuten')
    expect(cycleText(60_000, t)).toBe('jede Minute')
    expect(cycleText(3_600_000, t)).toBe('stündlich')
    expect(cycleText(2 * 3_600_000, t)).toBe('alle 2 Stunden')
    expect(cycleText(86_400_000, t)).toBe('täglich')
    expect(cycleText(30_000, t)).toBe('alle 30 Sekunden')
    expect(cycleText(450_000, t)).toBe('alle 7,5 Minuten')
    expect(cycleText(90 * 60_000, t)).toBe('alle 90 Minuten')
    expect(cycleText(90 * 60_000 + 30_000, t)).toBe('alle 90,5 Minuten')
    expect(cycleText(5_400_000 + 1_800_000, t)).toBe('alle 2 Stunden')
    expect(cycleText(2.25 * 3_600_000, t)).toBe('alle 135 Minuten')
    expect(cycleText(450_000, t, 'en-US')).toBe('alle 7.5 Minuten')
    expect(cycleText(61_001, t)).toBe('alle 61001 ms')
    expect(cycleText(1500, t)).toBe('alle 1500 ms')
    expect(cycleText(0, t)).toBe('–')
    expect(cycleText(null, t)).toBe('–')
    i18n.global.locale.value = 'en'
    expect(cycleText(15 * 60_000, t)).toBe('every 15 minutes')
    i18n.global.locale.value = 'de'
  })
})

describe('data source answers', () => {
  it('normalizes the list and the channel counts', () => {
    const list = sourcesOf({ sources: [{ id: 1, name: 'Quelle A', className: 'OPC UA Server' }, { name: 'ohne id' }] })
    expect(list).toHaveLength(1)
    expect(list[0].channels).toEqual({ total: 0, overdue: 0, withoutTarget: 0 })
    expect(sourcesOf([{ id: 2, name: 'B', className: 'X', channels: { total: '3', overdue: 1 } }])[0].channels).toEqual({ total: 3, overdue: 1, withoutTarget: 0 })
    expect(sourcesOf(null)).toEqual([])
  })

  it('normalizes the detail and offers the source and its channels as parents', () => {
    const d = sourceDetailOf({
      id: 1,
      name: 'Quelle A',
      className: 'OPC UA Server',
      targets: [
        { id: 11, name: 'Kanal 1', className: 'OPC UA Channel', channel: { id: 11, name: 'Kanal 1' }, targets: [{ id: 50, name: 'Zähler 1' }, { foo: 1 }] },
        { id: 12, name: 'Punkt', className: 'CSV Data Point', channel: { id: 11, name: 'Kanal 1' } },
        { id: 13, name: 'Kanal 2', className: 'OPC UA Channel', channel: { id: 13, name: 'Kanal 2' } },
      ],
    })!
    expect(d.targets[0].targets).toHaveLength(1)
    expect(d.targets[1].targets).toEqual([])
    expect(channelParents(d).map((p) => p.id)).toEqual([1, 11, 13])
    const withDirs = channelParents({ ...d, containers: [{ id: 7, name: 'Kanäle', path: [] }, { id: 8, name: 'Ablage', path: ['Kanäle'] }] })
    expect(withDirs.map((p) => p.name)).toEqual(['Quelle A', 'Kanäle', 'Kanäle › Ablage', 'Kanal 1', 'Kanal 2'])
    expect(sourceDetailOf(null)).toBeNull()
  })

  it('writes the target text', () => {
    expect(targetText({ id: 5, name: 'Zähler 1', attribute: 'Value' })).toBe('Zähler 1')
    expect(targetText({ id: 5, name: 'Zähler 1', attribute: 'Status' })).toBe('Zähler 1 · Status')
    expect(targetText({ id: 5 })).toBe('5')
  })
})

describe('target attribute', () => {
  const f = (name: string, editor: AttributeField['editor'] = 'text'): AttributeField => ({ name, editor, value: null })

  it('finds Target, Target ID or Target Id', () => {
    expect(targetField([f('Target'), f('Target ID')], 'Target ID')?.name).toBe('Target ID')
    expect(targetField([f('Target')], 'Target Id')?.name).toBe('Target')
    expect(targetField([f('Name'), f('Target ID')])?.name).toBe('Target ID')
    expect(targetField([f('Target Id'), f('Target')])?.name).toBe('Target')
    expect(targetField([f('Value')])).toBeNull()
  })

  it('writes "<id>:<attribute>", the id only for object targets', () => {
    expect(targetValue(f('Target', 'attributeTarget'), { id: 7, attribute: 'Value' })).toBe('7:Value')
    expect(targetValue(f('Target', 'text'), { id: 7, attribute: 'Value' })).toBe('7:Value')
    expect(targetValue(f('Target', 'objectTarget'), { id: 7, attribute: 'Value' })).toBe('7')
    expect(targetValue(f('Target'), { id: 7, attribute: null })).toBe('7')
  })
})

describe('new channel request', () => {
  const unit = { label: 'kWh', formula: 'kWh', prefix: 'NONE' }
  const FIELDS: AttributeField[] = [
    { name: 'Node ID', editor: 'text', value: null },
    { name: 'Value Index', editor: 'integer', value: null },
    { name: 'Enabled', editor: 'boolean', value: null },
  ]

  it('builds the request with the filled fields only', () => {
    const drafts = { ...initialDrafts(FIELDS, 'de'), 'Node ID': 'ns=2;s=A', 'Value Index': '3' }
    const form = { ...emptyChannelForm(1), className: 'OPC UA Channel', name: ' Kanal 3 ', drafts, rowParent: 40, unit, period: 'pt15m' }
    expect(newChannelRequest(form, FIELDS, 'de')).toEqual({
      parent: 1,
      request: { className: 'OPC UA Channel', name: 'Kanal 3', attributes: { 'Node ID': 'ns=2;s=A', 'Value Index': 3 }, row: { parent: 40, name: 'Kanal 3', unit, period: 'PT15M', cleanData: true } },
    })
  })

  it('checks the form and the fields', () => {
    const ok = { ...emptyChannelForm(1), className: 'C', name: 'N', rowParent: 40 }
    expect(newChannelRequest({ ...ok, parent: null })).toEqual({ problem: 'datasources.problem.parent' })
    expect(newChannelRequest({ ...ok, className: null })).toEqual({ problem: 'datasources.problem.className' })
    expect(newChannelRequest({ ...ok, name: ' ' })).toEqual({ problem: 'datasources.problem.name' })
    expect(newChannelRequest({ ...ok, rowParent: null })).toEqual({ problem: 'datasources.problem.rowParent' })
    expect(newChannelRequest({ ...ok, period: 'xyz' })).toEqual({ problem: 'objects.problem.period' })
    expect(newChannelRequest({ ...ok, drafts: { 'Value Index': '1,5' } }, FIELDS, 'de')).toMatchObject({ problem: 'objects.problem.integer', field: 'Value Index' })
    const r = newChannelRequest({ ...ok, rowName: 'Reihe', cleanData: false })
    expect('request' in r && r.request.row).toEqual({ parent: 40, name: 'Reihe', cleanData: false })
    expect('request' in r && r.request.attributes).toEqual({})
  })

  it('offers only creatable target classes and drops target fields', () => {
    const list = targetClassesOf([{ name: 'A', fields: [{ name: 'Target', editor: 'text', value: null }, { name: 'Path', editor: 'text', value: null }] }, { name: 'B', canCreate: false }, { foo: 1 }])
    expect(list.map((c) => c.name)).toEqual(['A', 'B'])
    expect(list[0].fields!.map((f) => f.name)).toEqual(['Path'])
    expect(targetClassOptions(list).map((c) => c.name)).toEqual(['A'])
  })
})

describe('errors', () => {
  it('reads the code and localizes the E10.4 codes', () => {
    i18n.global.locale.value = 'de'
    const expired = new HttpError(404, JSON.stringify({ code: 'IMPORT_EXPIRED' }))
    expect(errorCode(expired)).toBe('IMPORT_EXPIRED')
    expect(dataSourceErrorText(expired, t)).toContain('erneut hoch')
    expect(errorCode(new HttpError(422, JSON.stringify({ error: 'TOO_LARGE' })))).toBe('TOO_LARGE')
    expect(dataSourceErrorText(new HttpError(422, JSON.stringify({ code: 'BAD_FORMAT', message: 'Spalte 1' })), t)).toBe('Das Datums- oder Zeitformat ist ungültig. (Spalte 1)')
    expect(errorCode(new Error('x'))).toBeNull()
  })
})

describe('CSV import settings', () => {
  const detected = {
    charset: 'UTF-8',
    delimiter: ';',
    quote: '"',
    headerRows: 1,
    decimalSeparator: ',',
    columns: [
      { index: 0, header: 'Zeit', kind: 'DATETIME', format: 'dd.MM.yyyy HH:mm' },
      { index: 1, header: 'Wert A', kind: 'NUMBER' },
      { index: 2, header: 'Notiz', kind: 'TEXT' },
      { index: 3, header: 'Wert B', kind: 'NUMBER' },
    ],
  }
  const row = { id: 50, name: 'Zähler 1', attribute: 'Value' }

  it('accepts csv, txt and xlsx up to 20 MB', () => {
    expect(acceptedFile('daten.CSV')).toBe(true)
    expect(acceptedFile('daten.xlsx')).toBe(true)
    expect(acceptedFile('daten.xls')).toBe(false)
    expect(fileProblem({ name: 'a.pdf', size: 1 })).toBe('csvImport.problem.fileType')
    expect(fileProblem({ name: 'a.csv', size: 21 * 1024 * 1024 })).toBe('csvImport.problem.fileSize')
    expect(fileProblem({ name: 'a.csv', size: 100 })).toBeNull()
  })

  it('prefills the format and the column roles', () => {
    const f = initialFormat({ detected, sheets: null }, 'Europe/Berlin')
    expect(f).toEqual({ sheet: '', charset: 'UTF-8', delimiter: ';', quote: '"', headerRows: '1', decimalSeparator: ',', thousandSeparator: '', timezone: 'Europe/Berlin' })
    const cols = initialColumns(detected.columns, row)
    expect(cols.map((c) => c.role)).toEqual(['dateTime', 'value', 'ignore', 'value'])
    expect(cols[0].format).toBe('dd.MM.yyyy HH:mm')
    expect(cols[1].target).toEqual(row)
    expect(cols[3].target).toBeNull()
  })

  it('uses date and time columns without a date-time column', () => {
    const cols = initialColumns([
      { index: 0, header: 'Datum', kind: 'DATE', format: 'dd.MM.yyyy' },
      { index: 1, header: 'Uhrzeit', kind: 'TIME' },
      { index: 2, header: 'Wert', kind: 'NUMBER' },
    ])
    expect(cols.map((c) => c.role)).toEqual(['date', 'time', 'value'])
    expect(cols[1].format).toBe('HH:mm')
    expect(timestampSpec(cols)).toEqual({ date: { column: 0, format: 'dd.MM.yyyy' }, time: { column: 1, format: 'HH:mm' } })
  })

  it('checks the timestamp and the value columns', () => {
    const base = (over: Partial<ColumnSetting>[]): ColumnSetting[] => over.map((o, i) => ({ index: i, header: 'S' + i, kind: 'TEXT', role: 'ignore', format: '', target: null, ...o }))
    expect(columnsProblem(base([{ role: 'value', target: row }]))).toEqual({ problem: 'csvImport.problem.noTimestamp' })
    expect(columnsProblem(base([{ role: 'dateTime', format: 'ISO' }, { role: 'dateTime', format: 'ISO' }]))).toEqual({ problem: 'csvImport.problem.timestampTwice' })
    expect(columnsProblem(base([{ role: 'dateTime', format: 'ISO' }, { role: 'date', format: 'x' }]))).toEqual({ problem: 'csvImport.problem.timestampMixed' })
    expect(columnsProblem(base([{ role: 'date', format: 'dd.MM.yyyy' }]))).toEqual({ problem: 'csvImport.problem.timeMissing' })
    expect(columnsProblem(base([{ role: 'time', format: 'HH:mm' }]))).toEqual({ problem: 'csvImport.problem.dateMissing' })
    expect(columnsProblem(base([{ role: 'dateTime', format: ' ' }]))).toMatchObject({ problem: 'csvImport.problem.format' })
    expect(columnsProblem(base([{ role: 'dateTime', format: 'ISO' }]))).toEqual({ problem: 'csvImport.problem.noValue' })
    expect(columnsProblem(base([{ role: 'dateTime', format: 'ISO' }, { role: 'value' }]))).toEqual({ problem: 'csvImport.problem.noTarget', values: { name: 'S1' } })
    const many = base([{ role: 'dateTime', format: 'ISO' }, ...Array.from({ length: 51 }, () => ({ role: 'value' as const, target: row }))])
    expect(columnsProblem(many)).toMatchObject({ problem: 'csvImport.problem.tooManyColumns' })
  })

  it('checks the format settings', () => {
    const f = initialFormat({ detected, sheets: null }, 'UTC')
    expect(formatProblem(f, false)).toBeNull()
    expect(formatProblem({ ...f, headerRows: '-1' }, false)).toEqual({ problem: 'csvImport.problem.headerRows' })
    expect(formatProblem({ ...f, delimiter: '' }, false)).toEqual({ problem: 'csvImport.problem.delimiter' })
    expect(formatProblem({ ...f, delimiter: '' }, true)).toBeNull()
    expect(formatProblem({ ...f, thousandSeparator: ',' }, false)).toEqual({ problem: 'csvImport.problem.thousand' })
    expect(formatProblem({ ...f, timezone: '' }, false)).toEqual({ problem: 'csvImport.problem.timezone' })
  })

  it('builds the request body of preview and import', () => {
    const f = { ...initialFormat({ detected, sheets: null }, 'Europe/Berlin'), thousandSeparator: '.' }
    const cols = initialColumns(detected.columns, row)
    cols[3].role = 'ignore'
    const r = importRequest('tok-1', f, cols, { conflict: 'overwrite', recalculate: true, note: ' Nachtrag ' })
    expect(r).toEqual({
      request: {
        token: 'tok-1',
        charset: 'UTF-8',
        delimiter: ';',
        quote: '"',
        headerRows: 1,
        decimalSeparator: ',',
        thousandSeparator: '.',
        timezone: 'Europe/Berlin',
        timestamp: { dateTime: { column: 0, format: 'dd.MM.yyyy HH:mm' } },
        columns: [{ column: 1, target: '50:Value' }],
        conflict: 'overwrite',
        recalculate: true,
        note: 'Nachtrag',
      },
    })
    const x = importRequest('tok-2', { ...f, sheet: 'Blatt 2' }, cols, { conflict: 'keep', recalculate: false, xlsx: true })
    expect('request' in x && x.request.sheet).toBe('Blatt 2')
    expect('request' in x && 'note' in x.request).toBe(false)
    expect(importRequest('tok', f, initialColumns(detected.columns), { conflict: 'keep', recalculate: false })).toMatchObject({ problem: 'csvImport.problem.noTarget' })
  })

  it('takes the detected thousands separator and builds the parse body', () => {
    const f = initialFormat({ detected: { ...detected, thousandSeparator: '.' }, sheets: null }, 'UTC')
    expect(f.thousandSeparator).toBe('.')
    expect(parseRequest('tok', f, false)).toEqual({ token: 'tok', headerRows: 1, decimalSeparator: ',', delimiter: ';', quote: '"', charset: 'UTF-8', thousandSeparator: '.' })
    expect(parseRequest('tok', { ...f, delimiter: '	', thousandSeparator: '' }, false)).toMatchObject({ delimiter: '	' })
    expect(parseRequest('tok', { ...f, sheet: 'Blatt 2', thousandSeparator: '' }, true)).toEqual({ token: 'tok', headerRows: 1, decimalSeparator: ',', sheet: 'Blatt 2' })
    expect(parseRequest('tok', { ...f, headerRows: 'x' }, false)).toBeNull()
  })

  it('keeps the column settings when the file is read anew', () => {
    const before = initialColumns(detected.columns, row)
    before[3] = { ...before[3], target: { id: 51, name: 'Zähler 2', attribute: 'Value' } }
    before[2] = { ...before[2], role: 'value' }
    const after = mergeColumns(before, [detected.columns[0], detected.columns[1], { index: 2, header: 'Anders', kind: 'NUMBER' }, detected.columns[3]], row)
    expect(after[1].target).toEqual(row)
    expect(after[2]).toMatchObject({ header: 'Anders', role: 'value', target: null })
    expect(after[3].target?.id).toBe(51)
    expect(after.filter((c) => c.target?.id === 50)).toHaveLength(1)
  })

  it('names targets and sums the result', () => {
    expect(importTargetText({ id: 5, name: 'Zähler 1', attribute: 'Value' })).toBe('Zähler 1')
    expect(importTargetText('5:Value')).toBe('5:Value')
    expect(importTargetText(null)).toBe('–')
    expect(resultTotals([{ written: 3, kept: 1, failed: 0 }, { written: 2, kept: 0, failed: 1 }])).toEqual({ written: 5, kept: 1, failed: 1 })
  })
})
