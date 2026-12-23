/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { WidgetConfig } from '../api/dashboard'

/*
 * Tender point 06: the `map` block of a Map widget
 * (`{"objectID":"-1"|"<id>","zoom":-1|1..18,"lat":null|n,"lon":null|n,"showStatus":true}`). The view reads it from the
 * widget's `config` (the dashboard answer passes the type block there) or from the raw widget.
 */

export interface MapBlock {
  /** scope object, 0 = everything the user may read */
  objectId: number
  /** -1 = automatic (fit to the markers) */
  zoom: number
  lat: number | null
  lon: number | null
  showStatus: boolean
}

const finite = (v: unknown): number | null => {
  if (v === null || v === undefined || v === '') return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}

export function parseMapBlock(raw: unknown): MapBlock {
  const b = (raw && typeof raw === 'object' ? raw : {}) as Record<string, unknown>
  const id = finite(b.objectID ?? b.objectId)
  const zoom = finite(b.zoom)
  const lat = finite(b.lat)
  const lon = finite(b.lon)
  return {
    objectId: id != null && id > 0 ? id : 0,
    zoom: zoom != null && zoom >= 1 && zoom <= 18 ? Math.round(zoom) : -1,
    lat: lat != null && lat >= -90 && lat <= 90 ? lat : null,
    lon: lon != null && lon >= -180 && lon <= 180 ? lon : null,
    showStatus: b.showStatus !== false && b.showStatus !== 'false',
  }
}

export function mapBlock(widget: Pick<WidgetConfig, 'config'>): MapBlock {
  const config = widget.config as Record<string, unknown> | null | undefined
  return parseMapBlock(config?.map ?? config ?? (widget as { map?: unknown }).map)
}
