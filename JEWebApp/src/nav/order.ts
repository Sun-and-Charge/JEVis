/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

/*
 * The order of object lists, the same rule as JECommons NaturalOrder: names with numbers by their value ("Halle 2"
 * before "Halle 10"), upper/lower case ignored, umlauts next to their base letter; lists from several places by their
 * path from the organisation down (level by level), then by name. Empty names come last.
 */

const collators = new Map<string, Intl.Collator>()

function collator(locale: string): Intl.Collator {
  let c = collators.get(locale)
  if (!c) {
    c = new Intl.Collator(locale || 'de', { numeric: true, sensitivity: 'accent' })
    collators.set(locale, c)
  }
  return c
}

/** Compares two names; empty names come last; names equal for the user keep a stable order. */
export function compareNames(a: string | null | undefined, b: string | null | undefined, locale = 'de'): number {
  const noA = a == null || a === ''
  const noB = b == null || b === ''
  if (noA || noB) return noA === noB ? 0 : noA ? 1 : -1
  const r = collator(locale).compare(a, b)
  if (r !== 0) return r
  return a < b ? -1 : a > b ? 1 : 0
}

/** A path as levels: arrays stay, strings are split at " / ", " › " or " \ ". */
export function pathLevels(path: readonly string[] | string | null | undefined): string[] {
  if (path == null) return []
  if (Array.isArray(path)) return path as string[]
  return String(path)
    .split(/\s+[/›\\]\s+/)
    .map((s) => s.trim())
    .filter((s) => s !== '')
}

/** Compares two paths level by level; a path that is the start of the other comes first. */
export function comparePaths(
  a: readonly string[] | string | null | undefined,
  b: readonly string[] | string | null | undefined,
  locale = 'de',
): number {
  const la = pathLevels(a)
  const lb = pathLevels(b)
  for (let k = 0; k < Math.min(la.length, lb.length); k++) {
    const r = compareNames(la[k], lb[k], locale)
    if (r !== 0) return r
  }
  return la.length - lb.length
}

/** Comparator by name. */
export const byName =
  <T>(name: (item: T) => string | null | undefined, locale = 'de') =>
  (x: T, y: T): number =>
    compareNames(name(x), name(y), locale)

/**
 * Comparator as in the tree: path and name together compared level by level, so folders and entries of the same level
 * are ordered by name and the entries below an object follow right after it.
 */
export const byPathAndName =
  <T>(path: (item: T) => readonly string[] | string | null | undefined, name: (item: T) => string | null | undefined, locale = 'de') =>
  (x: T, y: T): number =>
    comparePaths([...pathLevels(path(x)), name(x) ?? ''], [...pathLevels(path(y)), name(y) ?? ''], locale)
