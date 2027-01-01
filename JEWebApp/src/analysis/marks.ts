/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { RowStats, Sample, ValueMark } from '../api/analysis'
import { formatNumber } from './format'
import { labelledMarkText } from '../merges/merges'

/*
 * R12: marks of estimated values (docs/WEB-API.md "R12 marks of estimated values"). The server reads the note tokens
 * and sends `{est, kinds, text}`; the app only shows them and never parses notes itself.
 */

/** A valid mark object (the 4th element of a sample tuple or the `mark` field), else null. */
export function asMark(value: unknown): ValueMark | null {
  if (!value || typeof value !== 'object') return null
  const m = value as Partial<ValueMark>
  if (typeof m.est !== 'number' || !Number.isFinite(m.est) || typeof m.text !== 'string') return null
  const mark: ValueMark = { est: Math.min(1, Math.max(0, m.est)), kinds: Array.isArray(m.kinds) ? m.kinds : [], text: m.text }
  const sources = Array.isArray(m.sources)
    ? m.sources.filter((s) => s && typeof s.key === 'string' && typeof s.share === 'number' && Number.isFinite(s.share))
    : []
  if (sources.length) mark.sources = sources
  return mark
}

/**
 * R07: samples of a merged series' row with readable source names in the mark texts ("Quelle: Leittechnik 72 %"
 * instead of the keys); unchanged without labels or without source marks.
 */
export function withSourceLabels(samples: Sample[], labels: Readonly<Record<string, string>> | null | undefined): Sample[] {
  if (!labels || !Object.keys(labels).length) return samples
  return samples.map((s): Sample => {
    const mark = asMark(s[3])
    if (!mark?.sources?.length) return s
    return [s[0], s[1], s[2], { ...mark, text: labelledMarkText(mark.text, mark.sources, labels) }]
  })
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

/**
 * The estimated share comes only from values distributed from meter readings (kind split, maybe with a meter exchange);
 * no value was filled or replaced (as `ValueMarks.isDistributedOnly` on the server).
 */
export function isDistributedOnly(mark: ValueMark): boolean {
  return mark.kinds.includes('split') && mark.kinds.every((k) => k === 'split' || k === 'exchange')
}

/**
 * Short tag text: "verteilt 38 %" for values only distributed from meter readings, "geschätzt 38 %" when values were
 * filled or replaced, or "markiert" for marks without an estimated share (value changed by hand).
 */
export function markTag(mark: ValueMark, locale: string, t: Translate): string {
  if (!isEstimated(mark)) return t('marks.marked')
  const percent = sharePercent(mark.est, locale)
  return isDistributedOnly(mark) ? t('marks.distributed', { percent }) : t('marks.estimated', { percent })
}

/** "davon nicht gemessen 23 %" (distributed and filled values) of a row's statistics; null when nothing is estimated. */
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

/*
 * The marks are shown only where they are switched on: analysis rows with "showEstimated", dashboard Value and Table
 * widgets with "showEstimated" (both off by default). The value history views always show them.
 */

/**
 * Samples without marks (showEstimated off): the 4th element is dropped, and so is the note of a marked value (its
 * raw note tokens are no text for people; the value then looks like any other). Unmarked samples stay as they are.
 */
export function withoutMarks(samples: Sample[]): Sample[] {
  if (!samples.some((s) => s[3] != null)) return samples
  return samples.map((s): Sample => (s[3] != null ? [s[0], s[1], null] : s))
}

/** Row statistics without the estimated share ("davon geschätzt x %"), for rows with showEstimated off. */
export function statsWithoutMarks(stats: RowStats | null): RowStats | null {
  if (!stats || stats.est == null) return stats
  const copy = { ...stats }
  delete copy.est
  return copy
}

/** The samples and statistics of a row as shown: unchanged with marks switched on, else without marks. */
export function shownMarks(show: boolean | null | undefined, samples: Sample[], stats: RowStats | null): { samples: Sample[]; stats: RowStats | null } {
  return show === true ? { samples, stats } : { samples: withoutMarks(samples), stats: statsWithoutMarks(stats) }
}

/** The mark of a single value (dashboard widgets) when the widget shows marks, else null. */
export function shownMark(show: boolean | null | undefined, mark: ValueMark | null): ValueMark | null {
  return show === true ? mark : null
}
