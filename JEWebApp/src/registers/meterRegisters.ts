/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { parseUserNumber } from '../edit/edit'
import type { MeterRegisterKind } from '../api/readings'
import type { ExchangeRegister, MeterRegister, MeterRegisterBody, RegisterCandidate, RegisterRow } from '../api/registers'
import type { RegisterProblem } from './edit'

/*
 * Registers of a meter (R05, docs/METER-REGISTERS.md) on the meters page: the kinds and their labels, the default of
 * "Counts to Consumption" (as MeterRegisters.defaultCounts of the server), the register form (values, checks, request
 * body), the double-counting hint, the candidate preselection and the register inputs of the meter exchange.
 */

/** The kinds in the order of the server. */
export const REGISTER_KINDS: readonly MeterRegisterKind[] = ['TOTAL', 'HT', 'NT', 'ENERGY', 'VOLUME', 'REACTIVE', 'FLOW', 'TEMPERATURE', 'OTHER']

/** Max. length of a register name (server: ≤ 128). */
export const REGISTER_NAME_MAX = 128
/** Max. decimals (server: 0–10). */
export const REGISTER_DECIMALS_MAX = 10

/** A kind as delivered, empty or unknown = OTHER. */
export function registerKind(kind: string | null | undefined): MeterRegisterKind {
  const k = (kind ?? '').trim().toUpperCase()
  return (REGISTER_KINDS as readonly string[]).includes(k) ? (k as MeterRegisterKind) : 'OTHER'
}

/** Translation key of a kind's label. */
export const kindKey = (kind: string | null | undefined) => 'meterRegisters.kind.' + registerKind(kind)

/** The registers of a meter row ([] without). */
export function registersOf(row: Pick<RegisterRow, 'meterRegisters'> | null | undefined): MeterRegister[] {
  return Array.isArray(row?.meterRegisters) ? row.meterRegisters : []
}

/** The register section is shown when the meter has registers or the user may add some. */
export function showRegisterSection(row: Pick<RegisterRow, 'meterRegisters' | 'canEditRegisters'>): boolean {
  return registersOf(row).length > 0 || row.canEditRegisters === true
}

/**
 * Default of "Counts to Consumption" for a new register of `kind` (MeterRegisters.defaultCounts): HT, NT, ENERGY yes;
 * TOTAL only without HT / NT on the meter; VOLUME only without an ENERGY register; others no.
 */
export function defaultCounts(kind: string | null | undefined, others: readonly { kind: string | null | undefined }[]): boolean {
  const kinds = new Set(others.map((o) => registerKind(o.kind)))
  switch (registerKind(kind)) {
    case 'HT':
    case 'NT':
    case 'ENERGY':
      return true
    case 'TOTAL':
      return !kinds.has('HT') && !kinds.has('NT')
    case 'VOLUME':
      return !kinds.has('ENERGY')
    default:
      return false
  }
}

/**
 * The registers counted twice: TOTAL registers that count to the consumption while HT / NT registers count too
 * ("wird doppelt gezählt"); [] if none.
 */
export function doubleCounted(registers: readonly Pick<MeterRegister, 'name' | 'kind' | 'countsToConsumption' | 'duplicate'>[]): string[] {
  const counted = registers.filter((r) => r.countsToConsumption && !r.duplicate)
  const tariff = counted.some((r) => registerKind(r.kind) === 'HT' || registerKind(r.kind) === 'NT')
  if (!tariff) return []
  return counted.filter((r) => registerKind(r.kind) === 'TOTAL').map((r) => r.name)
}

/* ------------------------------------------------------------------ form */

export interface RegisterRowRef {
  id: number
  name: string
  unit?: string | null
}

export interface MeterRegisterForm {
  name: string
  code: string
  kind: MeterRegisterKind
  row: RegisterRowRef | null
  countsToConsumption: boolean
  /** '' = the meter's decimals */
  decimals: string
  remarks: string
}

export type MeterRegisterField = 'name' | 'code' | 'decimals' | 'remarks'

/** Form values of a register, or of a new one (counts default by kind over the meter's other registers). */
export function registerForm(register: MeterRegister | null, others: readonly MeterRegister[] = []): MeterRegisterForm {
  if (!register) return { name: '', code: '', kind: 'OTHER', row: null, countsToConsumption: defaultCounts('OTHER', others), decimals: '', remarks: '' }
  return {
    name: register.name ?? '',
    code: register.code ?? '',
    kind: registerKind(register.kind),
    row: register.row ? { id: register.row.id, name: register.row.name, unit: register.row.unit } : null,
    countsToConsumption: register.countsToConsumption === true,
    decimals: typeof register.decimals === 'number' ? String(register.decimals) : '',
    remarks: register.remarks ?? '',
  }
}

/** True if two forms differ (texts ignoring outer spaces). */
export function formChanged(a: MeterRegisterForm, b: MeterRegisterForm): boolean {
  return (
    a.name.trim() !== b.name.trim() ||
    a.code.trim() !== b.code.trim() ||
    a.kind !== b.kind ||
    (a.row?.id ?? null) !== (b.row?.id ?? null) ||
    a.countsToConsumption !== b.countsToConsumption ||
    a.decimals.trim() !== b.decimals.trim() ||
    a.remarks.trim() !== b.remarks.trim()
  )
}

const CONTROL = /[\u0000-\u001f\u007f]/

/** Checks before sending: name 1–128 characters, decimals a whole number 0–10 or empty. */
export function checkRegisterForm(form: MeterRegisterForm, locale: string): Partial<Record<MeterRegisterField, RegisterProblem>> {
  const problems: Partial<Record<MeterRegisterField, RegisterProblem>> = {}
  const name = form.name.trim()
  if (!name) problems.name = { key: 'registerEdit.problem.nameRequired' }
  else if (name.length > REGISTER_NAME_MAX) problems.name = { key: 'registerEdit.problem.nameLength', params: { max: REGISTER_NAME_MAX } }
  else if (CONTROL.test(name)) problems.name = { key: 'registerEdit.problem.nameChars' }
  const decimals = form.decimals.trim()
  if (decimals) {
    const n = parseUserNumber(decimals, locale)
    if (n == null || !Number.isInteger(n) || n < 0 || n > REGISTER_DECIMALS_MAX) problems.decimals = { key: 'meterRegisters.problem.decimals', params: { max: REGISTER_DECIMALS_MAX } }
  }
  return problems
}

/** Request body of a form (create; PUT adds the version). */
export function registerBody(form: MeterRegisterForm, locale: string, version?: string | null): MeterRegisterBody {
  const decimals = form.decimals.trim() ? parseUserNumber(form.decimals.trim(), locale) : null
  const body: MeterRegisterBody = {
    name: form.name.trim(),
    code: form.code.trim() || null,
    kind: form.kind,
    rowId: form.row?.id ?? null,
    countsToConsumption: form.countsToConsumption,
    decimals: decimals != null && Number.isInteger(decimals) ? decimals : null,
    remarks: form.remarks.trim() || null,
  }
  if (version !== undefined) body.version = version || 'none'
  return body
}

/** The current register of a 409 answer if it is the expected one, else null. */
export function registerOf(body: unknown, id: number): MeterRegister | null {
  return body && typeof body === 'object' && (body as MeterRegister).id === id && typeof (body as MeterRegister).name === 'string' ? (body as MeterRegister) : null
}

/* ------------------------------------------------------------------ candidates */

/** Key of a candidate (channel and row). */
export const candidateKey = (c: Pick<RegisterCandidate, 'channel' | 'row'>) => `${c.channel?.id ?? 0}:${c.row?.id ?? 0}`

/** The preselected candidates: those of the same device (`DEVICE`), not those of the data source only. */
export function preselectedCandidates(list: readonly RegisterCandidate[]): Set<string> {
  return new Set(list.filter((c) => c.match === 'DEVICE').map(candidateKey))
}

/** The register to create from a candidate. */
export function candidateBody(c: RegisterCandidate): MeterRegisterBody {
  return {
    name: (c.name || c.row?.name || '').trim().slice(0, REGISTER_NAME_MAX),
    code: c.code?.trim() || null,
    kind: registerKind(c.kind),
    rowId: c.row?.id ?? null,
    countsToConsumption: c.countsToConsumption === true,
    decimals: null,
    remarks: null,
  }
}

/* ------------------------------------------------------------------ meter exchange */

/** The registers of the exchange dialog: read registers other than the main one (whose row is the meter's target). */
export function exchangeRegistersOf(row: Pick<RegisterRow, 'exchangeRegisters' | 'target'>): ExchangeRegister[] {
  const list = Array.isArray(row.exchangeRegisters) ? row.exchangeRegisters : []
  const main = row.target?.id
  return list.filter((r) => typeof r?.row === 'number' && !r.main && r.row !== main)
}

/** The last value of an exchange register (number or { value }), null if none. */
export function exchangeLast(r: ExchangeRegister): number | null {
  const last = r.last
  if (typeof last === 'number') return last
  if (last && typeof last === 'object' && typeof last.value === 'number') return last.value
  return null
}

export interface ExchangeRegisterInput {
  oldReading: string
  newReading: string
}

export type ExchangeRegisterProblems = Record<number, Partial<Record<keyof ExchangeRegisterInput, RegisterProblem>>>

/** Checks of the register readings (each a number ≥ 0); the values to send without problems. */
export function checkExchangeRegisters(
  registers: readonly ExchangeRegister[],
  inputs: Readonly<Record<number, ExchangeRegisterInput>>,
  locale: string,
): { problems: ExchangeRegisterProblems; values: { row: number; oldReading: number; newReading: number }[] | null } {
  const problems: ExchangeRegisterProblems = {}
  const values: { row: number; oldReading: number; newReading: number }[] = []
  const reading = (text: string | undefined): number | null => {
    const n = parseUserNumber(text ?? '', locale)
    return n == null || n < 0 ? null : n
  }
  for (const r of registers) {
    const input = inputs[r.row]
    const oldReading = reading(input?.oldReading)
    const newReading = reading(input?.newReading)
    const p: Partial<Record<keyof ExchangeRegisterInput, RegisterProblem>> = {}
    if (oldReading == null) p.oldReading = { key: 'registerEdit.exchange.problem.reading' }
    if (newReading == null) p.newReading = { key: 'registerEdit.exchange.problem.reading' }
    if (p.oldReading || p.newReading) problems[r.row] = p
    else values.push({ row: r.row, oldReading: oldReading!, newReading: newReading! })
  }
  return { problems, values: Object.keys(problems).length ? null : values }
}
