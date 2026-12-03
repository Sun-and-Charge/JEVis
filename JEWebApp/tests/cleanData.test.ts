/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import type { AttributeField } from '../src/api/objects'
import {
  bulkRequest,
  bulkValueText,
  configForm,
  configJson,
  configProblem,
  emptyBulkForm,
  formSections,
  gapEntryForm,
  gapEntryJson,
  GAP_TYPES,
  msToSecondsText,
  newGapEntry,
  pathText,
  shortPathText,
  recalcFrom,
  recalcTotals,
  secondsToMs,
  withGapType,
  type DeltaForm,
  type GapFillingForm,
  type LimitsForm,
} from '../src/admin/cleanData'
import { draftValue } from '../src/admin/objects'

/* E10.3 pure helpers: sections, structured JSON editors, checks, recalculation and bulk requests. */

const names = { step: (n: number) => `Stufe ${n}` }
const field = (name: string, over: Partial<AttributeField> = {}): AttributeField => ({ name, editor: 'text', value: null, ...over })

describe('form sections', () => {
  it('groups the fields of Clean Data by the contract', () => {
    const fields = ['Value', 'Enabled', 'Gap Filling Config', 'Limits Enabled', 'Period', 'Alarm Enabled', 'GapFilling Enabled', 'Limits Configuration', 'Delta Config', 'Alarm Log', 'Custom'].map((n) => field(n))
    const s = formSections('Clean Data', fields)
    expect(s.map((x) => x.key)).toEqual(['general', 'limits', 'delta', 'gapFilling', 'alarm', 'more'])
    expect(s[0].fields.map((f) => f.name)).toEqual(['Enabled', 'Period'])
    expect(s[1].fields.map((f) => f.name)).toEqual(['Limits Enabled', 'Limits Configuration'])
    expect(s[3].fields.map((f) => f.name)).toEqual(['GapFilling Enabled', 'Gap Filling Config'])
    expect(s[4].fields.map((f) => f.name)).toEqual(['Alarm Enabled', 'Alarm Log'])
    expect(s[5].fields.map((f) => f.name)).toEqual(['Value', 'Custom'])
  })

  it('orders a calculation around its output', () => {
    const fields = ['DIV0 Handling', 'All Zero Value', 'Expression', 'Static Value', 'Enabled'].map((n) => field(n))
    const s = formSections('Calculation', fields)
    expect(s.map((x) => x.key)).toEqual(['calcMain', 'calcOutput', 'calcRest'])
    expect(s[0].fields.map((f) => f.name)).toEqual(['Enabled', 'Expression'])
    expect(s[2].fields.map((f) => f.name)).toEqual(['Static Value', 'All Zero Value', 'DIV0 Handling'])
  })

  it('leaves other classes in one section', () => {
    expect(formSections('Data', [field('Value')])).toEqual([{ key: '', fields: [field('Value')] }])
  })
})

describe('gap filling', () => {
  it('shows the boundary in seconds and stores ms as string', () => {
    expect(msToSecondsText('3600000', 'de')).toBe('3600')
    expect(msToSecondsText('1500', 'de')).toBe('1,5')
    expect(secondsToMs('1,5', 'de')).toBe('1500')
    expect(secondsToMs('-1', 'de')).toBeNull()
    expect(secondsToMs('x', 'en')).toBeNull()
  })

  it('keeps unknown keys and untouched values', () => {
    const raw = { name: 'Stufe 1', type: 'DEFAULT_VALUE', boundary: '3600000', defaultvalue: '5.0', custom: { a: 1 } }
    const form = gapEntryForm(raw, 'de')
    expect(form.defaultvalue).toBe('5')
    expect(gapEntryJson(form, 'de')).toEqual(raw)
    const changed = gapEntryJson({ ...form, boundary: '7200', defaultvalue: '2,5' }, 'de')
    expect(changed).toEqual({ ...raw, boundary: '7200000', defaultvalue: '2.5' })
  })

  it('writes an emptied text without its key and an invalid number as typed', () => {
    const form = gapEntryForm({ type: 'STATIC', boundary: '60000', defaultvalue: '1' }, 'de')
    expect(gapEntryJson({ ...form, defaultvalue: '' }, 'de')).toEqual({ type: 'STATIC', boundary: '60000' })
    expect(gapEntryJson({ ...form, boundary: 'abc' }, 'de').boundary).toBe('abc')
  })

  it('fills the reference fields when the type needs them', () => {
    const e = withGapType(gapEntryForm({ type: 'STATIC', boundary: '1000' }, 'de'), 'MEDIAN')
    expect([e.referenceperiod, e.referenceperiodcount, e.bindtospecific]).toEqual(['MONTH', '1', 'NONE'])
    expect(gapEntryJson(e, 'de')).toMatchObject({ type: 'MEDIAN', referenceperiod: 'MONTH', referenceperiodcount: '1', bindtospecific: 'NONE' })
  })

  it('does not offer REGRESSION', () => {
    expect(GAP_TYPES).not.toContain('REGRESSION')
    expect(configProblem('gapFilling', [{ type: 'REGRESSION', boundary: '1000' }])).toMatchObject({ problem: 'objects.clean.problem.type' })
  })

  it('reads the default when empty and refuses more than six entries', () => {
    const f = configForm('gapFilling', '', 'de', names) as GapFillingForm
    expect(f.entries.map((e) => e.type)).toEqual(['INTERPOLATION', 'AVERAGE'])
    expect(configJson(f, 'de')).toEqual([
      { name: 'Stufe 1', type: 'INTERPOLATION', boundary: '3600000' },
      { name: 'Stufe 2', type: 'AVERAGE', boundary: '2592000000', referenceperiod: 'MONTH', referenceperiodcount: '1', bindtospecific: 'WEEKDAY' },
    ])
    const seven = JSON.stringify(Array.from({ length: 7 }, () => ({ type: 'STATIC', boundary: '1' })))
    expect(configForm('gapFilling', seven, 'de', names)).toBeNull()
    expect(configProblem('gapFilling', JSON.parse(seven))).toMatchObject({ problem: 'objects.clean.problem.tooMany' })
  })

  it('checks entries as the server does', () => {
    expect(configProblem('gapFilling', [{ type: 'INTERPOLATION', boundary: '3600000' }])).toBeNull()
    expect(configProblem('gapFilling', [{ type: 'INTERPOLATION', boundary: '1.5' }])).toMatchObject({ problem: 'objects.clean.problem.boundary' })
    expect(configProblem('gapFilling', [{ type: 'DEFAULT_VALUE', boundary: '1' }])).toMatchObject({ problem: 'objects.clean.problem.defaultValue' })
    expect(configProblem('gapFilling', [{ type: 'AVERAGE', boundary: '1', referenceperiod: 'MONTH', referenceperiodcount: '7', bindtospecific: 'NONE' }])).toMatchObject({
      problem: 'objects.clean.problem.count',
    })
    expect(configProblem('gapFilling', [{ type: 'AVERAGE', boundary: '1', referenceperiod: 'NONE', referenceperiodcount: '1', bindtospecific: 'NONE' }])).toMatchObject({
      problem: 'objects.clean.problem.referencePeriod',
    })
    expect(configProblem('gapFilling', [{ type: 'AVERAGE', boundary: '1', referenceperiod: 'DAY', referenceperiodcount: '1', bindtospecific: 'HOUR' }])).toMatchObject({
      problem: 'objects.clean.problem.bind',
    })
  })

  it('names a new entry and gives it the reference defaults', () => {
    const e = newGapEntry('Stufe 3', 'de')
    expect(gapEntryJson(e, 'de')).toEqual({ name: 'Stufe 3', type: 'AVERAGE', boundary: '2592000000', referenceperiod: 'MONTH', referenceperiodcount: '1', bindtospecific: 'WEEKDAY' })
  })
})

describe('limits and delta', () => {
  it('edits min and max of both steps with the decimal comma, other keys unchanged', () => {
    const text = JSON.stringify([
      { name: 'Stufe 1', min: '0', max: '100.5', typeOfSubstituteValue: 'NONE' },
      { name: 'Stufe 2', min: '-5', max: '200', typeOfSubstituteValue: 'INTERPOLATION' },
    ])
    const f = configForm('limits', text, 'de', names) as LimitsForm
    expect(f.steps[0].max).toBe('100,5')
    const next: LimitsForm = { ...f, steps: [{ ...f.steps[0], max: '120,25' }, f.steps[1]] }
    expect(configJson(next, 'de')).toEqual([
      { name: 'Stufe 1', min: '0', max: '120.25', typeOfSubstituteValue: 'NONE' },
      { name: 'Stufe 2', min: '-5', max: '200', typeOfSubstituteValue: 'INTERPOLATION' },
    ])
  })

  it('reads a single object as step 1 and keeps its shape', () => {
    const f = configForm('limits', '{"min":"1","max":"2"}', 'en', names) as LimitsForm
    expect(f.single).toBe(true)
    expect(configJson(f, 'en')).toEqual({ min: '1', max: '2' })
    const withStep2: LimitsForm = { ...f, steps: [f.steps[0], { ...f.steps[1], max: '9' }] }
    expect(configJson(withStep2, 'en')).toEqual([{ min: '1', max: '2' }, { name: 'Stufe 2', max: '9' }])
  })

  it('checks numbers and min above max', () => {
    expect(configProblem('limits', [{ min: 'x' }])).toMatchObject({ problem: 'objects.clean.problem.number' })
    expect(configProblem('limits', [{ min: '5', max: '1' }])).toMatchObject({ problem: 'objects.clean.problem.minMax', values: { n: 1 } })
    expect(configProblem('limits', [{ min: '', max: '1' }, { min: '1', max: '2' }])).toBeNull()
  })

  it('edits delta percent and its substitute entry', () => {
    const text = JSON.stringify({ name: 'Delta Configuration', min: '0', max: '50', maxConfig: { type: 'AVERAGE', boundary: '2592000000', referenceperiod: 'MONTH', referenceperiodcount: '1', bindtospecific: 'WEEKDAY' }, extra: true })
    const f = configForm('delta', text, 'de', names) as DeltaForm
    const next: DeltaForm = { ...f, max: '75,5', maxConfig: { ...f.maxConfig, boundary: '60' } }
    expect(configJson(next, 'de')).toEqual({
      name: 'Delta Configuration',
      min: '0',
      max: '75.5',
      maxConfig: { type: 'AVERAGE', boundary: '60000', referenceperiod: 'MONTH', referenceperiodcount: '1', bindtospecific: 'WEEKDAY' },
      extra: true,
    })
    expect(configProblem('delta', { min: '0', max: 'x' })).toMatchObject({ problem: 'objects.clean.problem.number' })
  })

  it('refuses text that is not JSON or has the wrong shape', () => {
    expect(configForm('limits', '{', 'de', names)).toBeNull()
    expect(configForm('limits', '[1, 2]', 'de', names)).toBeNull()
    expect(configForm('delta', '[]', 'de', names)).toBeNull()
    expect(configForm('alarm', '{}', 'de', names)).toBeNull()
  })

  it('makes the form write check the configuration', () => {
    const f = field('Gap Filling Config', { editor: 'json', schema: 'gapFilling', value: '[]' })
    expect(draftValue(f, '[{"type":"REGRESSION","boundary":"1"}]', 'de')).toMatchObject({ problem: 'objects.clean.problem.type' })
    expect(draftValue(f, '[{"type":"STATIC","boundary":"1000"}]', 'de')).toEqual({ value: JSON.stringify([{ type: 'STATIC', boundary: '1000' }]) })
  })
})

describe('recalculation', () => {
  it('builds "from" and sums the preview', () => {
    expect(recalcFrom(true, '')).toBeNull()
    expect(recalcFrom(false, '')).toBeUndefined()
    expect(recalcFrom(false, '2026-11-01T00:00')).toMatch(/^2026-11-01T00:00:00(\.000)?[+-]\d{2}:\d{2}$/)
    const rows = [
      { id: 1, name: 'A', role: 'CLEAN', samples: 10, allowed: true },
      { id: 2, name: 'B', role: 'CALC_OUTPUT', samples: 5, allowed: false, reason: 'NO_RIGHT' },
      { id: 3, name: 'C', role: 'MATH', samples: 0, allowed: true },
    ]
    expect(recalcTotals(rows)).toEqual({ rows: 2, samples: 10, skipped: 1 })
    expect(pathText(['Musterwerk', 'Zähler'])).toBe('Musterwerk › Zähler')
    expect(shortPathText(['System', 'Organizations', 'Demo', 'Musterwerk', 'Daten', 'Strom'])).toBe('… › Demo › Musterwerk › Daten › Strom')
    expect(shortPathText(['Musterwerk', 'Daten'])).toBe('Musterwerk › Daten')
  })
})

describe('bulk requests', () => {
  const base = () => emptyBulkForm('de', ['Stufe 1', 'Stufe 2'])

  it('manual limits with numbers in the locale', () => {
    expect(bulkRequest({ ...base(), step1Min: '0', step1Max: '12,5' }, 'de')).toEqual({ action: 'limits', options: { mode: 'manual', step1Min: 0, step1Max: 12.5 } })
    expect(bulkRequest(base(), 'de')).toMatchObject({ problem: 'objects.bulk.problem.limits' })
    expect(bulkRequest({ ...base(), step2Min: '5', step2Max: '1' }, 'de')).toMatchObject({ problem: 'objects.clean.problem.minMax', values: { n: 2 } })
  })

  it('automatic limits need a range', () => {
    const f = { ...base(), choice: 'limitsAuto' as const }
    expect(bulkRequest(f, 'de')).toMatchObject({ problem: 'objects.problem.range' })
    const r = bulkRequest({ ...f, autoFrom: '2026-01-01T00:00', autoUntil: '2026-02-01T00:00', toleranceMax: '20' }, 'de')
    expect(r).toMatchObject({ action: 'limits', options: { mode: 'auto', minZero: true, toleranceMin: 0, toleranceMax: 20 } })
  })

  it('gap filling sends the entries in the stored format', () => {
    const r = bulkRequest({ ...base(), choice: 'gapFilling' }, 'de')
    expect(r).toMatchObject({ action: 'gapFilling', options: { config: [{ type: 'INTERPOLATION', boundary: '3600000' }, { type: 'AVERAGE' }] } })
    expect(bulkRequest({ ...base(), choice: 'gapFilling', gapEntries: [] }, 'de')).toMatchObject({ problem: 'objects.bulk.problem.gapFilling' })
  })

  it('multiplier needs a value and "gültig ab"', () => {
    const f = { ...base(), choice: 'multiplier' as const }
    expect(bulkRequest(f, 'de')).toMatchObject({ problem: 'objects.bulk.problem.nothing' })
    expect(bulkRequest({ ...f, multiplier: '0,001' }, 'de')).toMatchObject({ problem: 'objects.problem.validFrom' })
    expect(bulkRequest({ ...f, multiplier: '0,001', differential: 'true', validFrom: '2026-01-01T00:00' }, 'de')).toMatchObject({
      action: 'multiplier',
      options: { multiplier: 0.001, differential: true },
    })
  })

  it('unit and period; period needs "gültig ab"', () => {
    const f = { ...base(), choice: 'unitPeriod' as const }
    const unit = { label: 'kWh', formula: 'kW·h', prefix: 'NONE' }
    expect(bulkRequest({ ...f, unit }, 'de')).toEqual({ action: 'unitPeriod', options: { unit } })
    expect(bulkRequest({ ...f, period: 'pt15m' }, 'de')).toMatchObject({ problem: 'objects.problem.validFrom' })
    expect(bulkRequest({ ...f, period: 'PT15X' }, 'de')).toMatchObject({ problem: 'objects.problem.period' })
    expect(bulkRequest({ ...f, period: 'pt15m', validFrom: '2026-01-01T00:00' }, 'de')).toMatchObject({ action: 'unitPeriod', options: { period: 'PT15M' } })
  })

  it('enable with an optional class', () => {
    expect(bulkRequest({ ...base(), choice: 'enabled', enabled: false, className: ' Clean Data ' }, 'de')).toEqual({ action: 'enabled', options: { enabled: false, className: 'Clean Data' } })
  })

  it('shows before / after values briefly', () => {
    const t = (k: string) => (k === 'admin.yes' ? 'Ja' : k === 'admin.no' ? 'Nein' : k)
    expect(bulkValueText(true, 'de', t)).toBe('Ja')
    expect(bulkValueText(1.5, 'de', t)).toBe('1,5')
    expect(bulkValueText({ label: 'kWh', formula: 'kW·h', prefix: 'NONE' }, 'de', t)).toBe('kWh')
    expect(bulkValueText({ enabled: true, period: 'PT15M' }, 'de', t)).toBe('enabled: Ja, period: PT15M')
    expect(bulkValueText(null, 'de', t)).toBe('–')
  })
})
