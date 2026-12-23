/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'
import { loadObject, writeAttribute } from './objects'

/* Tender point 06: map of the sites and buildings (docs/WEB-API.md "Tender point 06: plans, map, mobile"). */

export interface MapPlaceStatus {
  alarms: number
  overdue: number
  limits: number
}

export interface MapPlace {
  id: number
  name: string
  className: string
  lat: number
  lon: number
  site?: { id: number; name: string } | null
  status?: MapPlaceStatus | null
  dashboard?: { id: number; name: string } | null
}

export interface MapMissing {
  id: number
  name: string
  className: string
}

/** Answer of GET /web/map. */
export interface MapData {
  /** a tiles file is installed */
  tiles: boolean
  attribution?: string | null
  places: MapPlace[]
  missing?: MapMissing[]
}

/** Path of the PMTiles file (Range requests, with the access token). */
export const TILES_PATH = '/web/tiles/basemap.pmtiles'

export const LATITUDE = 'Latitude'
export const LONGITUDE = 'Longitude'

export function loadMap(http: Pick<HttpClient, 'get'>, scope?: number | null): Promise<MapData> {
  return http.get<MapData>('/web/map' + (scope != null && scope > 0 ? `?scope=${scope}` : ''))
}

/** Marker state of a place: red with open alarms, orange with overdue data, green otherwise. */
export type PlaceState = 'alarm' | 'overdue' | 'ok'

export function placeState(place: Pick<MapPlace, 'status'>): PlaceState {
  const s = place.status
  if (s && s.alarms > 0) return 'alarm'
  if (s && s.overdue > 0) return 'overdue'
  return 'ok'
}

export const validLatitude = (v: number) => Number.isFinite(v) && v >= -90 && v <= 90
export const validLongitude = (v: number) => Number.isFinite(v) && v >= -180 && v <= 180

/**
 * "Position setzen": writes Latitude and Longitude of a site or building through the attribute endpoints (the
 * versions of the fields come from the object; 409 when someone changed them meanwhile).
 */
export async function setPosition(http: Pick<HttpClient, 'get' | 'put'>, id: number, lat: number, lon: number): Promise<void> {
  if (!validLatitude(lat) || !validLongitude(lon)) throw new RangeError('coordinates')
  const detail = await loadObject(http, id)
  const field = (name: string) => (detail.attributes ?? []).find((a) => a.name === name)
  /* a link object shows the attributes of its target; writes go there */
  const target = detail.attributesOf?.id ?? id
  await writeAttribute(http, target, LATITUDE, { value: lat, version: field(LATITUDE)?.version ?? null })
  await writeAttribute(http, target, LONGITUDE, { value: lon, version: field(LONGITUDE)?.version ?? null })
}
