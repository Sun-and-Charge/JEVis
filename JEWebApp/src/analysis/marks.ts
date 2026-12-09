/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ValueMark } from '../api/analysis'
import { formatNumber } from './format'

/*
 * R12: marks of estimated values (docs/WEB-API.md "R12 marks of estimated values"). The server reads the note tokens
 * and sends `{est, kinds, text}`; the app only shows them and never parses notes itself.
 */

/** A valid mark object (the 4th element of a sample tuple or the `mark` field), else null. */
export function asMark(value: unknown): ValueMark | null {
  if (!value || typeof value !== 'object') return null
  const m = value as Partial<ValueMark>
  if (typeof m.est !== 'number' || !Number.isFinite(m.est) || typeof m.text !== 'string') return null
  return { est: Math.min(1, Math.max(0, m.est)), kinds: Array.isArray(m.kinds) ? m.kinds : [], text: m.text }
}

/** The mark of a sample tuple `[ms, value, note, mark?]`. */
export function markOf(sample: readonly unknown[] | null | undefined): ValueMark | null {
  return sample ? asMark(sample[3]) : null
}

/** The value is (partly) estimated: drawn lighter, tagged "geschätzt". */
export function isEstimated(mark: ValueMark | null | undefined): mark is ValueMark {
  return !!mark && mark.est > 0
}

/** Share as percent text: "38 %"; a tiny share still shows as "1 %" (as the server's est token). */
export function sharePercent(est: number, locale: string): string {
  let percent = Math.round(Math.min(1, Math.max(0, est)) * 100)
  if (percent === 0 && est > 0) percent = 1
  return `${formatNumber(percent, locale, { min: 0, max: 0 })} %`
}

type Translate = (key: string, values?: Record<string, unknown>) => string

/** Short tag text: "geschätzt 38 %", or "markiert" for marks without an estimated share (value changed by hand). */
export function markTag(mark: ValueMark, locale: string, t: Translate): string {
  return isEstimated(mark) ? t('marks.estimated', { percent: sharePercent(mark.est, locale) }) : t('marks.marked')
}

/** "davon geschätzt 23 %" of a row's statistics; null when nothing is estimated. */
export function estimatedShareText(est: number | null | undefined, locale: string, t: Translate): string | null {
  return typeof est === 'number' && est > 0 ? t('marks.share', { percent: sharePercent(est, locale) }) : null
}

/** Marks of a row by time stamp (only marked samples). */
export function marksByTime(samples: readonly (readonly unknown[])[]): Map<number, ValueMark> {
  const map = new Map<number, ValueMark>()
  for (const s of samples) {
    const mark = markOf(s)
    if (mark && typeof s[0] === 'number') map.set(s[0], mark)
  }
  return map
}

/** Title of a value: the mark text instead of the raw note tokens when marked, else the note. */
export function valueTitle(note: string | null | undefined, mark: ValueMark | null | undefined): string | undefined {
  if (mark) return mark.text
  return note || undefined
}
