/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

/* Web Mercator (EPSG:3857) in "world pixels" of 256 px tiles, as Leaflet and the PMTiles basemaps use it. */

export const TILE = 256
export const MIN_ZOOM = 1
export const MAX_ZOOM = 18
const MAX_LAT = 85.0511287798

export interface LatLon {
  lat: number
  lon: number
}

export interface Point {
  x: number
  y: number
}

export interface View {
  center: LatLon
  zoom: number
}

const clampLat = (lat: number) => Math.max(-MAX_LAT, Math.min(MAX_LAT, lat))

export function project(p: LatLon, zoom: number): Point {
  const scale = TILE * 2 ** zoom
  const sin = Math.sin((clampLat(p.lat) * Math.PI) / 180)
  return { x: ((p.lon + 180) / 360) * scale, y: (0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI)) * scale }
}

export function unproject(pt: Point, zoom: number): LatLon {
  const scale = TILE * 2 ** zoom
  const lon = (pt.x / scale) * 360 - 180
  const n = Math.PI - (2 * Math.PI * pt.y) / scale
  const lat = (180 / Math.PI) * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n)))
  return { lat, lon }
}

/** Screen position (px from the top left of a `size` container) of a point in the view. */
export function toScreen(p: LatLon, view: View, size: { width: number; height: number }): Point {
  const c = project(view.center, view.zoom)
  const q = project(p, view.zoom)
  return { x: q.x - c.x + size.width / 2, y: q.y - c.y + size.height / 2 }
}

export function fromScreen(pt: Point, view: View, size: { width: number; height: number }): LatLon {
  const c = project(view.center, view.zoom)
  return unproject({ x: pt.x - size.width / 2 + c.x, y: pt.y - size.height / 2 + c.y }, view.zoom)
}

/** The view showing all points with `padding` px around (one point: zoom 13; none: Germany). */
export function fitView(points: LatLon[], size: { width: number; height: number }, padding = 40, maxZoom = 16): View {
  const valid = points.filter((p) => Number.isFinite(p.lat) && Number.isFinite(p.lon))
  if (!valid.length) return { center: { lat: 51.16, lon: 10.45 }, zoom: 5 }
  if (valid.length === 1) return { center: valid[0], zoom: Math.min(13, maxZoom) }
  let zoom = maxZoom
  const w = Math.max(1, size.width - 2 * padding)
  const h = Math.max(1, size.height - 2 * padding)
  for (; zoom > MIN_ZOOM; zoom--) {
    const ps = valid.map((p) => project(p, zoom))
    const dx = Math.max(...ps.map((p) => p.x)) - Math.min(...ps.map((p) => p.x))
    const dy = Math.max(...ps.map((p) => p.y)) - Math.min(...ps.map((p) => p.y))
    if (dx <= w && dy <= h) break
  }
  const ps = valid.map((p) => project(p, zoom))
  const mid = { x: (Math.max(...ps.map((p) => p.x)) + Math.min(...ps.map((p) => p.x))) / 2, y: (Math.max(...ps.map((p) => p.y)) + Math.min(...ps.map((p) => p.y))) / 2 }
  return { center: unproject(mid, zoom), zoom }
}

export const clampZoom = (z: number) => Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, Math.round(z)))
