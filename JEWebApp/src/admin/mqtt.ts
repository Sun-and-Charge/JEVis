/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { HttpError } from '../api/http'
import type { MqttBrowseResult, MqttItem, MqttTopic } from '../api/datasources'

/*
 * Pure helpers of the MQTT topic browser on the data source page: which sources have it, the answer in a tolerated
 * shape, what a click on a topic, a JSON path or a Sparkplug metric fills into "Neuer Kanal mit Datenreihe".
 */

type T = (key: string, values?: Record<string, unknown>) => string

export const MQTT_BROKER_CLASS = 'MQTT Broker'
export const MQTT_CHANNEL_CLASS = 'MQTT Channel'
export const DEFAULT_FILTER = '#'
export const DEFAULT_SECONDS = 5
export const MAX_SECONDS = 30

/** What the dialog for a new channel starts with. */
export interface ChannelPrefill {
  className: string
  name: string
  /** form values by attribute name (text and enum fields) */
  attributes: Record<string, string>
}

/** A choice of the browser: the whole (plain) payload, a JSON path or a Sparkplug metric of a topic. */
export type MqttPick = { kind: 'topic'; topic: string } | { kind: 'path'; topic: string; path: string } | { kind: 'metric'; topic: string; metric: string }

export function isMqttSource(className: string | null | undefined): boolean {
  return className === MQTT_BROKER_CLASS
}

/** The problem of a topic filter as i18n key, null if it is valid (the server checks the same). */
export function filterProblem(filter: string): string | null {
  const f = filter.trim()
  if (!f) return null
  const levels = f.split('/')
  for (let i = 0; i < levels.length; i++) {
    const level = levels[i]
    if (level.includes('#') && (level !== '#' || i !== levels.length - 1)) return 'datasources.mqtt.problem.hash'
    if (level.includes('+') && level !== '+') return 'datasources.mqtt.problem.plus'
  }
  return null
}

/** Seconds of a browse, 1 … 30 (default 5 for anything that is not a number). */
export function browseSeconds(value: unknown): number {
  const n = Math.round(Number(value))
  if (!Number.isFinite(n) || value === '' || value === null) return DEFAULT_SECONDS
  return Math.min(MAX_SECONDS, Math.max(1, n))
}

function text(v: unknown): string {
  return typeof v === 'string' ? v : ''
}

function items(v: unknown): MqttItem[] {
  if (!Array.isArray(v)) return []
  return v.filter((m) => m && typeof m === 'object' && typeof m.name === 'string').map((m) => ({ name: m.name, value: m.value, type: typeof m.type === 'string' ? m.type : undefined }))
}

/** The answer of POST datasources/{id}/mqtt/browse, tolerant of missing fields. */
export function browseResultOf(answer: unknown): MqttBrowseResult {
  const a = answer && typeof answer === 'object' ? (answer as Record<string, unknown>) : {}
  const topics: MqttTopic[] = (Array.isArray(a.topics) ? a.topics : [])
    .filter((x) => x && typeof x === 'object' && typeof (x as MqttTopic).topic === 'string')
    .map((x) => {
      const t = x as Record<string, unknown>
      const format = t.format === 'JSON' || t.format === 'SPARKPLUG_B' ? t.format : 'PLAIN'
      return {
        topic: t.topic as string,
        count: Number(t.count) || 0,
        retained: t.retained === true,
        payload: text(t.payload),
        encoding: t.encoding === 'hex' ? 'hex' : 'utf8',
        truncated: t.truncated === true,
        format,
        numeric: typeof t.numeric === 'number' && Number.isFinite(t.numeric) ? t.numeric : null,
        paths: Array.isArray(t.paths) ? t.paths.filter((p) => p && typeof p.path === 'string').map((p) => ({ path: p.path as string, value: p.value })) : [],
        metrics: items(t.metrics),
      }
    })
  return { filter: text(a.filter) || DEFAULT_FILTER, seconds: Number(a.seconds) || DEFAULT_SECONDS, messages: Number(a.messages) || 0, more: a.more === true, topics }
}

/** Sparkplug birth topics carry the aliases; the values come in the data topics (NBIRTH → NDATA, DBIRTH → DDATA). */
export function dataTopic(topic: string): string {
  const levels = topic.split('/')
  if (levels.length >= 4 && levels[0] === 'spBv1.0') {
    if (levels[2] === 'NBIRTH') levels[2] = 'NDATA'
    else if (levels[2] === 'DBIRTH') levels[2] = 'DDATA'
  }
  return levels.join('/')
}

/** The last level of a topic (the name of a new channel), the whole topic if that is empty. */
export function topicName(topic: string): string {
  const levels = topic.split('/').filter((l) => l !== '')
  return levels.length ? levels[levels.length - 1] : topic
}

const MAX_NAME = 200

/** What "Neuer Kanal mit Datenreihe" starts with for a choice of the browser. */
export function channelPrefill(pick: MqttPick): ChannelPrefill {
  switch (pick.kind) {
    case 'path':
      return {
        className: MQTT_CHANNEL_CLASS,
        name: `${topicName(pick.topic)} ${pick.path}`.slice(0, MAX_NAME),
        attributes: { Topic: pick.topic, Format: 'JSON', 'Value Path': pick.path },
      }
    case 'metric': {
      const topic = dataTopic(pick.topic)
      return {
        className: MQTT_CHANNEL_CLASS,
        name: pick.metric.slice(0, MAX_NAME),
        attributes: { Topic: topic, Format: 'SPARKPLUG_B', 'Sparkplug Metric': pick.metric },
      }
    }
    default:
      return { className: MQTT_CHANNEL_CLASS, name: topicName(pick.topic).slice(0, MAX_NAME), attributes: { Topic: pick.topic, Format: 'PLAIN' } }
  }
}

/** The form values of the prefill for the fields the class has (others are ignored). */
export function prefillDrafts<D>(drafts: Record<string, D>, fieldNames: readonly string[], prefill: ChannelPrefill | null | undefined): Record<string, D | string> {
  if (!prefill) return drafts
  const out: Record<string, D | string> = { ...drafts }
  for (const [name, value] of Object.entries(prefill.attributes)) if (fieldNames.includes(name)) out[name] = value
  return out
}

/** A value of the browser as short text. */
export function valueText(value: unknown, locale = 'de-DE'): string {
  if (typeof value === 'number') return value.toLocaleString(locale, { maximumFractionDigits: 6 })
  if (typeof value === 'boolean') return value ? 'true' : 'false'
  if (value === null || value === undefined) return '–'
  return String(value)
}

/** Message of a failed browse: the codes of the browser with the server's text, else the generic message. */
export function browseErrorText(e: unknown, t: T, fallback: (e: unknown) => string): string {
  if (e instanceof HttpError) {
    const json = e.json<Record<string, unknown>>()
    const code = json && typeof json.code === 'string' ? json.code : null
    const message = json && typeof json.message === 'string' ? json.message.trim() : ''
    if (code === 'MQTT_CONNECT' || code === 'INVALID' || code === 'NOT_MQTT' || code === 'RIGHTS') {
      const base = t('datasources.mqtt.error.' + code)
      return message && code !== 'RIGHTS' ? `${base} (${message})` : base
    }
  }
  return fallback(e)
}
