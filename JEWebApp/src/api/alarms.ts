/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'
import type { NoteRow } from './notes'

/** Which alarms GET /web/alarms answers: open lines (default), acknowledged ones or all. */
export type AlarmState = 'open' | 'checked' | 'all'

export const ALARM_STATES: readonly AlarmState[] = ['open', 'checked', 'all']

/**
 * An "Alarm Configuration" that reported an alarm, with its acknowledgement of this alarm (docs/ALARMS-OUTAGE.md
 * "Acknowledgement per alarm").
 */
export interface AlarmConfiguration {
  id: number
  name: string
  /** this configuration acknowledged the alarm */
  checked: boolean
  /** account that acknowledged, null if unknown or not acknowledged */
  checkedBy: string | null
  /** ISO 8601 with offset, null if not acknowledged */
  checkedAt: string | null
  /** the user may confirm (write or execute right); missing = no */
  canConfirm?: boolean
}

/** One alarm line of GET /web/alarms: the log entries of all configurations with the same row, attribute, time and type. */
export interface Alarm {
  /** alarm key `<object>|<attribute>|<epoch ms>|<type>` */
  id: string
  /** time of the alarm, ISO 8601 with offset */
  timestamp: string
  /** time of the earliest log file sample holding the alarm */
  logged: string
  /** every configuration acknowledged the alarm */
  checked: boolean
  /** at least one configuration may be confirmed by the user; missing = no */
  canConfirm?: boolean
  /** the configurations that reported the alarm ("Gemeldet von") */
  configurations: AlarmConfiguration[]
  /** the object of the alarm (same rules as the notes' row); null if it no longer exists */
  row: NoteRow | null
  site: { id: number; name: string; names?: Record<string, string> } | null
  attribute: string | null
  isValue: number | null
  /** normalised: > ≥ = ≠ < ≤ (other texts unchanged) */
  operator: string | null
  shouldBeValue: number | null
  tolerance: number | null
  /** display unit, "" if none */
  unit: string
  /** L1, L2, D1, D2, DYNAMIC, STATIC, GAP, NONE */
  type: string
  /** translated by the server (lang), e.g. "Grenzwert Stufe 1" */
  typeName: string
  /** 0 system, 1 normal, 2 standby, 4 silent; null if missing (name then "System") */
  logValue: number | null
  logValueName: string
}

/** Answer of GET /web/alarms. */
/** A data outage or transmission fault (docs/ALARMS-OUTAGE.md): open, or ended in the time frame. */
export interface AlarmOutage {
  id: string
  /** ROW: a data row got no new values; SOURCE: a data source did not read */
  kind: 'ROW' | 'SOURCE' | string
  open: boolean
  configuration: { id: number; name: string }
  object: { id: number; name: string | null; path?: string | null; readable: boolean } | null
  site: { id: number; name: string } | null
  /** newest value / readout before the outage, null if there never was one */
  since: string | null
  /** allowed minutes without data */
  minutes: number
  /** the data source in outage at the same time (row outages) */
  cause: { id: number; name: string | null } | null
  /** when the outage was found */
  opened: string | null
  /** ended: first new value / readout, null if no longer monitored */
  resumed: string | null
  /** ended: the missing values arrived later (late delivery) instead of leaving a gap */
  backfilled: boolean | null
  /** when the end was noticed */
  ended: string | null
}

export interface AlarmList {
  from: string
  to: string
  state: AlarmState
  /** newest timestamp first, at most 5000 */
  alarms: Alarm[]
  truncated: boolean
  /** open first; missing on older servers */
  outages?: AlarmOutage[]
}

export interface AlarmQuery {
  /** yyyy-MM-dd, inclusive */
  from: string
  to: string
  state: AlarmState
  timeZone: string
  lang: string
}

type GetClient = Pick<HttpClient, 'get'>

export function alarmsPath(query: AlarmQuery): string {
  const p = new URLSearchParams({ from: query.from, to: query.to, state: query.state, timeZone: query.timeZone, lang: query.lang })
  return `/web/alarms?${p.toString()}`
}

export function loadAlarms(http: GetClient, query: AlarmQuery): Promise<AlarmList> {
  return http.get<AlarmList>(alarmsPath(query))
}

/* ---- editing (E1): acknowledgement per alarm ---- */

/** At most this many alarms per POST /web/alarms/acknowledge. */
export const MAX_ACKNOWLEDGE_ITEMS = 5000

/** One alarm of an acknowledge request with the configurations of its line. */
export interface AlarmAcknowledgeItem {
  alarm: string
  configurations: number[]
}

/** Answer of POST /web/alarms/acknowledge: refused configurations are not an error of the whole request. */
export interface AlarmAcknowledgeResult {
  checked: boolean
  acknowledged: number[]
  refused: number[]
  /** account and time of the acknowledgement; null when withdrawn or nothing was written */
  checkedBy: string | null
  checkedAt: string | null
}

type PostClient = Pick<HttpClient, 'post'>

/** Acknowledges (checked = true) or withdraws the acknowledgement of single alarms (at most 5000 items). */
export function acknowledgeAlarms(
  http: PostClient,
  checked: boolean,
  items: readonly AlarmAcknowledgeItem[],
  timeZone?: string,
): Promise<AlarmAcknowledgeResult> {
  const query = timeZone ? `?${new URLSearchParams({ timeZone }).toString()}` : ''
  return http.post<AlarmAcknowledgeResult>(`/web/alarms/acknowledge${query}`, {
    checked,
    items: items.map((i) => ({ alarm: i.alarm, configurations: [...i.configurations] })),
  })
}
