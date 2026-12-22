/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { TaskItem, TaskKind, WidgetData } from '../api/dashboard'

/*
 * Tasks widget (tender point 05, docs/WEB-API.md "Dashboard widgets Video, Tasks, Ranking"): open entries of the
 * action plans, nonconformities, maintenance, appointments and reading rounds the user may read, listed by the server
 * (POST /web/dashboards/{id}/data, `tasks`); a click opens the entry in its module.
 */

export const TASK_KINDS: readonly TaskKind[] = ['ACTION', 'NONCONFORMITY', 'MAINTENANCE', 'APPOINTMENT', 'READING']
export type TaskStatusFilter = 'DUE' | 'OVERDUE' | 'OPEN'

export interface TasksConfig {
  sources: TaskKind[]
  objectId: number | null
  status: TaskStatusFilter
  days: number
  limit: number
  showSite: boolean
  showResponsible: boolean
}

export const DEFAULT_TASKS_CONFIG: TasksConfig = {
  sources: [...TASK_KINDS],
  objectId: null,
  status: 'DUE',
  days: 14,
  limit: 10,
  showSite: true,
  showResponsible: true,
}

const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)

/** The normalised `config` of a Tasks widget (GET /web/dashboards/{id}) with defaults. */
export function tasksConfig(config: Record<string, unknown> | null | undefined): TasksConfig {
  const c = config ?? {}
  const sources = Array.isArray(c.sources) ? c.sources.map((s) => String(s).toUpperCase()).filter((s): s is TaskKind => (TASK_KINDS as readonly string[]).includes(s)) : null
  const status = String(c.status ?? 'DUE').toUpperCase()
  const id = num(c.objectId)
  return {
    sources: sources ?? [...TASK_KINDS],
    objectId: id != null && id > 0 ? id : null,
    status: status === 'OVERDUE' || status === 'OPEN' ? status : 'DUE',
    days: Math.max(0, Math.trunc(num(c.days) ?? DEFAULT_TASKS_CONFIG.days)),
    limit: Math.max(1, Math.trunc(num(c.limit) ?? DEFAULT_TASKS_CONFIG.limit)),
    showSite: c.showSite !== false,
    showResponsible: c.showResponsible !== false,
  }
}

/** Route names an entry may open (the module pages with deep links). */
const ROUTES: Record<string, string> = {
  ACTION: 'actionPlans',
  NONCONFORMITY: 'nonconformities',
  MAINTENANCE: 'maintenance',
  APPOINTMENT: 'appointments',
  READING: 'readings',
}

export interface TaskRoute {
  name: string
  query: Record<string, string>
}

/**
 * Where an entry leads: the server's link if it names one of the module pages, otherwise built from kind and ids
 * (`?plan=&id=` for plan items, `?id=` for maintenance/appointments, `?round=` for reading rounds); null for unknown
 * kinds.
 */
export function taskRoute(item: Pick<TaskItem, 'kind' | 'id' | 'planId' | 'link'>): TaskRoute | null {
  const kind = String(item.kind).toUpperCase()
  const name = ROUTES[kind]
  if (!name) return null
  const link = item.link
  if (link && link.name === name) {
    const query: Record<string, string> = {}
    for (const [k, v] of Object.entries(link.query ?? {})) if (v != null && v !== '') query[k] = String(v)
    return { name, query }
  }
  if (kind === 'READING') return { name, query: { round: String(item.id) } }
  const query: Record<string, string> = { id: String(item.id) }
  if ((kind === 'ACTION' || kind === 'NONCONFORMITY') && item.planId) query.plan = String(item.planId)
  return { name, query }
}

/** Items and the number not shown of the widget's data. */
export function taskList(data: WidgetData | null | undefined): { items: TaskItem[]; more: number } {
  const items = Array.isArray(data?.tasks?.items) ? data!.tasks!.items : []
  const total = num(data?.tasks?.total) ?? items.length
  return { items, more: Math.max(0, total - items.length) }
}
