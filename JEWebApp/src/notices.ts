/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { ref } from 'vue'

/** A notice shown at the edge of the screen until it is closed: an i18n key with its parameters. */
export interface Notice {
  id: number
  key: string
  params: Record<string, unknown>
}

export const notices = ref<Notice[]>([])
let nextId = 1

export function pushNotice(key: string, params: Record<string, unknown> = {}): void {
  /* the same notice twice (e.g. several saves in a row) is shown once */
  if (notices.value.some((n) => n.key === key && JSON.stringify(n.params) === JSON.stringify(params))) return
  notices.value = [...notices.value, { id: nextId++, key, params }]
}

export function dismissNotice(id: number): void {
  notices.value = notices.value.filter((n) => n.id !== id)
}

/**
 * Write answers carry `dependents: {rows, skipped}` when they reset the derived rows depending on the changed row
 * (entry, deletion, meter exchange, readings review, range delete, CSV import). Rows the user may not reset keep their
 * old values: that is told once here for every such answer, wherever it was sent from.
 */
export function noticeDependents(answer: unknown): void {
  if (!answer || typeof answer !== 'object') return
  const d = (answer as { dependents?: unknown }).dependents
  if (!d || typeof d !== 'object') return
  const skipped = Number((d as { skipped?: unknown }).skipped)
  if (Number.isFinite(skipped) && skipped > 0) pushNotice('notices.dependentsSkipped', { n: skipped })
}
