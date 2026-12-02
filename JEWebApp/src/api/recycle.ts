/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { HttpError, type HttpClient } from './http'

/*
 * Recycle bin of analyses and dashboards (docs/WEB-API.md "Recycle bin (analyses, dashboards)"): the deleted items
 * the user may read, restoring them (original place or a chosen directory) and deleting them for good. `objects`
 * (E10.2, "Recycle bin for all objects") lists all objects deleted on their own, for the users of the object
 * administration.
 */

export type RecycleKind = 'dashboards' | 'analyses' | 'objects'

export const RECYCLE_KINDS: readonly RecycleKind[] = ['dashboards', 'analyses']

/** The tabs of the page: "Objekte" only for the users of the object administration. */
export function recycleKinds(objects: boolean): RecycleKind[] {
  return objects ? [...RECYCLE_KINDS, 'objects'] : [...RECYCLE_KINDS]
}

/** One entry of GET /web/recycle */
export interface RecycleEntry {
  id: number
  name: string
  kind: RecycleKind
  /** ISO date-time (older databases: only the day) */
  deletedAt: string | null
  /** name of the user who deleted it, null if unknown */
  deletedBy: string | null
  /** path of the original place, null if it is gone or not readable */
  path: string | null
  /** the original place no longer exists (or is in the bin itself): restoring needs a target directory */
  parentGone: boolean
  canRestore: boolean
  canDeleteForever: boolean
}

/** One entry of GET /web/recycle?kind=objects: an object deleted on its own (not with a deleted object above it) */
export interface ObjectRecycleEntry extends Omit<RecycleEntry, 'kind'> {
  kind: 'objects'
  jevisClass: string
  classLabel: string | null
  isDirectory?: boolean
  /** number of objects deleted together with it */
  subtreeCount: number
  /** the original parent if it exists and is readable */
  parentId: number | null
  /** where the target tree opens: the original parent or its nearest ancestor outside the bin */
  openAt: number | null
}

/** Answer of GET /web/recycle?kind=objects */
export interface ObjectRecyclePage {
  total: number
  offset: number
  limit: number
  items: ObjectRecycleEntry[]
}

export const OBJECT_PAGE_SIZE = 200

/** Answer of POST /web/recycle/{id}/restore */
export interface RestoredEntry {
  id: number
  name: string
  kind: RecycleKind
  /** the directory it is in now */
  parentId: number
  path: string | null
}

type Client = Pick<HttpClient, 'get' | 'post' | 'delete'>
const lang = (locale: string) => `lang=${encodeURIComponent(locale)}`

/** `?kind=` of the page; anything else is "dashboards". */
export function parseKind(value: unknown): RecycleKind {
  const v = Array.isArray(value) ? value[0] : value
  return v === 'analyses' || v === 'objects' ? v : 'dashboards'
}

export function loadRecycleBin(http: Pick<HttpClient, 'get'>, kind: RecycleKind, locale: string): Promise<RecycleEntry[]> {
  return http.get<RecycleEntry[]>(`/web/recycle?kind=${kind}&${lang(locale)}`)
}

/** One page of the objects in the bin, newest first; `q` filters by name or id. */
export function loadObjectBin(http: Pick<HttpClient, 'get'>, locale: string, q = '', offset = 0, limit = OBJECT_PAGE_SIZE): Promise<ObjectRecyclePage> {
  const query = q.trim() ? `&q=${encodeURIComponent(q.trim())}` : ''
  return http.get<ObjectRecyclePage>(`/web/recycle?kind=objects&${lang(locale)}${query}&limit=${limit}&offset=${offset}`)
}

/** Restores the entry to its original place, or with `parent` into that directory (objects: below that object). */
export function restoreEntry(http: Pick<Client, 'post'>, id: number, locale: string, parent?: number | null, kind?: RecycleKind): Promise<RestoredEntry> {
  const extra = kind === 'objects' ? '&kind=objects' : ''
  return http.post<RestoredEntry>(`/web/recycle/${id}/restore?${lang(locale)}${extra}`, parent != null ? { parent } : {})
}

export function deleteForever(http: Pick<Client, 'delete'>, id: number, kind?: RecycleKind): Promise<void> {
  return http.delete<void>(`/web/recycle/${id}${kind === 'objects' ? '?kind=objects' : ''}`)
}

/** 409 `{ "parentGone": true }`: the original place is gone, a target directory is needed. */
export function isParentGone(e: unknown): boolean {
  return e instanceof HttpError && e.status === 409 && e.json<{ parentGone?: boolean }>()?.parentGone === true
}
