/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { EChartsOption } from 'echarts'
import type { Group, GroupCompareGroup, GroupCompareMonth, GroupCompareResult, GroupCompareValues, GroupRequest, MemberKind } from '../api/groups'
import { escapeHtml, formatNumber } from '../analysis/format'
import { FALLBACK_COLORS } from '../analysis/model'
import { DASH, monthText, statusText, yearLabel } from '../co2/compare'

/*
 * "Analysen und Kennzahlen → Gruppenvergleich" (R19 part 2): the twelve months of each group, the grouped column
 * chart (one series per group, marked months lighter with a dashed outline as on the Zielvergleich page), the export
 * grid and the group editor's draft.
 */

type T = (key: string, values?: Record<string, unknown>) => string

export const MIN_COMPARE = 2
export const MAX_COMPARE = 8
/** units offered in the editor (the server converts Wh/kWh/MWh/GWh, l/m³, g/kg/t) */
export const GROUP_UNITS = ['kWh', 'MWh', 'Wh', 'GWh', 'm³', 'l', 'kg', 't', 'g'] as const

const EMPTY: GroupCompareValues = {
  actual: null,
  previousYear: null,
  deltaPrevious: null,
  deltaPreviousPct: null,
  est: null,
  status: null,
  rowsWithValue: null,
  rowCount: null,
  perArea: null,
}

/** The twelve months of a group, empty where the answer has none. */
export function groupYear(group: Pick<GroupCompareGroup, 'months'>, year: number): GroupCompareMonth[] {
  const byMonth = new Map(group.months.map((m) => [m.month, m]))
  return Array.from({ length: 12 }, (_, i) => {
    const month = `${year}-${String(i + 1).padStart(2, '0')}`
    return byMonth.get(month) ?? { month, ...EMPTY }
  })
}

/** The value shown for a month: per m² or absolute. */
export const shownValue = (v: GroupCompareValues, perArea: boolean): number | null => (perArea ? v.perArea : v.actual)

/** Unit of the shown values ("kWh", "kWh/m²"). */
export function shownUnit(unit: string | null, perArea: boolean): string {
  if (!unit) return perArea ? 'm²' : ''
  return perArea ? `${unit}/m²` : unit
}

/** Label of a group's year row ("Jahr 2026 (bis einschließlich März)"). */
export function groupYearLabel(group: GroupCompareGroup, year: number, locale: string, t: T): string {
  return yearLabel(year, [], locale, t, group.year.lastMonth)
}

/** True when any group has a value in the year. */
export function hasValues(result: GroupCompareResult): boolean {
  return result.groups.some((g) => g.months.some((m) => m.actual !== null || m.previousYear !== null))
}

/* ---------- chart ---------- */

const INK = '#1a2a45'
const MUTED = '#5b6576'
const LINE = '#d9dee6'
const FONT = 'Montserrat, Segoe UI, Arial, sans-serif'

export const groupColor = (i: number) => FALLBACK_COLORS[i % FALLBACK_COLORS.length]

/** Columns per month, one series per group; marked months lighter with a dashed outline. */
export function groupChartOption(result: GroupCompareResult, perArea: boolean, locale: string, t: T): EChartsOption {
  const year = result.year
  const unit = shownUnit(result.unit, perArea)
  const decimals = perArea ? { min: 0, max: 3 } : { min: 0, max: 2 }
  const months = Array.from({ length: 12 }, (_, i) => `${year}-${String(i + 1).padStart(2, '0')}`)
  const years = result.groups.map((g) => groupYear(g, year))
  return {
    animation: false,
    textStyle: { fontFamily: FONT, color: INK },
    grid: { left: 8, right: 16, top: 40, bottom: 8, containLabel: true },
    legend: { top: 0, type: 'scroll', textStyle: { color: INK } },
    xAxis: { type: 'category', data: months.map((m) => monthText(m, locale, true)), axisLine: { lineStyle: { color: LINE } }, axisLabel: { color: MUTED } },
    yAxis: {
      type: 'value',
      name: unit,
      nameTextStyle: { color: MUTED, align: 'left' },
      splitLine: { lineStyle: { color: LINE } },
      axisLabel: { color: MUTED, formatter: (v: number) => formatNumber(v, locale, { min: 0, max: perArea ? 2 : 0 }) },
    },
    tooltip: {
      trigger: 'axis',
      confine: true,
      formatter: (raw: unknown) => {
        const list = (Array.isArray(raw) ? raw : [raw]) as { dataIndex?: number }[]
        const index = list[0]?.dataIndex ?? -1
        if (index < 0) return ''
        const lines = [`<div style="font-weight:600">${escapeHtml(monthText(months[index], locale))}</div>`]
        result.groups.forEach((g, gi) => {
          const m = years[gi][index]
          const v = shownValue(m, perArea)
          const marked = statusText(m, t)
          lines.push(
            `<div><span style="color:${groupColor(gi)}">●</span> ${escapeHtml(g.name)}: <b>${v === null ? DASH : escapeHtml(formatNumber(v, locale, decimals) + (unit ? ' ' + unit : ''))}</b>${
              marked ? ` <span style="color:${MUTED}">(${escapeHtml(marked)})</span>` : ''
            }</div>`,
          )
        })
        return lines.join('')
      },
    },
    series: result.groups.map((g, gi) => ({
      type: 'bar',
      name: g.name,
      color: groupColor(gi),
      barMaxWidth: 28,
      data: years[gi].map((m) => {
        const v = shownValue(m, perArea)
        if (v === null) return null
        return m.status ? { value: v, itemStyle: { opacity: 0.4, borderColor: groupColor(gi), borderType: 'dashed', borderWidth: 1 } } : v
      }),
    })),
  } as EChartsOption
}

/* ---------- export ---------- */

export interface GroupExportHeader {
  month: string
  actual: string
  previous: string
  delta: string
  deltaPct: string
  perArea: string
  status: string
}

/** Header and cells of the CSV / XLSX export: per group actual, previous year, Δ, Δ % (and per m²), a note column. */
export function groupExportGrid(
  result: GroupCompareResult,
  header: GroupExportHeader,
  locale: string,
  t: T,
): { header: string[]; rows: (string | number | null)[][] } {
  const year = result.year
  const head: string[] = [header.month]
  const withUnit = (text: string, unit: string | null) => (unit ? `${text} [${unit}]` : text)
  for (const g of result.groups) {
    head.push(
      `${g.name} – ${withUnit(header.actual, g.unit)}`,
      `${g.name} – ${withUnit(header.previous, g.unit)}`,
      `${g.name} – ${withUnit(header.delta, g.unit)}`,
      `${g.name} – ${header.deltaPct}`,
    )
    if (result.perArea) head.push(`${g.name} – ${withUnit(header.perArea, shownUnit(g.unit, true))}`)
    head.push(`${g.name} – ${header.status}`)
  }
  const round1 = (v: number | null) => (v === null ? null : Math.round(v * 10) / 10)
  const cells = (v: GroupCompareValues): (string | number | null)[] => {
    const c: (string | number | null)[] = [v.actual, v.previousYear, v.deltaPrevious, round1(v.deltaPreviousPct)]
    if (result.perArea) c.push(v.perArea)
    c.push(statusText(v, t))
    return c
  }
  const years = result.groups.map((g) => groupYear(g, year))
  const rows: (string | number | null)[][] = Array.from({ length: 12 }, (_, i) => [monthText(`${year}-${String(i + 1).padStart(2, '0')}`, locale), ...years.flatMap((y) => cells(y[i]))])
  rows.push([t('groups.compare.yearRow', { year }), ...result.groups.flatMap((g) => cells(g.year))])
  return { header: head, rows }
}

/* ---------- editor draft ---------- */

export interface DraftMember {
  id: number
  kind: MemberKind
  name: string
  path: string | null
}

export interface GroupDraft {
  name: string
  medium: string
  unit: string
  /** '' = the coarsest period of the members */
  aggregation: string
  members: DraftMember[]
  area: { id: number; name: string } | null
}

export const MAX_GROUP_NAME = 100

export function emptyGroupDraft(): GroupDraft {
  return { name: '', medium: '', unit: '', aggregation: '', members: [], area: null }
}

export function groupDraftOf(g: Group): GroupDraft {
  return {
    name: g.name,
    medium: g.medium ?? '',
    unit: g.unit ?? '',
    aggregation: g.aggregation ?? '',
    members: g.members.map((m) => ({ id: m.id, kind: m.kind, name: m.name ?? '#' + m.id, path: m.path })),
    area: g.area ? { id: g.area.id, name: g.area.name ?? '#' + g.area.id } : null,
  }
}

/** A node of the row picker as a member: rows (data classes) are ROW, sites, buildings, directories and meters OBJECT. */
export function memberOf(node: { id: number; name: string; selectable: boolean; path?: string | null }): DraftMember {
  return { id: node.id, kind: node.selectable ? 'ROW' : 'OBJECT', name: node.name, path: node.path ?? null }
}

/** Adds members, skipping ones already in the list (same id and kind). */
export function addMembers(list: readonly DraftMember[], added: readonly DraftMember[]): DraftMember[] {
  const out = [...list]
  for (const m of added) if (!out.some((x) => x.id === m.id && x.kind === m.kind)) out.push(m)
  return out
}

/** The request body of a draft (preview without name allowed) and the problems before saving (i18n keys). */
export function groupRequest(draft: GroupDraft, forSave: boolean): { request: GroupRequest; problems: string[] } {
  const problems: string[] = []
  const name = draft.name.trim()
  if (forSave && !name) problems.push('groups.problem.name')
  if (name.length > MAX_GROUP_NAME) problems.push('groups.problem.nameLong')
  if (!draft.members.length) problems.push('groups.problem.members')
  if (draft.members.some((m) => m.kind === 'OBJECT') && !draft.medium) problems.push('groups.problem.medium')
  const request: GroupRequest = { name, members: draft.members.map((m) => ({ id: m.id, kind: m.kind })) }
  if (draft.medium) request.medium = draft.medium
  if (draft.unit.trim()) request.unit = draft.unit.trim()
  if (draft.aggregation) request.aggregation = draft.aggregation
  if (draft.area) request.area = draft.area.id
  return { request, problems }
}
