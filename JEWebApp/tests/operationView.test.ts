/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h, type Component } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ControlPoint } from '../src/api/operation'
import InputWidget from '../src/components/dashboard/InputWidget.vue'
import ControlPointSetting from '../src/dashboard/edit/types/ControlPointSetting.vue'
import type { WidgetContext } from '../src/dashboard/context'
import { i18n } from '../src/i18n'
import { pointListOf } from '../src/operation/operation'
import { useAuthStore } from '../src/stores/auth'
import AdminSharingView from '../src/views/AdminSharingView.vue'
import AdminServicesView from '../src/views/AdminServicesView.vue'
import OperationView from '../src/views/OperationView.vue'
import { widget } from './fixtures/dashboard'
import { httpError } from './fixtures/edit'

/* Tender point 14 "Steuerung" in the views: cards, confirmation, polling, log, widgets, rights, services (neutral data) */

type Fn = ReturnType<typeof vi.fn>
const Stub = defineComponent({ render: () => h('div') })
const mounted: VueWrapper[] = []
const dialog = (w: VueWrapper) => w.findAll('[role="dialog"]').at(-1)!

async function mountWith(component: Component, http: Partial<Record<'get' | 'post' | 'put' | 'delete' | 'getBlob', Fn>>, options: { props?: Record<string, unknown>; path?: string } = {}) {
  const auth = useAuthStore()
  Object.assign(auth.http, http)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/operation', name: 'operation', component: Stub },
      { path: '/admin/objects/:id(\\d+)?', name: 'adminObjects', component: Stub },
      { path: '/recycle', name: 'recycle', component: Stub },
    ],
  })
  await router.push(options.path ?? '/operation')
  const wrapper = mount(component, { props: options.props ?? {}, global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return { w: wrapper, router }
}

const point = (over: Record<string, unknown> = {}) => ({
  id: 9001,
  name: 'Heizung Verwaltung – Sollwert',
  path: 'Musterwerk / Steuerungen',
  site: 100,
  valueType: 'NUMBER',
  unit: '°C',
  min: 16,
  max: 24,
  step: 0.5,
  labels: { on: 'Ein', off: 'Aus' },
  enabled: true,
  confirm: true,
  canOperate: true,
  canEdit: true,
  connection: 8800,
  notifier: null,
  unavailable: null,
  setpoint: { value: 21, ts: '2026-12-30T10:00:00.000+01:00' },
  actual: { value: 20.5, ts: '2026-12-30T10:05:00.000+01:00' },
  actualHidden: false,
  openCommand: null,
  last: { status: 'WRITTEN', ts: '2026-12-30T10:00:01.000+01:00', user: 'demo-verwalter', value: '21' },
  ...over,
})
const fan = (over: Record<string, unknown> = {}) =>
  point({ id: 9002, name: 'Lüftung Halle – Freigabe', valueType: 'BOOLEAN', unit: null, min: null, max: null, step: null, confirm: false, canEdit: false, setpoint: { value: 0, ts: '2026-12-30T10:00:00.000+01:00' }, actual: null, actualHidden: true, last: null, ...over })
const cmd = (over: Record<string, unknown> = {}) => ({ id: 4711, point: 9001, site: 100, value: '21.5', status: 'PENDING', final: false, user: 'demo-verwalter', requestedAt: '2026-12-31T09:00:00.000+01:00', source: 'web', reason: null, oldValue: null, readbackValue: null, message: null, timeout: 30, ...over })

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  vi.useRealTimers()
})

describe('Steuerung: Steuerungen', () => {
  it('shows the points with Ist, Soll, last action and the reasons they cannot be operated', async () => {
    const list = { site: null, available: true, points: [point(), fan(), point({ id: 9003, name: 'Kessel – Sollwert', canOperate: false, canEdit: false }), point({ id: 9004, name: 'Pumpe – Sollwert', unavailable: 'NOTIFIER_UNREACHABLE' })] }
    const get = vi.fn(async (p: string) => (p.startsWith('/web/operation') ? list : []))
    const { w } = await mountWith(OperationView, { get })
    expect(get).toHaveBeenCalledWith('/web/operation?lang=de')
    expect(w.find('h1').text()).toBe('Steuerung')
    const cards = w.findAll('.op-card')
    expect(cards).toHaveLength(4)
    expect(cards[0].find('.op-actual').text()).toBe('20,5 °C')
    expect(cards[0].find('.op-setpoint').text()).toBe('21,0 °C')
    expect(cards[0].text()).toContain('demo-verwalter')
    expect(cards[0].find('.op-edit').exists()).toBe(true)
    expect(cards[1].find('.op-actual').text()).toBe('nicht sichtbar')
    expect(cards[1].find('.op-setpoint').text()).toBe('Aus')
    expect(cards[1].find('[role="switch"]').attributes('aria-checked')).toBe('false')
    expect(cards[2].find('.op-controls').exists()).toBe(false)
    expect(cards[2].text()).toContain('Nur ansehen')
    expect(cards[3].find('[data-unavailable]').text()).toBe('JENotifier nicht erreichbar')
    expect((cards[3].find('.op-set').element as HTMLButtonElement).disabled).toBe(true)
    /* "Neue Steuerung" only with a site whose directory allows creating */
    expect(w.find('.op-new').exists()).toBe(false)
  })

  it('checks the value, asks with old and new value, sends and follows the command until WRITTEN', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval'] })
    let state = 0
    const get = vi.fn(async (p: string) => {
      if (p === '/web/operation/commands/4711') return ++state < 2 ? cmd({ status: 'CLAIMED' }) : cmd({ status: 'WRITTEN', final: true, oldValue: '21', readbackValue: '21.5' })
      return { site: null, available: true, points: [point()] }
    })
    const post = vi.fn(async () => cmd())
    const { w } = await mountWith(OperationView, { get, post })
    const card = w.find('.op-card')
    const input = card.find('input.op-input')
    expect((input.element as HTMLInputElement).value).toBe('21')
    await input.setValue('21,3')
    expect(card.find('.iso-field-error').text()).toContain('Schritten von 0,5 ab 16')
    expect((card.find('.op-set').element as HTMLButtonElement).disabled).toBe(true)
    await card.find('.op-plus').trigger('click')
    expect((input.element as HTMLInputElement).value).toBe('21,5')
    await card.find('form.op-number').trigger('submit')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    expect(dialog(w).text()).toContain('Wert von 21,0 °C auf 21,5 °C setzen?')
    await dialog(w).find('input[maxlength="500"]').setValue('Absenkung Feiertage')
    await dialog(w).find('.op-confirm').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/operation/9001/commands?lang=de', { value: 21.5, reason: 'Absenkung Feiertage', source: 'web' })
    expect(card.find('.op-state-line').attributes('data-status')).toBe('PENDING')
    expect(card.find('.op-spinner').exists()).toBe(true)
    expect(card.find('.op-cancel').exists()).toBe(true)
    await vi.advanceTimersByTimeAsync(1000)
    await flushPromises()
    expect(card.find('.op-state-line').attributes('data-status')).toBe('CLAIMED')
    expect(card.find('.op-cancel').exists()).toBe(false)
    await vi.advanceTimersByTimeAsync(1000)
    await flushPromises()
    const line = w.find('.op-card .op-state-line')
    expect(line.attributes('data-status')).toBe('WRITTEN')
    expect(line.classes()).toContain('is-ok')
    expect(line.text()).toContain('21,5 °C geschrieben, Rückmeldung 21,5 °C')
    /* the list is read again after the final state */
    expect(get.mock.calls.filter((c) => c[0] === '/web/operation?lang=de').length).toBe(2)
  })

  it('switches a boolean point without confirmation and shows refusals as text', async () => {
    const get = vi.fn(async () => ({ site: null, available: true, points: [fan()] }))
    const post = vi.fn(async () => {
      throw httpError(409, { code: 'OPEN_COMMAND', message: 'x', command: cmd({ point: 9002, value: 'true', status: 'CLAIMED', final: false, user: 'demo-user' }) })
    })
    const { w } = await mountWith(OperationView, { get, post })
    await w.find('.op-card [role="switch"]').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/operation/9002/commands?lang=de', { value: true, source: 'web' })
    expect(w.find('.op-card [role="alert"]').text()).toBe('Für diese Steuerung läuft bereits ein Vorgang: demo-user setzt Ein (Wird geschrieben).')
    /* the open command of the other user is followed */
    expect(w.find('.op-card .op-state-line').attributes('data-status')).toBe('CLAIMED')
  })

  it('maps the other refusals and cancels a pending command', async () => {
    const get = vi.fn(async () => ({ site: null, available: true, points: [point({ confirm: false })] }))
    const post = vi.fn(async (_p: string, _b?: unknown): Promise<unknown> => {
      throw httpError(503, { code: 'NOTIFIER_UNREACHABLE', message: 'x' })
    })
    const { w } = await mountWith(OperationView, { get, post })
    await w.find('.op-card form.op-number').trigger('submit')
    await flushPromises()
    expect(w.find('.op-card [role="alert"]').text()).toContain('JENotifier ist nicht erreichbar')

    post.mockImplementation(async () => {
      throw httpError(400, { code: 'INVALID_VALUE', message: 'The value is above the maximum 24' })
    })
    await w.find('.op-card form.op-number').trigger('submit')
    await flushPromises()
    expect(w.find('.op-card [role="alert"]').text()).toContain('Erlaubt: 16 bis 24 °C, Schritt 0,5.')

    post.mockImplementation(async () => cmd({ value: '21' }))
    const del = vi.fn(async () => cmd({ value: '21', status: 'CANCELLED', final: true }))
    Object.assign(useAuthStore().http, { delete: del })
    await w.find('.op-card form.op-number').trigger('submit')
    await flushPromises()
    await w.find('.op-card .op-cancel').trigger('click')
    await flushPromises()
    expect(del).toHaveBeenCalledWith('/web/operation/commands/4711')
    expect(w.find('.op-card .op-state-line').attributes('data-status')).toBe('CANCELLED')
  })

  it('offers "Neue Steuerung" in the directory of the chosen site', async () => {
    const get = vi.fn(async (p: string) => {
      if (p.startsWith('/web/admin/classes') || p.includes('/classes')) return { classes: [{ name: 'Control Point', label: 'Steuerung' }], defaultClass: 'Control Point' }
      return { site: 100, available: true, points: [], directory: 300, directoryName: 'Steuerungen' }
    })
    const { useNavPrefsStore } = await import('../src/stores/navPrefs')
    useNavPrefsStore().setSite(100)
    const { useNavigationStore } = await import('../src/stores/navigation')
    useNavigationStore().data = { sites: [{ id: 100, name: 'Musterwerk', parentId: null }], other: null } as never
    const { w } = await mountWith(OperationView, { get })
    expect(get).toHaveBeenCalledWith('/web/operation?site=100&lang=de')
    expect(w.find('.op-empty').text()).toContain('Neue Steuerung')
    /* the directory comes with the list: no tree request */
    expect(get.mock.calls.some((c) => String(c[0]).startsWith('/web/admin/tree'))).toBe(false)
    await w.find('.op-new').trigger('click')
    await flushPromises()
    expect(dialog(w).text()).toContain('Steuerungen')
  })
})

describe('Steuerung: Steuerungsprotokoll', () => {
  it('lists the commands with filters, loads more pages and exports', async () => {
    const page1 = { commands: [cmd({ status: 'WRITTEN', final: true, oldValue: '21', readbackValue: '21.5', pointName: 'Heizung Verwaltung – Sollwert', pointPath: 'Musterwerk / Steuerungen', reason: 'Test' })], next: 4711 }
    const page2 = { commands: [cmd({ id: 4700, status: 'FAILED', final: true, message: 'BadNotWritable', source: 'web-widget' })], next: null }
    const get = vi.fn(async (p: string) => (p.startsWith('/web/operation/log') ? (p.includes('before=4711') ? page2 : page1) : { site: null, available: true, points: [point()] }))
    const getBlob = vi.fn(async (_p: string) => new Blob(['x']))
    const { w } = await mountWith(OperationView, { get, getBlob }, { path: '/operation?tab=log&point=9001' })
    const first = String(get.mock.calls.find((c) => String(c[0]).startsWith('/web/operation/log'))![0])
    expect(new URLSearchParams(first.split('?')[1]).get('point')).toBe('9001')
    const rows = w.findAll('.op-log-table tbody tr')
    expect(rows).toHaveLength(1)
    expect(rows[0].text()).toContain('21,0 °C → 21,5 °C')
    expect(rows[0].text()).toContain('Geschrieben')
    expect(rows[0].text()).toContain('Begründung: Test')
    await w.find('[data-more]').trigger('click')
    await flushPromises()
    expect(w.findAll('.op-log-table tbody tr')).toHaveLength(2)
    expect(w.findAll('.op-log-table tbody tr')[1].text()).toContain('BadNotWritable')
    expect(w.findAll('.op-log-table tbody tr')[1].text()).toContain('Web-Dashboard')
    expect(w.find('[data-more]').exists()).toBe(false)
    URL.createObjectURL = vi.fn(() => 'blob:x')
    URL.revokeObjectURL = vi.fn()
    await w.find('[data-export="xlsx"]').trigger('click')
    await flushPromises()
    expect(String(getBlob.mock.calls[0][0])).toMatch(/^\/web\/operation\/log\?.*format=xlsx/)
  })
})

describe('dashboard input widgets with "Auf Anlage schreiben"', () => {
  const ctx = (points: ControlPoint[], byWidget: [string, number][], reload = vi.fn()): WidgetContext =>
    ({
      dashboardId: 7,
      locale: 'de',
      scale: 1,
      values: new Map(),
      data: null,
      state: { timeFrame: 'P1D', date: null, from: null, to: null },
      shown: null,
      chart: {} as never,
      now: Date.now(),
      editing: false,
      operation: { byWidget: new Map(byWidget), points: new Map(points.map((p) => [p.id, p])), loaded: true, reload },
    }) as WidgetContext

  it('the toggle writes to the control point with source web-widget', async () => {
    const p = pointListOf({ points: [fan()] }).points[0]
    const post = vi.fn(async () => cmd({ point: 9002, value: 'true', status: 'WRITTEN', final: true }))
    const reload = vi.fn()
    const { w } = await mountWith(InputWidget, { post }, { props: { widget: widget('3', 'Toggle Switch', { rows: [] }), data: undefined, ctx: ctx([p], [['3', 9002]], reload) } })
    const sw = w.find('button[role="switch"]')
    expect(sw.exists()).toBe(true)
    await sw.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/operation/9002/commands?lang=de', { value: true, source: 'web-widget' })
    expect(reload).toHaveBeenCalled()
    expect(w.find('.op-state-line').attributes('data-status')).toBe('WRITTEN')
  })

  it('PlusMinus steps with the point, asks first when the point wants it; without the setting it stores a sample', async () => {
    const p = pointListOf({ points: [point()] }).points[0]
    const post = vi.fn(async () => cmd({ value: '21', status: 'PENDING' }))
    const { w } = await mountWith(InputWidget, { post }, { props: { widget: widget('4', 'PlusMinus', { rows: [], config: { increment: 1 } }), data: undefined, ctx: ctx([p], [['4', 9001]]) } })
    expect(w.find('output').text()).toBe('20,5 °C')
    await w.find('.pm-plus').trigger('click')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    expect(dialog(w).text()).toContain('Wert von 20,5 °C auf 21,0 °C setzen?')
    await dialog(w).find('.op-confirm').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/operation/9001/commands?lang=de', { value: 21, source: 'web-widget' })

    /* not readable: read-only with a hint */
    const { w: w2 } = await mountWith(InputWidget, { post }, { props: { widget: widget('5', 'Slider', { rows: [] }), data: undefined, ctx: ctx([], [['5', 9999]]) } })
    expect(w2.find('output').text()).toBe('Steuerung nicht verfügbar')
    expect(w2.find('input[type="range"]').attributes('disabled')).toBeDefined()
  })

  it('the editor stores the chosen control point in the widget source', async () => {
    const get = vi.fn(async () => ({ site: null, available: true, points: [point(), fan()] }))
    const raw: Record<string, unknown> = { uuid: 3, WidgetType: 'Toggle Switch', xPos: 0, yPos: 0, width: 50, height: 50, keepMe: true }
    const { w } = await mountWith(ControlPointSetting, { get }, { props: { widget: raw } })
    const select = w.find('select[data-control-point]')
    expect(select.findAll('option').map((o) => o.text())).toEqual(['Keine (Wert wird gespeichert)', 'Musterwerk / Steuerungen / Heizung Verwaltung – Sollwert', 'Musterwerk / Steuerungen / Lüftung Halle – Freigabe'])
    await select.setValue('9001')
    expect(raw.controlPoint).toBe(9001)
    expect(raw.keepMe).toBe(true)
    expect(w.text()).toContain('der Schalter kann nur Ein/Aus senden')
    await select.setValue('9002')
    expect(raw.controlPoint).toBe(9002)
    await select.setValue('')
    expect('controlPoint' in raw).toBe(false)
  })
})

describe('rights and services', () => {
  it('Freigaben: "Steuerung" with its levels, untouched by the row shortcuts', async () => {
    const levels = ['NONE', 'VIEW', 'EDIT', 'DELETE']
    const sharing = {
      groups: { VIEW: null, EDIT: null, MANAGE: null },
      usesAreas: true,
      access: { id: 61, name: 'Musterwerk – Zugang' },
      areas: [
        ...['ISO', 'OPERATIONS', 'DATA', 'ANALYSIS', 'CONFIG', 'FINANCE'].map((key) => ({ key, name: key, levels, presets: true, group: null, directories: [] })),
        { key: 'OPERATION', name: 'Steuerung', levels: ['NONE', 'VIEW', 'OPERATE', 'EDIT', 'DELETE'], presets: false, group: { id: 66, name: 'Musterwerk – Steuerung' }, directories: [{ id: 300, name: 'Steuerungen', className: 'Control Point Directory' }] },
      ],
      users: [{ id: 501, account: 'demo-verwalter', name: 'Demo Verwalter', preset: 'CUSTOM', areas: { DATA: 'VIEW', OPERATION: 'OPERATE' }, implied: [], manage: false }],
    }
    const scope = { sysAdmin: false, sites: [{ id: 1, name: 'Musterwerk', canManage: true }], visible: true }
    const get = vi.fn(async (p: string) => (p.startsWith('/web/admin/scope') ? scope : p.includes('/sharing') ? sharing : p.startsWith('/web/admin/users') ? [] : {}))
    const post = vi.fn(async () => ({ actions: [], warnings: [] }))
    const { w } = await mountWith(AdminSharingView, { get, post })
    const cell = (k: string) => w.find(`tbody tr[data-id="501"] td[data-area="${k}"] select`)
    expect(w.findAll('thead th').map((th) => th.text())).toContain('Steuerung')
    expect(w.find('.adm-area-groups').text()).toContain('Steuerung: Musterwerk – Steuerung')
    expect(cell('OPERATION').findAll('option').map((o) => o.text())).toEqual(['Keine', 'Ansehen', 'Steuern', 'Bearbeiten', 'Bearbeiten inkl. Löschen'])
    expect((cell('OPERATION').element as HTMLSelectElement).value).toBe('OPERATE')
    expect(cell('DATA').findAll('option').map((o) => o.text())).not.toContain('Steuern')
    await w.find('select[aria-label="Schnellauswahl für demo-verwalter"]').setValue('NONE')
    expect((cell('OPERATION').element as HTMLSelectElement).value).toBe('OPERATE')
    expect((cell('DATA').element as HTMLSelectElement).value).toBe('NONE')
    expect(w.find('.adm-operation-hint').exists()).toBe(true)
    await cell('OPERATION').setValue('VIEW')
    await w.findAll('button').find((b) => b.text() === 'Vorschau')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/sites/1/sharing/preview', { assignments: { '501': { areas: { DATA: 'NONE', OPERATION: 'VIEW' } } }, includeSubtree: false })
  })

  it('Dienste: shows the heartbeat of JENotifier instances', async () => {
    const services = {
      canWrite: false,
      services: [
        { id: 1, name: 'JENotifier Server', className: 'JENotifier', enabled: true, state: 'RUNNING', notifier: { lastSeen: '2026-12-31T09:00:00+01:00', reachable: true, default: true, host: 'jevis-server', drivers: ['OPC UA Server', 'MQTT Broker', 'Modbus Master'] } },
        { id: 2, name: 'JENotifier Pi', className: 'JENotifier', enabled: true, state: 'RUNNING', notifier: null },
        { id: 3, name: 'JEDataCollector', className: 'JEDataCollector', enabled: true, state: 'RUNNING' },
      ],
    }
    const scope = { sysAdmin: false, sites: [{ id: 1, name: 'Musterwerk', canManage: true }], visible: true }
    const health = { sources: { total: 0, items: [] }, cleanData: { total: 0, items: [] }, calculations: { total: 0, items: [] }, reports: { total: 0, items: [] } }
    const get = vi.fn(async (p: string) => (p.startsWith('/web/admin/services') ? services : p.startsWith('/web/admin/health') ? health : p.startsWith('/web/admin/scope') ? scope : {}))
    const { w } = await mountWith(AdminServicesView, { get })
    const rows = w.findAll('.svc-row')
    expect(rows[0].find('.svc-notifier').attributes('data-notifier')).toBe('reachable')
    expect(rows[0].text()).toContain('JENotifier erreichbar')
    expect(rows[0].text()).toContain('Standardinstanz')
    expect(rows[0].text()).toContain('Rechner: jevis-server')
    expect(rows[0].text()).toContain('Treiber: OPC UA Server, MQTT Broker, Modbus Master')
    expect(rows[1].find('.svc-notifier').attributes('data-notifier')).toBe('unseen')
    expect(rows[2].find('.svc-notifier').exists()).toBe(false)
  })
})
