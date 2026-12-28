/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { AreaKey, AreaLevel, RightsMatrix, RightsMatrixCell, RightsMatrixUser } from '../api/admin'
import { AREA_KEYS, AREA_LEVELS } from './admin'

/*
 * Tender point 15 "Rechteübersicht": every account of a site against the six areas. The server answer is read
 * defensively (unknown levels = NONE), the cells get a text ("Bearbeiten inkl. Löschen", "Ansehen (inbegriffen)", "–")
 * and the table can be exported (CSV/Excel) with the same texts.
 */

type Translate = (key: string, values?: Record<string, unknown>) => string

export interface MatrixRow {
  id: number
  account: string
  name: string
  manage: boolean
  cells: Record<AreaKey, RightsMatrixCell>
  /** "<group> (<rights>)" of the site groups the rights come from */
  groups: string[]
}

const level = (value: unknown): AreaLevel =>
  typeof value === 'string' && (AREA_LEVELS as readonly string[]).includes(value) ? (value as AreaLevel) : 'NONE'

function cellOf(raw: unknown): RightsMatrixCell {
  const c = (raw ?? {}) as Partial<RightsMatrixCell>
  const l = level(c.level)
  return { level: l, implied: l !== 'NONE' && c.implied === true }
}

/** the rows of the table, sorted by account (the server sorts as well) */
export function matrixRows(matrix: Pick<RightsMatrix, 'users'> | null | undefined, locale: string): MatrixRow[] {
  const users: RightsMatrixUser[] = Array.isArray(matrix?.users) ? matrix!.users : []
  const rows = users
    .filter((u) => u && typeof u.id === 'number')
    .map((u) => ({
      id: u.id,
      account: String(u.account ?? ''),
      name: String(u.name ?? u.account ?? ''),
      manage: u.manage === true,
      cells: Object.fromEntries(AREA_KEYS.map((k) => [k, cellOf(u.areas?.[k])])) as Record<AreaKey, RightsMatrixCell>,
      groups: (Array.isArray(u.groups) ? u.groups : []).map((g) => String(g?.name ?? '')).filter(Boolean),
    }))
  return rows.sort((a, b) => a.account.localeCompare(b.account, locale, { sensitivity: 'base', numeric: true }))
}

/** text of a cell: "–" for none, the level, "(inbegriffen)" when another area gives it */
export function cellText(cell: RightsMatrixCell, t: Translate): string {
  if (cell.level === 'NONE') return '–'
  const text = t('admin.areaLevel.' + cell.level)
  return cell.implied ? `${text} (${t('admin.sharing.implied')})` : text
}

/** how many accounts have at least the level in the area (summary line) */
export function countAtLeast(rows: readonly MatrixRow[], key: AreaKey, min: AreaLevel): number {
  const rank = AREA_LEVELS.indexOf(min)
  return rows.filter((r) => AREA_LEVELS.indexOf(r.cells[key].level) >= rank).length
}

/** header and rows for CSV/Excel: account, name, the six areas, Verwalten, groups */
export function matrixGrid(rows: readonly MatrixRow[], t: Translate): { header: string[]; rows: string[][] } {
  const header = [
    t('admin.col.account'),
    t('admin.col.name'),
    ...AREA_KEYS.map((k) => t('admin.area.' + k)),
    t('admin.rightsMatrix.manage'),
    t('admin.rightsMatrix.groups'),
  ]
  const body = rows.map((r) => [
    r.account,
    r.name === r.account ? '' : r.name,
    ...AREA_KEYS.map((k) => cellText(r.cells[k], t)),
    r.manage ? t('admin.rightsMatrix.yes') : '–',
    r.groups.join('; '),
  ])
  return { header, rows: body }
}
