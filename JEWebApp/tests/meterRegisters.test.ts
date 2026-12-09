/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import type { ReadingMeter, ReadingRegister, ReviewItem } from '../src/api/readings'
import type { MeterRegister, RegisterCandidate } from '../src/api/registers'
import { canRead, exchangeRow } from '../src/readings/readings'
import {
  canReadRegister,
  exchangeRegisters,
  hasRegisters,
  prefixedWarnings,
  readRegisters,
  registerEntries,
  registerKey,
  registerLabel,
  registerMeter,
  reviewName,
  reviewRegister,
  shownRegisters,
} from '../src/readings/registers'
import { exchangePrefill, reviewMeter } from '../src/readings/review'
import {
  candidateBody,
  checkExchangeRegisters,
  checkRegisterForm,
  defaultCounts,
  doubleCounted,
  exchangeLast,
  exchangeRegistersOf,
  formChanged,
  kindKey,
  preselectedCandidates,
  registerBody,
  registerForm,
  registerKind,
  registerOf,
  showRegisterSection,
} from '../src/registers/meterRegisters'

/* R05 meters with several registers: pure logic with neutral data ("Musterwerk", "Hauptzähler"). */

function reg(id: number | null, name: string, kind: string, overrides: Partial<MeterRegister> = {}): MeterRegister {
  return {
    id,
    name,
    code: null,
    kind,
    main: false,
    read: true,
    countsToConsumption: false,
    decimals: null,
    remarks: null,
    version: '2026-11-01T10:00:00.000+01:00',
    row: { id: (id ?? 0) + 100, name: 'Reihe ' + name, unit: 'kWh' },
    last: null,
    ...overrides,
  }
}

function row(id: number, canEnter = true) {
  return { id, name: 'Reihe ' + id, unit: 'kWh', counter: true, period: 'P1M', mode: 'DAY', timeZone: 'Europe/Berlin', limits: null, canEnter, decimals: 1 }
}

function readingReg(name: string, overrides: Partial<ReadingRegister> = {}): ReadingRegister {
  return {
    id: 7000,
    name,
    code: null,
    kind: 'OTHER',
    main: false,
    read: true,
    row: row(2000),
    due: 'DUE',
    suggestedTimestamp: null,
    expected: null,
    readings: [],
    problem: null,
    ...overrides,
  }
}

function readingMeter(overrides: Partial<ReadingMeter> = {}): ReadingMeter {
  return {
    id: 5101,
    name: 'Hauptzähler',
    className: 'Electricity Measurement Instrument',
    classLabel: 'Stromzähler',
    medium: 'ELECTRICITY',
    path: 'Musterwerk',
    serialNumber: null,
    meterPoint: null,
    location: null,
    canPhoto: false,
    canExchange: true,
    row: row(2001),
    due: 'DUE',
    suggestedTimestamp: null,
    expected: null,
    readings: [{ timestamp: '2026-10-01T00:00:00.000+02:00', value: 100, note: null, manual: true, photo: false }],
    problem: null,
    ...overrides,
  }
}

describe('meters page logic', () => {
  it('kinds, labels and the section', () => {
    expect(registerKind('ht')).toBe('HT')
    expect(registerKind('')).toBe('OTHER')
    expect(registerKind('PRESSURE')).toBe('OTHER')
    expect(kindKey(null)).toBe('meterRegisters.kind.OTHER')
    expect(showRegisterSection({})).toBe(false)
    expect(showRegisterSection({ canEditRegisters: true })).toBe(true)
    expect(showRegisterSection({ meterRegisters: [reg(1, 'HT', 'HT')] })).toBe(true)
  })

  it('default of "counts to consumption" as the server', () => {
    expect(defaultCounts('HT', [])).toBe(true)
    expect(defaultCounts('NT', [])).toBe(true)
    expect(defaultCounts('ENERGY', [])).toBe(true)
    expect(defaultCounts('TOTAL', [])).toBe(true)
    expect(defaultCounts('TOTAL', [{ kind: 'NT' }])).toBe(false)
    expect(defaultCounts('VOLUME', [])).toBe(true)
    expect(defaultCounts('VOLUME', [{ kind: 'ENERGY' }])).toBe(false)
    expect(defaultCounts('FLOW', [])).toBe(false)
    expect(defaultCounts('OTHER', [])).toBe(false)
  })

  it('the double-counting hint', () => {
    const ht = reg(1, 'HT', 'HT', { countsToConsumption: true })
    const total = reg(2, 'Gesamt', 'TOTAL', { countsToConsumption: true })
    expect(doubleCounted([ht, total])).toEqual(['Gesamt'])
    expect(doubleCounted([ht, { ...total, countsToConsumption: false }])).toEqual([])
    expect(doubleCounted([{ ...ht, countsToConsumption: false }, total])).toEqual([])
    expect(doubleCounted([ht, { ...total, duplicate: true }])).toEqual([])
  })

  it('form values, checks and the request body', () => {
    const r = reg(7002, 'NT', 'NT', { code: '1-0:1.8.2', decimals: 2, remarks: 'Wärmepumpe', countsToConsumption: true })
    const form = registerForm(r)
    expect(form).toEqual({ name: 'NT', code: '1-0:1.8.2', kind: 'NT', row: { id: 7102, name: 'Reihe NT', unit: 'kWh' }, countsToConsumption: true, decimals: '2', remarks: 'Wärmepumpe' })
    expect(formChanged(form, { ...form, name: ' NT ' })).toBe(false)
    expect(formChanged(form, { ...form, row: null })).toBe(true)
    expect(registerForm(null, [reg(1, 'HT', 'HT')]).countsToConsumption).toBe(false)

    expect(checkRegisterForm({ ...form, name: ' ' }, 'de').name?.key).toBe('registerEdit.problem.nameRequired')
    expect(checkRegisterForm({ ...form, name: 'x'.repeat(129) }, 'de').name?.key).toBe('registerEdit.problem.nameLength')
    expect(checkRegisterForm({ ...form, decimals: '11' }, 'de').decimals?.key).toBe('meterRegisters.problem.decimals')
    expect(checkRegisterForm({ ...form, decimals: '1,5' }, 'de').decimals).toBeDefined()
    expect(checkRegisterForm(form, 'de')).toEqual({})

    expect(registerBody({ ...form, code: ' ', decimals: '', remarks: '' }, 'de')).toEqual({
      name: 'NT',
      code: null,
      kind: 'NT',
      rowId: 7102,
      countsToConsumption: true,
      decimals: null,
      remarks: null,
    })
    expect(registerBody(form, 'de', null).version).toBe('none')
    expect(registerBody(form, 'de', 'V1').version).toBe('V1')
    expect(registerBody(form, 'de')).not.toHaveProperty('version')
    expect(registerOf(r, 7002)).toBe(r)
    expect(registerOf(r, 1)).toBeNull()
    expect(registerOf(null, 7002)).toBeNull()
  })

  it('candidates: DEVICE preselected, SOURCE not', () => {
    const c = (id: number, match: string, overrides: Partial<RegisterCandidate> = {}): RegisterCandidate => ({
      channel: { id, name: 'Kanal ' + id, className: 'MSCONS Data Point' },
      row: { id: id + 1000, name: 'Strom ' + id, unit: 'kWh' },
      code: '1-1:1.8.2',
      kind: 'NT',
      name: 'NT',
      countsToConsumption: true,
      match,
      main: false,
      ...overrides,
    })
    expect([...preselectedCandidates([c(1, 'DEVICE'), c(2, 'SOURCE')])]).toEqual(['1:1001'])
    expect(candidateBody(c(1, 'DEVICE'))).toEqual({ name: 'NT', code: '1-1:1.8.2', kind: 'NT', rowId: 1001, countsToConsumption: true, decimals: null, remarks: null })
    expect(candidateBody(c(3, 'SOURCE', { name: '', code: null, kind: 'X' }))).toMatchObject({ name: 'Strom 3', code: null, kind: 'OTHER' })
  })

  it('exchange registers: the main one left out, every reading required', () => {
    const list = [
      { row: 9101, name: 'HT', unit: 'kWh', last: 10 },
      { row: 9102, name: 'NT', unit: 'kWh', last: { value: 20, timestamp: null } },
      { row: 9103, name: 'Haupt', unit: 'kWh', main: true },
    ]
    const regs = exchangeRegistersOf({ exchangeRegisters: list, target: { id: 9101, attribute: 'Value', name: null, readable: true } })
    expect(regs.map((r) => r.row)).toEqual([9102])
    expect(exchangeLast(list[0])).toBe(10)
    expect(exchangeLast(list[1])).toBe(20)
    expect(exchangeLast(list[2])).toBeNull()

    const check = checkExchangeRegisters(list.slice(0, 2), { 9101: { oldReading: '1,5', newReading: '0' }, 9102: { oldReading: '', newReading: '-1' } }, 'de')
    expect(check.values).toBeNull()
    expect(check.problems[9102]).toEqual({ oldReading: { key: 'registerEdit.exchange.problem.reading' }, newReading: { key: 'registerEdit.exchange.problem.reading' } })
    expect(check.problems[9101]).toBeUndefined()
    const ok = checkExchangeRegisters(list.slice(0, 1), { 9101: { oldReading: '1,5', newReading: '0' } }, 'de')
    expect(ok.values).toEqual([{ row: 9101, oldReading: 1.5, newReading: 0 }])
  })
})

describe('reading page logic', () => {
  const main = readingReg('HT', { id: 7001, main: true, kind: 'HT', code: '1-0:1.8.1', row: row(2001) })
  const nt = readingReg('NT', { id: 7002, kind: 'NT', code: '1-0:1.8.2', row: row(2002), readings: [{ timestamp: '2026-10-01T00:00:00.000+02:00', value: 50, note: null, manual: true, photo: false }] })
  const flow = readingReg('Vorlauf', { id: 7003, kind: 'TEMPERATURE', read: false, due: 'NONE', row: row(2003) })
  const meter = readingMeter({ registers: [main, nt, flow] })

  it('splits read and shown registers; meters without registers stay as before', () => {
    expect(hasRegisters(readingMeter())).toBe(false)
    expect(hasRegisters(meter)).toBe(true)
    expect(readRegisters(meter).map((r) => r.name)).toEqual(['HT', 'NT'])
    expect(shownRegisters(meter).map((r) => r.name)).toEqual(['Vorlauf'])
    expect(registerLabel(nt)).toBe('NT (1-0:1.8.2)')
    expect(registerLabel(flow)).toBe('Vorlauf')
    expect(registerKey(nt, 1)).toBe('r2002')
    expect(registerKey({ ...nt, row: null }, 1)).toBe('i1')
  })

  it('a register can be read when its row is manual and writable', () => {
    expect(canReadRegister(nt)).toBe(true)
    expect(canReadRegister(flow)).toBe(false)
    expect(canReadRegister({ ...nt, problem: 'AUTOMATIC' })).toBe(false)
    expect(canReadRegister({ ...nt, row: row(2002, false) })).toBe(false)
    /* the meter can be read if any register can, even with an unusable main row */
    expect(canRead(meter)).toBe(true)
    expect(canRead(readingMeter({ row: null, problem: 'NO_TARGET', registers: [main, nt] }))).toBe(true)
    expect(canRead(readingMeter({ registers: [{ ...main, problem: 'AUTOMATIC' }, flow] }))).toBe(false)
  })

  it('register as a meter for formatting and estimates', () => {
    const m = registerMeter(meter, nt)
    expect(m.row?.id).toBe(2002)
    expect(m.readings[0].value).toBe(50)
    expect(m.registers).toBeUndefined()
    expect(m.name).toBe('Hauptzähler')
  })

  it('filled inputs, invalid numbers and prefixed warnings', () => {
    const regs = readRegisters(meter)
    expect(registerEntries(regs, {}).empty).toBe(true)
    const r = registerEntries(regs, { r2001: '1.234,5', r2002: 'abc' })
    expect(r.entries.map((e) => [e.key, e.value])).toEqual([['r2001', 1234.5]])
    expect(r.problems).toEqual(['r2002'])
    expect(r.empty).toBe(false)
    expect(registerEntries([{ ...nt, problem: 'AUTOMATIC' }], { r2002: '5' }).empty).toBe(true)
    expect(prefixedWarnings([{ register: nt, warnings: ['Wert zu hoch.'] }])).toEqual(['NT: Wert zu hoch.'])
  })

  it('exchange from the reading page carries the other read registers', () => {
    expect(exchangeRegisters(meter)).toEqual([{ row: 2002, name: 'NT', code: '1-0:1.8.2', unit: 'kWh', last: { value: 50, timestamp: '2026-10-01T00:00:00.000+02:00' } }])
    expect(exchangeRow(meter).exchangeRegisters).toHaveLength(1)
    expect(exchangeRow(readingMeter())).not.toHaveProperty('exchangeRegisters')
  })

  it('review items of a register', () => {
    const item = {
      meterId: 5101,
      meterName: 'Hauptzähler',
      site: null,
      row: { id: 2002, name: 'Reihe NT', unit: 'kWh', counter: true, canEnter: true, canDelete: true, canNote: true },
      timestamp: '2026-11-01T00:00:00.000+01:00',
      value: 40,
      note: null,
      manual: true,
      previous: null,
      expected: null,
      issues: ['COUNTER_DECREASE'],
      canExchange: true,
      register: { id: 7002, name: 'NT', code: '1-0:1.8.2', kind: 'NT' },
    } satisfies ReviewItem
    expect(reviewName(item)).toBe('Hauptzähler · NT')
    expect(reviewName({ ...item, register: null })).toBe('Hauptzähler')
    expect(reviewRegister(item, meter)?.name).toBe('NT')
    expect(reviewMeter(item, [meter]).row?.id).toBe(2002)
    expect(reviewMeter({ ...item, register: undefined, row: { ...item.row, id: 2001 } }, [meter]).row?.id).toBe(2001)
    /* not in the reading list: built from the item */
    expect(reviewMeter(item, []).row?.id).toBe(2002)
    const prefill = exchangePrefill(item, 'de')
    expect(prefill.newReading).toBe('')
    expect(prefill.registers).toEqual({ 2002: { newReading: '40' } })
    expect(exchangePrefill({ ...item, register: undefined }, 'de').newReading).toBe('40')
  })
})
