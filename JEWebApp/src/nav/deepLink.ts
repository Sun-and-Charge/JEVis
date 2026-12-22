/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { nextTick, watch } from 'vue'
import { useRoute } from 'vue-router'

/*
 * Deep links into the module lists (tender point 05: the Tasks widget opens an entry): `?id=<entry>` and for plan
 * items `?plan=<plan>`. The list shows the entry (site, filters), opens its details and scrolls to it.
 */

/** A positive object id of a query value; null otherwise. */
export function parseDeepId(value: unknown): number | null {
  const v = Array.isArray(value) ? value[0] : value
  if (typeof v !== 'string' && typeof v !== 'number') return null
  const n = Number(v)
  return Number.isInteger(n) && n > 0 ? n : null
}

export interface DeepTarget {
  id: number
  plan: number | null
}

/**
 * Calls `open` once per `?id=`/`?plan=` of the route as soon as `ready` (the list is loaded); again when the query
 * changes to another entry.
 */
export function useDeepLink(ready: () => boolean, open: (target: DeepTarget) => void | Promise<void>): void {
  const route = useRoute()
  let done = ''
  const target = (): DeepTarget | null => {
    const id = parseDeepId(route?.query?.id)
    return id ? { id, plan: parseDeepId(route.query.plan) } : null
  }
  watch(
    () => [target(), ready()] as const,
    async ([t, isReady]) => {
      if (!t || !isReady) return
      const key = `${t.plan ?? ''}:${t.id}`
      if (key === done) return
      done = key
      await nextTick()
      await open(t)
    },
    { immediate: true, deep: true },
  )
}

/** Shows the details element of a list entry: scrolls to it and moves the focus to its toggle. */
export async function revealEntry(prefix: string, id: number): Promise<void> {
  await nextTick()
  const panel = document.getElementById(`${prefix}-d-${id}`) ?? document.getElementById(`${prefix}-c-${id}`)
  const toggle = document.querySelector<HTMLElement>(`[aria-controls="${prefix}-d-${id}"], [aria-controls="${prefix}-c-${id}"]`)
  toggle?.focus()
  panel?.scrollIntoView?.({ block: 'nearest' })
}

/**
 * The filter relaxed step by step until it shows the entry: `steps` are applied one after the other (e.g. clear the
 * text, then the entry's site, then all states) while `shows` is false; the filter is returned unchanged if it already
 * shows the entry.
 */
export function filterShowing<F extends object>(filter: F, steps: readonly Partial<F>[], shows: (f: F) => boolean): F {
  let f = { ...filter }
  for (const step of steps) {
    if (shows(f)) return f
    f = { ...f, ...step }
  }
  return f
}
