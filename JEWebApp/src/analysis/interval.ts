/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

/**
 * Free aggregation interval (item 04 B): stored and sent as an ISO 8601 duration with exactly one unit, e.g. PT17M,
 * PT3H, P10D, P2W, P2M, in the same places as the fixed steps (analysis `aggregation`, dashboard row
 * `aggregationPeriod`). The server (JECommons AggregationInterval) uses a fixed grid: minutes and hours from 0:00,
 * days from the 1st of the month, weeks from Monday, months from January.
 */

export const FREE_UNITS = ['MINUTES', 'HOURS', 'DAYS', 'WEEKS', 'MONTHS'] as const
export type FreeUnit = (typeof FREE_UNITS)[number]

export interface FreeInterval {
  amount: number
  unit: FreeUnit
}

/** the highest amount the input accepts (the server limits the number of buckets per request) */
export const MAX_AMOUNT = 999

const PATTERNS: [RegExp, FreeUnit][] = [
  [/^PT(\d+)M$/i, 'MINUTES'],
  [/^PT(\d+)H$/i, 'HOURS'],
  [/^P(\d+)D$/i, 'DAYS'],
  [/^P(\d+)W$/i, 'WEEKS'],
  [/^P(\d+)M$/i, 'MONTHS'],
]

/** the free interval of an ISO text, `null` for a fixed step or an invalid text */
export function parseFreeInterval(text: string | null | undefined): FreeInterval | null {
  if (!text) return null
  const t = text.trim()
  for (const [re, unit] of PATTERNS) {
    const m = re.exec(t)
    if (m) {
      const amount = Number(m[1])
      return amount >= 1 ? { amount, unit } : null
    }
  }
  return null
}

export function isFreeInterval(text: string | null | undefined): boolean {
  return parseFreeInterval(text) !== null
}

/** the ISO text of a free interval (the amount is rounded and kept between 1 and {@link MAX_AMOUNT}) */
export function freeIntervalText(interval: FreeInterval): string {
  const amount = Math.min(MAX_AMOUNT, Math.max(1, Math.round(interval.amount || 1)))
  switch (interval.unit) {
    case 'MINUTES':
      return `PT${amount}M`
    case 'HOURS':
      return `PT${amount}H`
    case 'DAYS':
      return `P${amount}D`
    case 'WEEKS':
      return `P${amount}W`
    default:
      return `P${amount}M`
  }
}

/** a sensible first value when "Eigenes Intervall" is picked: the current fixed step as a free interval */
export function freeIntervalFrom(step: string | null | undefined): FreeInterval {
  const free = parseFreeInterval(step)
  if (free) return free
  switch (step) {
    case 'MINUTELY':
      return { amount: 1, unit: 'MINUTES' }
    case 'QUARTER_HOURLY':
      return { amount: 15, unit: 'MINUTES' }
    case 'HOURLY':
      return { amount: 1, unit: 'HOURS' }
    case 'DAILY':
      return { amount: 1, unit: 'DAYS' }
    case 'WEEKLY':
      return { amount: 1, unit: 'WEEKS' }
    case 'MONTHLY':
      return { amount: 1, unit: 'MONTHS' }
    case 'QUARTERLY':
      return { amount: 3, unit: 'MONTHS' }
    default:
      return { amount: 30, unit: 'MINUTES' }
  }
}
