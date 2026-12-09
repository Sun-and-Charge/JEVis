/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ReadingMeter, ReadingRegister, ReviewItem } from '../api/readings'
import type { ExchangeRegister } from '../api/registers'
import { parseNumber } from './expected'

/*
 * Meters with several registers on the reading page (R05, docs/METER-REGISTERS.md): the read registers get one input
 * each in the entry panel, the others (flow, temperature) are listed with their last value. A register is shown and
 * formatted like a meter (its own row, readings, expected value), so the helpers of readings.ts work on it.
 * Meters without `registers` keep the single input of E8.1.
 */

/** The registers of a meter ([] for a meter without). */
export function registersOf(meter: Pick<ReadingMeter, 'registers'>): ReadingRegister[] {
  return Array.isArray(meter.registers) ? meter.registers : []
}

/** True if the meter has registers (more than the plain "Online ID" row). */
export function hasRegisters(meter: Pick<ReadingMeter, 'registers'>): boolean {
  return registersOf(meter).length > 0
}

/** The registers read by hand (one input each), main register first as delivered. */
export function readRegisters(meter: Pick<ReadingMeter, 'registers'>): ReadingRegister[] {
  return registersOf(meter).filter((r) => r.read)
}

/** The registers shown with their last value only (flow, temperature, …). */
export function shownRegisters(meter: Pick<ReadingMeter, 'registers'>): ReadingRegister[] {
  return registersOf(meter).filter((r) => !r.read)
}

/** A value can be entered for the register (manual row, write right, not recorded automatically). */
export function canReadRegister(register: Pick<ReadingRegister, 'row' | 'problem' | 'read'>): boolean {
  return register.read && !!register.row && register.row.canEnter && register.problem !== 'AUTOMATIC'
}

/** "HT (1-0:1.8.1)" */
export function registerLabel(register: Pick<ReadingRegister, 'name' | 'code'>): string {
  const code = (register.code ?? '').trim()
  return code ? `${register.name} (${code})` : register.name
}

/** The register as a meter (its row, readings, expected value, due state), for the formatting and estimate helpers. */
export function registerMeter(meter: ReadingMeter, register: ReadingRegister): ReadingMeter {
  return {
    ...meter,
    row: register.row,
    due: register.due,
    suggestedTimestamp: register.suggestedTimestamp,
    expected: register.expected,
    readings: Array.isArray(register.readings) ? register.readings : [],
    problem: register.problem,
    registers: undefined,
  }
}

/** Key of a register input: its row id (every register has its own row), else its position. */
export const registerKey = (register: ReadingRegister, index: number): string => (register.row ? 'r' + register.row.id : 'i' + index)

export interface RegisterEntry {
  register: ReadingRegister
  key: string
  value: number
}

/**
 * The filled inputs of the readable registers. `problems` has the key of each input that is no number; `empty` is
 * true when no input is filled at all.
 */
export function registerEntries(
  registers: readonly ReadingRegister[],
  inputs: Readonly<Record<string, string>>,
): { entries: RegisterEntry[]; problems: string[]; empty: boolean } {
  const entries: RegisterEntry[] = []
  const problems: string[] = []
  let filled = 0
  registers.forEach((register, i) => {
    if (!canReadRegister(register)) return
    const key = registerKey(register, i)
    const text = (inputs[key] ?? '').trim()
    if (!text) return
    filled++
    const value = parseNumber(text)
    if (value == null) problems.push(key)
    else entries.push({ register, key, value })
  })
  return { entries, problems, empty: filled === 0 }
}

/** Warnings of several registers in one list, each prefixed with the register's name ("NT: …"). */
export function prefixedWarnings(list: readonly { register: Pick<ReadingRegister, 'name'>; warnings: readonly string[] }[]): string[] {
  return list.flatMap((w) => w.warnings.map((text) => `${w.register.name}: ${text}`))
}

/** The read registers other than the main one, for the exchange dialog (E5) opened from the reading page. */
export function exchangeRegisters(meter: Pick<ReadingMeter, 'registers'>): ExchangeRegister[] {
  return readRegisters(meter)
    .filter((r) => !r.main && !!r.row && r.problem !== 'AUTOMATIC')
    .map((r) => ({
      row: r.row!.id,
      name: r.name,
      code: r.code,
      unit: r.row!.unit,
      last: r.readings?.[0] ? { value: r.readings[0].value, timestamp: r.readings[0].timestamp } : null,
    }))
}

/** The register of a review item in the reading list's meter, null for the main register or a meter without. */
export function reviewRegister(item: Pick<ReviewItem, 'register' | 'row'>, meter: Pick<ReadingMeter, 'registers'> | null | undefined): ReadingRegister | null {
  if (!item.register || !meter) return null
  return registersOf(meter).find((r) => r.row?.id === item.row.id) ?? null
}

/** "Hauptzähler · NT" */
export function reviewName(item: Pick<ReviewItem, 'meterName' | 'register'>): string {
  return item.register?.name ? `${item.meterName} · ${item.register.name}` : item.meterName
}
