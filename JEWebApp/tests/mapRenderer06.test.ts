/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMapRenderer } from '../src/map/mapRenderer'

/* Tender point 06: map renderers (plain fallback, Leaflet with the authenticated PMTiles source). */

const labels = { zoomIn: '+', zoomOut: '-', map: 'Karte' }

afterEach(() => {
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

describe('map renderer', () => {
  it('uses the plain renderer without tiles', async () => {
    const container = document.createElement('div')
    document.body.appendChild(container)
    const r = await createMapRenderer({ container, tilesUrl: null, token: () => 't', attribution: '© OpenStreetMap-Mitwirkende', labels })
    r.setMarkers([{ id: 1, lat: 51, lon: 9, state: 'alarm', label: 'A' }])
    r.fit()
    expect(container.querySelector('.jm-plain')).not.toBeNull()
    expect(container.querySelector('.jm-attribution')?.textContent).toBe('© OpenStreetMap-Mitwirkende')
    expect(container.querySelectorAll('.jm-marker')).toHaveLength(1)
    r.destroy()
    expect(container.children).toHaveLength(0)
  })

  it('reads the tiles with the current token and reports a missing archive', async () => {
    const fetchMock = vi.fn(async () => new Response('', { status: 404 }))
    vi.stubGlobal('fetch', fetchMock)
    const container = document.createElement('div')
    document.body.appendChild(container)
    const failed = vi.fn()
    let token = 't1'
    const r = await createMapRenderer({
      container,
      tilesUrl: '/JEWebService/v1/web/tiles/basemap.pmtiles',
      token: () => token,
      attribution: '© OpenStreetMap-Mitwirkende',
      labels,
      onTilesFailed: failed,
    })
    r.setMarkers([
      { id: 1, lat: 51, lon: 9, state: 'ok', label: 'A' },
      { id: 2, lat: 52, lon: 10, state: 'overdue', label: 'B' },
    ])
    r.fit()
    await vi.waitFor(() => expect(failed).toHaveBeenCalled())
    const calls = fetchMock.mock.calls as unknown as [string, RequestInit][]
    expect(calls[0][0]).toBe('/JEWebService/v1/web/tiles/basemap.pmtiles')
    expect(new Headers(calls[0][1].headers).get('Authorization')).toBe('Bearer t1')
    /* only the own server */
    for (const [url] of calls) expect(url.startsWith('/')).toBe(true)
    expect(container.querySelector('.jm-leaflet')).not.toBeNull()
    expect(container.querySelector('.leaflet-control-attribution')?.textContent).toContain('OpenStreetMap-Mitwirkende')
    expect(container.querySelectorAll('.jm-lmarker')).toHaveLength(2)
    token = 't2'
    r.destroy()
  })

  it('renews the Authorization header when the token changes', async () => {
    const { AuthFetchSource } = await import('../src/map/leafletRenderer')
    const fetchMock = vi.fn(async () => new Response(new ArrayBuffer(4), { status: 206, headers: { 'Content-Range': 'bytes 0-3/4' } }))
    vi.stubGlobal('fetch', fetchMock)
    let token = 'a'
    const source = new AuthFetchSource('/x.pmtiles', () => token)
    await source.getBytes(0, 4)
    token = 'b'
    await source.getBytes(0, 4)
    const calls = fetchMock.mock.calls as unknown as [string, RequestInit][]
    expect(new Headers(calls[0][1].headers).get('Authorization')).toBe('Bearer a')
    expect(new Headers(calls[1][1].headers).get('Authorization')).toBe('Bearer b')
  })
})
