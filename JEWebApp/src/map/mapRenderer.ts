/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { PlaceState } from '../api/map'
import { clampZoom, fitView, fromScreen, toScreen, type LatLon, type View } from './projection'

/*
 * Tender point 06: drawing of the map behind a small interface. With a tiles file the map is Leaflet +
 * protomaps-leaflet reading the self-hosted PMTiles file (leafletRenderer.ts, loaded lazily). Without tiles (`tiles:
 * false`, 404) or when Leaflet cannot be loaded, `createPlainRenderer` draws the markers on a plain background in Web
 * Mercator (same projection), with zoom buttons, dragging and a click position for "Position setzen".
 */

export interface MapMarker {
  id: number
  lat: number
  lon: number
  state: PlaceState
  /** accessible name and tooltip */
  label: string
}

export interface MapRendererOptions {
  container: HTMLElement
  /** URL of the PMTiles file, null when no tiles are installed */
  tilesUrl: string | null
  /** current access token for the tiles requests */
  token: () => string | null
  attribution: string
  /** zoom -1 (or null) = fit to the markers */
  zoom?: number | null
  lat?: number | null
  lon?: number | null
  /** texts of the zoom buttons */
  labels: { zoomIn: string; zoomOut: string; map: string }
  onMarker?: (id: number) => void
  /** click on the map (not on a marker): the position */
  onClick?: (p: LatLon) => void
}

export interface MapRenderer {
  setMarkers(markers: MapMarker[]): void
  /** fits the view to the markers (or keeps a fixed zoom/centre of the options) */
  fit(): void
  /** current view */
  view(): View
  /** marks the clicked position (Position setzen), null removes it */
  setPin(p: LatLon | null): void
  resize(): void
  destroy(): void
}

export type MapRendererFactory = (options: MapRendererOptions) => MapRenderer

const STATE_COLORS: Record<PlaceState, string> = { alarm: '#c62828', overdue: '#ef6c00', ok: '#2e7d32' }

/** Markers on a plain background (no tiles), Web Mercator. */
export const createPlainRenderer: MapRendererFactory = (o) => {
  const root = document.createElement('div')
  root.className = 'jm-map jm-plain'
  root.setAttribute('role', 'application')
  root.setAttribute('aria-label', o.labels.map)
  root.tabIndex = 0
  const layer = document.createElement('div')
  layer.className = 'jm-markers'
  const controls = document.createElement('div')
  controls.className = 'jm-zoom'
  const zin = document.createElement('button')
  zin.type = 'button'
  zin.textContent = '+'
  zin.setAttribute('aria-label', o.labels.zoomIn)
  zin.title = o.labels.zoomIn
  const zout = document.createElement('button')
  zout.type = 'button'
  zout.textContent = '−'
  zout.setAttribute('aria-label', o.labels.zoomOut)
  zout.title = o.labels.zoomOut
  controls.append(zin, zout)
  const attribution = document.createElement('div')
  attribution.className = 'jm-attribution'
  attribution.textContent = o.attribution
  const pin = document.createElement('div')
  pin.className = 'jm-pin'
  pin.hidden = true
  root.append(layer, pin, controls, attribution)
  o.container.appendChild(root)

  let markers: MapMarker[] = []
  let current: View = { center: { lat: 51.16, lon: 10.45 }, zoom: 5 }
  let pinAt: LatLon | null = null
  const size = () => ({ width: root.clientWidth || o.container.clientWidth || 400, height: root.clientHeight || o.container.clientHeight || 300 })

  function draw() {
    const s = size()
    layer.replaceChildren()
    for (const m of markers) {
      const p = toScreen(m, current, s)
      const b = document.createElement('button')
      b.type = 'button'
      b.className = 'jm-marker jm-' + m.state
      b.style.left = `${p.x}px`
      b.style.top = `${p.y}px`
      b.style.background = STATE_COLORS[m.state]
      b.title = m.label
      b.setAttribute('aria-label', m.label)
      b.dataset.id = String(m.id)
      b.addEventListener('click', (e) => {
        e.stopPropagation()
        o.onMarker?.(m.id)
      })
      layer.appendChild(b)
    }
    if (pinAt) {
      const p = toScreen(pinAt, current, s)
      pin.hidden = false
      pin.style.left = `${p.x}px`
      pin.style.top = `${p.y}px`
    } else pin.hidden = true
  }

  function zoomBy(d: number) {
    current = { center: current.center, zoom: clampZoom(current.zoom + d) }
    draw()
  }
  zin.addEventListener('click', (e) => {
    e.stopPropagation()
    zoomBy(1)
  })
  zout.addEventListener('click', (e) => {
    e.stopPropagation()
    zoomBy(-1)
  })

  /* dragging moves the view; a click without movement reports the position */
  let drag: { x: number; y: number; moved: boolean; center: LatLon } | null = null
  root.addEventListener('pointerdown', (e) => {
    if ((e.target as HTMLElement).closest('button')) return
    drag = { x: e.clientX, y: e.clientY, moved: false, center: current.center }
  })
  root.addEventListener('pointermove', (e) => {
    if (!drag) return
    const dx = e.clientX - drag.x
    const dy = e.clientY - drag.y
    if (Math.abs(dx) + Math.abs(dy) > 3) drag.moved = true
    if (!drag.moved) return
    const s = size()
    current = { center: fromScreen({ x: s.width / 2 - dx, y: s.height / 2 - dy }, { center: drag.center, zoom: current.zoom }, s), zoom: current.zoom }
    draw()
  })
  root.addEventListener('pointerup', (e) => {
    const d = drag
    drag = null
    if (!d || d.moved || (e.target as HTMLElement).closest('button')) return
    const r = root.getBoundingClientRect()
    o.onClick?.(fromScreen({ x: e.clientX - r.left, y: e.clientY - r.top }, current, size()))
  })
  root.addEventListener('keydown', (e) => {
    if (e.key === '+' || e.key === '=') zoomBy(1)
    else if (e.key === '-') zoomBy(-1)
  })

  return {
    setMarkers(next) {
      markers = next.filter((m) => Number.isFinite(m.lat) && Number.isFinite(m.lon))
      draw()
    },
    fit() {
      const fixed = typeof o.zoom === 'number' && o.zoom > 0
      const fitted = fitView(markers, size())
      current = {
        center: o.lat != null && o.lon != null && Number.isFinite(o.lat) && Number.isFinite(o.lon) ? { lat: o.lat, lon: o.lon } : fitted.center,
        zoom: fixed ? clampZoom(o.zoom as number) : fitted.zoom,
      }
      draw()
    },
    view: () => current,
    setPin(p) {
      pinAt = p
      draw()
    },
    resize: draw,
    destroy() {
      root.remove()
    },
  }
}

/**
 * The renderer of the map page, the Map widget and the embed page: Leaflet with the basemap when a tiles URL is given
 * (`onTilesFailed` is called when the archive cannot be read), else the plain renderer. Leaflet comes from its own
 * chunk; if that cannot be loaded, the plain renderer is used.
 */
export async function createMapRenderer(options: MapRendererOptions & { onTilesFailed?: () => void }): Promise<MapRenderer> {
  if (!options.tilesUrl) return createPlainRenderer(options)
  try {
    const { createLeafletRenderer } = await import('./leafletRenderer')
    return createLeafletRenderer(options)
  } catch {
    options.onTilesFailed?.()
    return createPlainRenderer({ ...options, tilesUrl: null })
  }
}
