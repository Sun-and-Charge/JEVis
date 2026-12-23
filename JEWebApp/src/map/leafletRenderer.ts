/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import * as Leaflet from 'leaflet'
import 'leaflet/dist/leaflet.css'
import { FetchSource, PMTiles, type RangeResponse, type Source } from 'pmtiles'
import type { MapMarker, MapRenderer, MapRendererOptions } from './mapRenderer'
import { fitView, type LatLon, type View } from './projection'

/*
 * Tender point 06: the real map. Leaflet (canvas tiles, no WebGL, so it also runs in the CC's WebView) with
 * protomaps-leaflet drawing the self-hosted PMTiles basemap (light flavour, German labels). The tiles are read with
 * Range requests carrying the current access token; nothing is loaded from third-party hosts (no default tile layer,
 * no fonts/sprites: protomaps-leaflet draws labels with local fonts and loads fonts only when `tasks` are given).
 * This module is imported lazily (own chunk), so Leaflet is not in the main bundle.
 */

/** protomaps-leaflet 5 (Leaflet 1.x build) uses the global `L`. */
const L: typeof Leaflet = ((Leaflet as unknown as { default?: typeof Leaflet }).default ?? Leaflet) as typeof Leaflet
;(globalThis as unknown as { L?: typeof Leaflet }).L ??= L

/** PMTiles source sending `Authorization: Bearer <token>` with every Range request (the token may change). */
export class AuthFetchSource implements Source {
  private readonly inner: FetchSource
  private lastToken: string | null = null

  constructor(
    url: string,
    private readonly token: () => string | null,
  ) {
    this.inner = new FetchSource(url, new Headers())
  }

  getKey(): string {
    return this.inner.getKey()
  }

  getBytes(offset: number, length: number, signal?: AbortSignal, etag?: string): Promise<RangeResponse> {
    const t = this.token()
    if (t !== this.lastToken) {
      this.lastToken = t
      this.inner.setHeaders(new Headers(t ? { Authorization: `Bearer ${t}` } : {}))
    }
    return this.inner.getBytes(offset, length, signal, etag)
  }
}

export interface LeafletRendererOptions extends MapRendererOptions {
  /** the tiles file could not be read (404, no permission, broken): the caller falls back to the plain renderer */
  onTilesFailed?: () => void
}

const toLatLng = (p: LatLon) => L.latLng(p.lat, p.lon)

export function createLeafletRenderer(o: LeafletRendererOptions): MapRenderer {
  const root = document.createElement('div')
  root.className = 'jm-map jm-leaflet'
  root.setAttribute('aria-label', o.labels.map)
  o.container.appendChild(root)

  const map = L.map(root, { zoomControl: false, attributionControl: false, minZoom: 1, maxZoom: 18, worldCopyJump: true })
  L.control.zoom({ position: 'topright', zoomInTitle: o.labels.zoomIn, zoomOutTitle: o.labels.zoomOut }).addTo(map)
  L.control.attribution({ prefix: false, position: 'bottomright' }).addAttribution(escapeHtml(o.attribution)).addTo(map)

  let destroyed = false
  if (o.tilesUrl) {
    const archive = new PMTiles(new AuthFetchSource(o.tilesUrl, o.token))
    /* check the archive first: a missing file (404) falls back to the plain background */
    archive
      .getHeader()
      .then(async (header) => {
        if (destroyed) return
        const { leafletLayer } = await import('protomaps-leaflet')
        if (destroyed) return
        /* the highest zoom of the file (e.g. a z14 extract): above it the tiles of that level are drawn larger
           instead of asking for tiles the file does not have (empty map) */
        const maxDataZoom = Math.min(15, Math.max(0, Number(header?.maxZoom) || 15))
        const layer = leafletLayer({ url: archive, flavor: 'light', lang: 'de', attribution: '', maxDataZoom } as never) as unknown as Leaflet.Layer
        layer.addTo(map)
      })
      .catch(() => {
        if (!destroyed) o.onTilesFailed?.()
      })
  }

  const markerLayer = L.layerGroup().addTo(map)
  let markers: MapMarker[] = []
  let pin: Leaflet.CircleMarker | null = null

  map.on('click', (e: Leaflet.LeafletMouseEvent) => {
    o.onClick?.({ lat: e.latlng.lat, lon: e.latlng.lng })
  })

  function draw() {
    markerLayer.clearLayers()
    for (const m of markers) {
      const icon = L.divIcon({ className: 'jm-lmarker jm-' + m.state, iconSize: [18, 18], iconAnchor: [9, 9], html: '' })
      const marker = L.marker([m.lat, m.lon], { icon, title: m.label, alt: m.label, keyboard: true, riseOnHover: true })
      marker.on('click', (e: Leaflet.LeafletMouseEvent) => {
        L.DomEvent.stopPropagation(e)
        o.onMarker?.(m.id)
      })
      marker.addTo(markerLayer)
    }
  }

  return {
    setMarkers(next) {
      markers = next.filter((m) => Number.isFinite(m.lat) && Number.isFinite(m.lon))
      draw()
    },
    fit() {
      map.invalidateSize()
      const fixedZoom = typeof o.zoom === 'number' && o.zoom > 0 ? Math.round(o.zoom) : null
      const fixedCentre = o.lat != null && o.lon != null && Number.isFinite(o.lat) && Number.isFinite(o.lon) ? { lat: o.lat, lon: o.lon } : null
      if (fixedZoom == null && !fixedCentre && markers.length > 1) {
        map.fitBounds(L.latLngBounds(markers.map((m) => [m.lat, m.lon] as [number, number])), { padding: [40, 40], maxZoom: 16, animate: false })
        return
      }
      const size = map.getSize()
      const fitted = fitView(markers, { width: size.x || 400, height: size.y || 300 })
      map.setView(toLatLng(fixedCentre ?? fitted.center), fixedZoom ?? fitted.zoom, { animate: false })
    },
    view(): View {
      const c = map.getCenter()
      return { center: { lat: c.lat, lon: c.lng }, zoom: map.getZoom() }
    },
    setPin(p) {
      pin?.remove()
      pin = p ? L.circleMarker(toLatLng(p), { radius: 7, color: '#1a2a45', weight: 3, fillColor: '#ffde00', fillOpacity: 1, interactive: false }).addTo(map) : null
    },
    resize() {
      map.invalidateSize()
    },
    destroy() {
      destroyed = true
      map.remove()
      root.remove()
    },
  }
}

function escapeHtml(s: string): string {
  return s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c] as string)
}
