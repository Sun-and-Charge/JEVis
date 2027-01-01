/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { WidgetConfig, WidgetData } from '../src/api/dashboard'
import { placeState, setPosition } from '../src/api/map'
import { faultColor, widgetFaults, worstFault } from '../src/dashboard/faults'
import { autoAggregation, hasHistory, historyKey, historyRequest, historySpan, rowAnalysisConfig, rowAnalysisRoute, configDefinition } from '../src/dashboard/history'
import { mapBlock, parseMapBlock } from '../src/dashboard/mapWidget'
import {
  cardLayout,
  COMPACT_HEIGHT,
  MIN_HEIGHT,
  MIN_HEIGHT_TALL,
  mobileCards,
  originalViewKey,
  readingOrder,
  readOriginalView,
  writeOriginalView,
} from '../src/dashboard/mobile'
import { createWidget } from '../src/dashboard/edit/widgetDefaults'
import { typeEditorFor, WIDGET_TYPES } from '../src/dashboard/edit/typeEditors'
import { widgetKind } from '../src/dashboard/widgets'
import { EmbedToken, takeTokenFromLocation, tokenFromHash } from '../src/map/embedToken'
import { fitView, project, toScreen, unproject } from '../src/map/projection'
import { groupOfRoute, menuGroups } from '../src/nav/menu'
import DashboardWidget from '../src/components/dashboard/DashboardWidget.vue'
import { i18n } from '../src/i18n'
import de from '../src/locales/de.json'
import en from '../src/locales/en.json'
import deTypes from '../src/locales/dashboardTypes.de.json'
import enTypes from '../src/locales/dashboardTypes.en.json'
import { useAuthStore } from '../src/stores/auth'
import { drow, widget } from './fixtures/dashboard'
import type { WidgetContext } from '../src/dashboard/context'

/* Tender point 06: faults, history popup, phone list, map (web side). */

const Stub = defineComponent({ render: () => h('div') })

const data = (rows: WidgetData['rows']): WidgetData => ({ from: '2026-12-01T00:00:00.000+01:00', to: '2026-12-02T00:00:00.000+01:00', rows })

describe('faults', () => {
  const d = data([
    { key: 'a', status: 'OK', value: 1, faults: [{ kind: 'LIMITS', since: '2026-12-01T10:00:00Z', text: 'x' }] },
    { key: 'b', status: 'OK', value: 2, faults: [{ kind: 'OVERDUE', since: '2026-12-01T09:00:00Z' }, { kind: 'ALARM', since: '2026-12-01T11:00:00Z' }] },
    { key: 'c', status: 'OK', value: 3 },
  ])

  it('lists the faults worst first with their row', () => {
    expect(widgetFaults(d).map((f) => `${f.row}:${f.kind}`)).toEqual(['b:ALARM', 'b:OVERDUE', 'a:LIMITS'])
  })

  it('has no faults without data or rows', () => {
    expect(widgetFaults(undefined)).toEqual([])
    expect(widgetFaults(data([{ key: 'x', status: 'OK', faults: [] }]))).toEqual([])
  })

  it('takes the worst kind and its colour', () => {
    expect(worstFault(widgetFaults(d))).toBe('ALARM')
    expect(faultColor('ALARM')).toBe('#c62828')
    expect(faultColor('OVERDUE')).toBe('#ef6c00')
    expect(faultColor('LIMITS')).toBe('#f9a825')
    expect(faultColor(null)).toBeNull()
  })
})

describe('history', () => {
  it('opens for value widgets with a readable row, not while editing, not with a link', () => {
    const v = widget('1', 'Value', { rows: [drow('r')] })
    expect(hasHistory(v)).toBe(true)
    expect(hasHistory(v, true)).toBe(false)
    expect(hasHistory(widget('2', 'Value', { rows: [] }))).toBe(false)
    expect(hasHistory(widget('3', 'Value', { rows: [drow('r', { readable: false })] }))).toBe(false)
    expect(hasHistory(widget('4', 'Value Editor', { rows: [drow('r')] }))).toBe(false)
    expect(hasHistory(widget('5', 'Chart', { rows: [drow('r')] }))).toBe(false)
    expect(hasHistory(widget('6', 'Value', { rows: [drow('r')], config: { link: { kind: 'DASHBOARD', id: 7 } } }))).toBe(false)
    for (const type of ['Gauge', 'LinearGauge', 'Battery', 'Shape', 'String Value']) expect(hasHistory(widget('t', type, { rows: [drow('r')] }))).toBe(true)
  })

  it('aggregates automatically by the interval length', () => {
    const day = 86_400_000
    expect(autoAggregation(0, day)).toBe('NONE')
    expect(autoAggregation(0, 6 * day)).toBe('HOURLY')
    expect(autoAggregation(0, 27 * day)).toBe('DAILY')
    expect(autoAggregation(0, 364 * day)).toBe('WEEKLY')
  })

  it('builds an unsaved one-row LINE analysis and its request', () => {
    const config = rowAnalysisConfig({ objectId: 1000, attribute: 'Value', name: 'Meter' }, 'Meter')
    expect(config.id).toBe(0)
    expect(config.charts[0].type).toBe('LINE')
    expect(config.charts[0].rows[0].key).toBe(historyKey({ objectId: 1000, attribute: 'Value' }))
    const def = configDefinition(config, 'Meter')
    expect(def.charts).toHaveLength(1)
    expect(def.charts[0].rows).toMatchObject([{ objectId: 1000, attribute: 'Value' }])
    const req = historyRequest(Date.UTC(2026, 11, 1), Date.UTC(2026, 11, 2), 'Europe/Berlin', 'de')
    expect(req).toMatchObject({ timeFrame: 'CUSTOM', aggregation: 'NONE', manipulation: 'NONE', timeZone: 'Europe/Berlin', lang: 'de' })
  })

  it('opens the row as an unsaved analysis', () => {
    const r = rowAnalysisRoute(drow('r', { objectId: 42, name: 'Meter' }), 0, 30 * 86_400_000)
    expect(r).toMatchObject({ name: 'rowAnalysis', params: { row: 42 }, query: { attribute: 'Value', name: 'Meter', tf: 'CUSTOM', agg: 'DAILY' } })
  })
})

describe('phone list', () => {
  const w = (uuid: string, type: string, x: number, y: number, width: number, height: number, title = '') => widget(uuid, type, { x, y, width, height, title })

  it('sorts by reading order with a row tolerance of 20 px', () => {
    const items = [
      { id: 'b', x: 300, y: 15 },
      { id: 'a', x: 0, y: 0 },
      { id: 'c', x: 0, y: 40 },
    ]
    expect(readingOrder(items).map((i) => i.id)).toEqual(['a', 'b', 'c'])
  })

  it('makes a Title directly above a widget its card heading', () => {
    const cards = mobileCards([w('t', 'Title', 0, 0, 200, 30, 'Strom'), w('v', 'Value', 0, 40, 200, 80), w('g', 'Gauge', 300, 0, 200, 150)])
    expect(cards.map((c) => [c.key, c.heading])).toEqual([
      ['v', 'Strom'],
      ['g', null],
    ])
  })

  it('keeps a Title with a larger gap or another column on its own', () => {
    const cards = mobileCards([w('t', 'Title', 0, 0, 200, 30, 'Strom'), w('v', 'Value', 0, 80, 200, 80), w('u', 'Title', 600, 300, 100, 30, 'Rest')])
    expect(cards.map((c) => [c.key, c.kind, c.heading])).toEqual([
      ['t', 'text', null],
      ['v', 'widget', null],
      ['u', 'text', null],
    ])
  })

  it('keeps widgets on an image together as one block', () => {
    const cards = mobileCards([w('img', 'Image', 0, 0, 800, 400), w('v1', 'Value', 100, 100, 80, 30), w('v2', 'Value', 760, 380, 100, 100), w('s', 'Shape', 300, 200, 20, 20)])
    expect(cards[0].kind).toBe('block')
    expect(cards[0].widgets.map((x) => x.uuid)).toEqual(['img', 'v1', 's'])
    /* v2 overlaps the image by less than half of its area */
    expect(cards[1].widgets.map((x) => x.uuid)).toEqual(['v2'])
  })

  it('leaves out arrows, empty widgets and titles without text', () => {
    const cards = mobileCards([w('a', 'Arrow', 0, 0, 100, 20), w('e', 'Unknown', 0, 30, 100, 20), w('t', 'Title', 0, 60, 100, 20, '  '), w('v', 'Value', 0, 100, 100, 50)])
    expect(cards.map((c) => c.key)).toEqual(['v'])
  })

  it('gives the heading to the larger widget when a small link icon lies at the same spot', () => {
    const cards = mobileCards([
      w('t', 'Title', 0, 75, 900, 25, 'Hauptbereiche'),
      w('l', 'Dashboard-Link', 0, 100, 25, 25),
      w('p', 'Pie', 0, 100, 900, 500),
    ])
    expect(cards.find((c) => c.heading === 'Hauptbereiche')?.key).toBe('p')
  })

  it('scales a block to the full width and sizes single cards by aspect ratio with minimum heights', () => {
    const [block] = mobileCards([w('img', 'Image', 100, 50, 800, 400), w('v', 'Value', 200, 150, 80, 30)])
    const lb = cardLayout(block, 400)
    expect(lb.scale).toBe(0.5)
    expect(lb.height).toBe(200)
    expect(lb.widgets[1]).toMatchObject({ x: 100, y: 100 })

    const [value] = mobileCards([w('v', 'Value', 0, 0, 400, 50)])
    expect(cardLayout(value, 360).height).toBe(COMPACT_HEIGHT)
    const [shape] = mobileCards([w('s', 'Shape', 0, 0, 400, 50)])
    expect(cardLayout(shape, 360).height).toBe(MIN_HEIGHT)
    const [chart] = mobileCards([w('c', 'Chart', 0, 0, 800, 200)])
    expect(cardLayout(chart, 360).height).toBe(MIN_HEIGHT_TALL)
    const [tall] = mobileCards([w('g', 'Gauge', 0, 0, 200, 300)])
    /* aspect ratio, but never taller than the widget itself at MAX_SCALE (300 × 1.25) */
    expect(cardLayout(tall, 360).height).toBe(375)
    /* a small square link icon stays small instead of a full-width square */
    const [icon] = mobileCards([w('l', 'Dashboard-Link', 0, 0, 100, 100)])
    expect(cardLayout(icon, 360).height).toBe(56)
    /* the widget fills the card: width × scale = card width */
    const l = cardLayout(tall, 360)
    expect(l.widgets[0].width * l.scale).toBeCloseTo(360)
  })

  it('remembers "Originalansicht" per dashboard', () => {
    const store = new Map<string, string>()
    const storage = { getItem: (k: string) => store.get(k) ?? null, setItem: (k: string, v: string) => void store.set(k, v), removeItem: (k: string) => void store.delete(k) }
    expect(readOriginalView(storage, 7)).toBe(false)
    writeOriginalView(storage, 7, true)
    expect(store.get(originalViewKey(7))).toBe('1')
    expect(readOriginalView(storage, 7)).toBe(true)
    expect(readOriginalView(storage, 8)).toBe(false)
    writeOriginalView(storage, 7, false)
    expect(readOriginalView(storage, 7)).toBe(false)
  })
})

describe('map', () => {
  it('colours places by state', () => {
    expect(placeState({ status: { alarms: 1, overdue: 3, limits: 0 } })).toBe('alarm')
    expect(placeState({ status: { alarms: 0, overdue: 3, limits: 0 } })).toBe('overdue')
    expect(placeState({ status: { alarms: 0, overdue: 0, limits: 2 } })).toBe('ok')
    expect(placeState({ status: null })).toBe('ok')
  })

  it('projects Web Mercator back and forth and fits the markers', () => {
    const p = { lat: 51.3127, lon: 9.4797 }
    const back = unproject(project(p, 10), 10)
    expect(back.lat).toBeCloseTo(p.lat, 6)
    expect(back.lon).toBeCloseTo(p.lon, 6)
    const size = { width: 400, height: 300 }
    const points = [
      { lat: 51.0, lon: 9.0 },
      { lat: 52.0, lon: 10.5 },
    ]
    const view = fitView(points, size)
    for (const q of points) {
      const s = toScreen(q, view, size)
      expect(s.x).toBeGreaterThanOrEqual(0)
      expect(s.x).toBeLessThanOrEqual(400)
      expect(s.y).toBeGreaterThanOrEqual(0)
      expect(s.y).toBeLessThanOrEqual(300)
    }
    expect(fitView([], size).zoom).toBe(5)
    expect(fitView([points[0]], size)).toEqual({ center: points[0], zoom: 13 })
  })

  it('reads the map block', () => {
    expect(parseMapBlock({ objectID: '-1', zoom: -1, lat: null, lon: null, showStatus: true })).toEqual({ objectId: 0, zoom: -1, lat: null, lon: null, showStatus: true })
    expect(parseMapBlock({ objectID: '23', zoom: 30, lat: 95, lon: '9.5', showStatus: false })).toEqual({ objectId: 23, zoom: -1, lat: null, lon: 9.5, showStatus: false })
    expect(mapBlock({ config: { map: { objectID: '5', zoom: 12 } } }).objectId).toBe(5)
    expect(mapBlock({ config: { objectId: 6, zoom: 3 } })).toMatchObject({ objectId: 6, zoom: 3 })
  })

  it('creates a Map widget with the defaults of the contract', () => {
    const created = createWidget('Map', 9, 0, 0, { locale: 'de' })
    expect(created).toMatchObject({ WidgetType: 'Map', title: 'Karte', width: 300, height: 250 })
    expect(created.map).toEqual({ objectID: '-1', zoom: -1, lat: null, lon: null, showStatus: true })
    expect(created.dataHandler).toBeUndefined()
    expect(WIDGET_TYPES.find((t) => t.id === 'Map')).toMatchObject({ hasRows: false, labelKey: 'dashboardEdit.types.names.map' })
    expect(typeEditorFor('Map')).not.toBeNull()
    expect(widgetKind('Map')).toBe('map')
  })

  it('writes Latitude and Longitude with the field versions', async () => {
    const get = vi.fn(async () => ({ object: { id: 5 }, attributes: [{ name: 'Latitude', version: 'v1' }, { name: 'Longitude', version: null }], attributesOf: null, version: 'o' }))
    const put = vi.fn(async () => ({}))
    await setPosition({ get, put } as never, 5, 51.5, 9.25)
    expect(put).toHaveBeenCalledTimes(2)
    const calls = put.mock.calls as unknown as [string, { value: number; version: unknown }][]
    expect(calls[0][0]).toContain('/objects/5/attributes/Latitude')
    expect(calls[0][1]).toMatchObject({ value: 51.5, version: 'v1' })
    expect(calls[1][0]).toContain('/objects/5/attributes/Longitude')
    expect(calls[1][1]).toMatchObject({ value: 9.25, version: null })
    await expect(setPosition({ get, put } as never, 5, 91, 0)).rejects.toThrow(RangeError)
  })

  it('adds "Karte" to the assets group', () => {
    const groups = menuGroups({} as never, { withPages: true })
    expect(groups.find((g) => g.id === 'assets')?.modules.map((m) => m.key)).toContain('map')
    expect(groupOfRoute('map')).toBe('assets')
  })
})

describe('embed token', () => {
  it('reads the fragment token once and removes it from the address', () => {
    expect(tokenFromHash('#token=abc&x=1')).toBe('abc')
    expect(tokenFromHash('')).toBeNull()
    const replaceState = vi.fn()
    const token = takeTokenFromLocation({ hash: '#token=t1', pathname: '/app/embed/map', search: '?scope=5' }, { replaceState, state: null })
    expect(token).toBe('t1')
    expect(replaceState).toHaveBeenCalledWith(null, '', '/app/embed/map?scope=5')
  })

  it('renews the token through the bridge', () => {
    let bridgeValue: string | null = 't1'
    const t = new EmbedToken('t1', () => () => bridgeValue)
    expect(t.get()).toBe('t1')
    expect(t.refresh()).toBe(false)
    bridgeValue = 't2'
    expect(t.refresh()).toBe(true)
    expect(t.get()).toBe('t2')
    expect(new EmbedToken(null, () => undefined).get()).toBeNull()
  })
})

describe('locales', () => {
  it('has the new texts in German and English', () => {
    for (const l of [de, en] as Record<string, any>[]) {
      expect(l.map.position.set).toBeTruthy()
      expect(l.dashboard.history.openAnalysis).toBeTruthy()
      expect(l.dashboard.mobile.original).toBeTruthy()
      expect(Object.keys(l.dashboard.faults.kinds)).toEqual(['ALARM', 'OVERDUE', 'LIMITS'])
      expect(l.modules.map).toBeTruthy()
    }
    for (const l of [deTypes, enTypes] as Record<string, any>[]) {
      expect(l.names.map).toBeTruthy()
      expect(l.map.autoZoom).toBeTruthy()
    }
    expect(de.dashboard.mobile.original).toBe('Originalansicht')
    expect(de.dashboard.history.openAnalysis).toBe('In Analyse öffnen')
  })
})

describe('DashboardWidget', () => {
  beforeEach(() => setActivePinia(createPinia()))

  const ctx = (editing = false): WidgetContext =>
    ({ dashboardId: 1, locale: 'de', scale: 1, values: {}, data: null, state: { timeFrame: 'P1D', date: null, from: null, to: null }, shown: null, chart: { locale: 'de', labels: {} }, now: 0, editing }) as unknown as WidgetContext

  function mountWidget(w: ReturnType<typeof widget>, d: WidgetData | undefined, editing = false) {
    const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: Stub }] })
    return mount(DashboardWidget, { props: { widget: w, data: d, ctx: ctx(editing), z: 1 }, global: { plugins: [i18n, router] } })
  }

  it('shows the fault badge with an accessible label', () => {
    const w = widget('1', 'Value', { rows: [drow('r')] })
    const wrapper = mountWidget(w, data([{ key: 'r', status: 'OK', value: 4, faults: [{ kind: 'OVERDUE' }, { kind: 'LIMITS' }] }]))
    const badge = wrapper.find('.fault-badge')
    expect(badge.exists()).toBe(true)
    expect(badge.classes()).toContain('fb-overdue')
    expect(badge.attributes('aria-label')).toContain('Data overdue')
    expect(badge.attributes('aria-label')).toContain('Outside limits')
  })

  it('emits history on click and Enter, not while editing', async () => {
    const w = widget('1', 'Value', { rows: [drow('r')] })
    const wrapper = mountWidget(w, data([{ key: 'r', status: 'OK', value: 4 }]))
    const root = wrapper.find('.widget')
    expect(root.attributes('role')).toBe('button')
    expect(root.attributes('tabindex')).toBe('0')
    await root.trigger('click')
    await root.trigger('keydown', { key: 'Enter' })
    expect(wrapper.emitted('history')).toHaveLength(2)

    const editing = mountWidget(w, undefined, true)
    await editing.find('.widget').trigger('click')
    expect(editing.emitted('history')).toBeUndefined()
    expect(editing.find('.widget').attributes('role')).toBeUndefined()
  })

  it('colours a shape without own colours by its fault, keeps own colours', () => {
    const faulty = data([{ key: 'r', status: 'OK', value: 4, faults: [{ kind: 'ALARM' }] }])
    const plain = mountWidget(widget('1', 'Shape', { rows: [drow('r')], config: {} }), faulty)
    expect(plain.find('rect').attributes('fill')).toBe('#c62828')
    const own = mountWidget(widget('2', 'Shape', { rows: [drow('r')], config: { minColor: '#00ff00', maxColor: '#0000ff', minValue: 0, maxValue: 10 } }), faulty)
    expect(own.find('rect').attributes('fill')).not.toBe('#c62828')
  })
})

describe('auth store', () => {
  beforeEach(() => setActivePinia(createPinia()))
  it('exposes the access token for the tiles requests', async () => {
    const auth = useAuthStore()
    expect(typeof auth.accessToken).toBe('function')
    await flushPromises()
  })
})

describe('history popup period', () => {
  const now = Date.UTC(2026, 11, 23, 11, 30)
  const monday = Date.UTC(2026, 11, 21)
  const sunday = Date.UTC(2026, 11, 27, 23, 59, 59)

  it('ends at now when the dashboard period runs into the future', () => {
    expect(historySpan(monday, sunday, now)).toEqual({ from: monday, to: now })
  })

  it('keeps a period in the past', () => {
    expect(historySpan(monday - 7 * 86_400_000, monday, now)).toEqual({ from: monday - 7 * 86_400_000, to: monday })
  })

  it('falls back to the last 24 hours without a usable period', () => {
    expect(historySpan(null, null, now)).toEqual({ from: now - 86_400_000, to: now })
    expect(historySpan(now + 1000, now + 2000, now)).toEqual({ from: now - 86_400_000, to: now })
  })
})

describe('phone list: label left of a value', () => {
  const w = (uuid: string, type: string, x: number, y: number, width: number, height: number, title = '') =>
    ({ uuid, type, x, y, width, height, title, layer: 1 }) as unknown as WidgetConfig

  it('takes the label on the same row as heading and keeps the section title on its own', () => {
    const cards = mobileCards([
      w('h', 'Title', 800, 75, 375, 30, 'Musterwerk'),
      w('l1', 'Title', 800, 115, 150, 30, 'Strom'),
      w('v1', 'Value', 950, 115, 225, 30),
      w('l2', 'Title', 800, 150, 150, 30, 'Gas'),
      w('v2', 'Value', 950, 150, 225, 30),
    ])
    expect(cards.map((c) => [c.kind, c.heading ?? c.widgets[0].title])).toEqual([
      ['text', 'Musterwerk'],
      ['widget', 'Strom'],
      ['widget', 'Gas'],
    ])
  })

  it('does not take a label from another row or far away', () => {
    const cards = mobileCards([w('l', 'Title', 0, 0, 100, 30, 'Strom'), w('v', 'Value', 200, 0, 100, 30), w('v2', 'Value', 110, 200, 100, 30)])
    expect(cards.find((c) => c.key === 'v')?.heading).toBeNull()
    expect(cards.find((c) => c.key === 'v2')?.heading).toBeNull()
  })
})
