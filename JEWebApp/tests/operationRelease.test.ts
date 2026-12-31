/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h, nextTick, ref } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { DashboardConfig } from '../src/api/dashboard'
import type { AttributeField, ObjectDetail } from '../src/api/objects'
import { loadRelease, saveRelease } from '../src/api/operation'
import ObjectForm from '../src/components/objects/ObjectForm.vue'
import ControlPointCard from '../src/components/operation/ControlPointCard.vue'
import { useWidgetControlPoints } from '../src/dashboard/controlPoints'
import { i18n } from '../src/i18n'
import { connectionChoices, isConnectionField, pointListOf, releaseErrorText, releaseOf, releaseUserText } from '../src/operation/operation'
import { useAuthStore } from '../src/stores/auth'
import { httpError } from './fixtures/edit'

/*
 * Tender point 14 follow-ups: "Freigeben" (Bedienen on a single control point), the connection picker of the control
 * point form, the directory for "Neue Steuerung" and the widget points from the view configuration (neutral data).
 */

type Fn = ReturnType<typeof vi.fn>
const Stub = defineComponent({ render: () => h('div') })
const mounted: VueWrapper[] = []
const t = (key: string, values?: Record<string, unknown>) => (values ? `${key} ${JSON.stringify(values)}` : key)

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

const rawPoint = (over: Record<string, unknown> = {}) => ({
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
  canEdit: false,
  canRelease: true,
  connection: 8800,
  notifier: null,
  unavailable: null,
  setpoint: null,
  actual: null,
  actualHidden: false,
  openCommand: null,
  last: null,
  ...over,
})

const release = (over: Record<string, unknown> = {}) => ({
  point: { id: 9001, name: 'Heizung Verwaltung – Sollwert' },
  site: { id: 100, name: 'Musterwerk' },
  group: null,
  canChange: true,
  users: [],
  viaArea: [{ id: 201, account: 'demo-verwalter', name: 'Vera Walter', level: 'OPERATE' }],
  candidates: [
    { id: 202, account: 'max', name: 'max' },
    { id: 203, account: 'erika', name: 'Erika Muster' },
  ],
  ...over,
})

describe('release helpers', () => {
  it('reads the release answer defensively', () => {
    const r = releaseOf(release({ users: [{ id: 203, account: 'erika', name: 'Erika Muster' }, { account: 'no id' }], group: { id: 7, name: 'Heizung – Bedienen' } }))
    expect(r.group).toEqual({ id: 7, name: 'Heizung – Bedienen' })
    expect(r.users.map((u) => u.id)).toEqual([203])
    expect(r.viaArea[0].level).toBe('OPERATE')
    expect(releaseOf(null)).toEqual({ point: null, site: null, group: null, canChange: false, users: [], viaArea: [], candidates: [] })
    expect(releaseUserText({ name: 'Erika Muster', account: 'erika' })).toBe('Erika Muster (erika)')
    expect(releaseUserText({ name: 'max', account: 'max' })).toBe('max')
  })

  it('names the refusals', () => {
    expect(releaseErrorText(httpError(403, { code: 'SELF', message: 'x' }), t)).toBe('operation.release.error.SELF')
    expect(releaseErrorText(httpError(409, { code: 'NO_SHARING', message: 'x' }), t)).toBe('operation.release.error.NO_SHARING')
    expect(releaseErrorText(httpError(403, {}), t)).toBe('operation.release.error.RIGHTS')
    expect(releaseErrorText(httpError(404, {}), t)).toBe('operation.release.error.notFound')
    expect(releaseErrorText(new Error('offline'), t)).toBe('operation.error.network')
  })

  it('calls the release endpoints', async () => {
    const get = vi.fn(async () => release())
    const put = vi.fn(async () => release())
    await loadRelease({ get } as never, 9001)
    await saveRelease({ put } as never, 9001, [202, 203])
    expect(get).toHaveBeenCalledWith('/web/operation/9001/release')
    expect(put).toHaveBeenCalledWith('/web/operation/9001/release', { users: [202, 203] })
  })

  it('reads canRelease and the directory for "Neue Steuerung"', () => {
    const list = pointListOf({ site: 100, available: true, points: [rawPoint(), rawPoint({ id: 9002, canRelease: undefined })], directory: 300, directoryName: 'Steuerungen' })
    expect(list.points.map((p) => p.canRelease)).toEqual([true, false])
    expect(list.directory).toBe(300)
    expect(list.directoryName).toBe('Steuerungen')
    expect(pointListOf({ points: [] }).directory).toBeNull()
  })

  it('builds the connection choices', () => {
    expect(isConnectionField('Control Point', 'Connection')).toBe(true)
    expect(isConnectionField('Control Point', 'Address')).toBe(false)
    expect(isConnectionField('MQTT Channel', 'Connection')).toBe(false)
    const answer = { connections: [{ id: 8800, name: 'Demo-Broker', className: 'MQTT Broker', kind: 'MQTT Broker', path: 'Muster AG / Datenquellen' }, { id: 0, name: 'x' }, { name: 'ohne id' }, { id: 8801, name: 'SPS', kind: 'Modbus Master' }] }
    expect(connectionChoices(answer)).toEqual([
      { value: '8800', label: 'Demo-Broker (MQTT Broker) – Muster AG / Datenquellen' },
      { value: '8801', label: 'SPS (Modbus Master)' },
    ])
    expect(connectionChoices(null)).toEqual([])
  })
})

async function mountCard(point: Record<string, unknown>, http: Partial<Record<'get' | 'post' | 'put' | 'delete', Fn>>) {
  const auth = useAuthStore()
  Object.assign(auth.http, http)
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', name: 'home', component: Stub }, { path: '/admin/objects/:id?', name: 'adminObjects', component: Stub }] })
  await router.push('/')
  const list = pointListOf({ points: [point] })
  const w = mount(ControlPointCard, { props: { point: list.points[0], available: true }, global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(w)
  await flushPromises()
  return w
}

const dialog = () => document.body.querySelector<HTMLElement>('[role="dialog"]')!

describe('"Freigeben" on the control point card', () => {
  it('is offered only to users who may release', async () => {
    const w = await mountCard(rawPoint({ canRelease: false }), { get: vi.fn() })
    expect(w.find('.op-release-open').exists()).toBe(false)
    const w2 = await mountCard(rawPoint(), { get: vi.fn() })
    expect(w2.find('.op-release-open').text()).toBe('Freigeben')
  })

  it('lists direct releases and the users of the area, adds and removes users and saves the list', async () => {
    const get = vi.fn(async () => release({ users: [{ id: 203, account: 'erika', name: 'Erika Muster' }], candidates: [{ id: 202, account: 'max', name: 'max' }] }))
    const put = vi.fn(async (_p: string, body: { users: number[] }) =>
      release({ group: { id: 7, name: 'Heizung Verwaltung – Sollwert – Bedienen' }, users: body.users.map((id) => (id === 202 ? { id, account: 'max', name: 'max' } : { id, account: 'erika', name: 'Erika Muster' })), candidates: [] }),
    )
    const w = await mountCard(rawPoint(), { get, put })
    await w.find('.op-release-open').trigger('click')
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/web/operation/9001/release')
    const d = dialog()
    expect(d.textContent).toContain('Heizung Verwaltung – Sollwert freigeben')
    expect(Array.from(d.querySelectorAll('.op-release-list:not(.op-release-area) .op-release-user')).map((li) => li.querySelector('span')!.textContent)).toEqual(['Erika Muster (erika)'])
    /* the area users: read-only with their level */
    const area = d.querySelector('.op-release-area')!
    expect(area.textContent).toContain('Vera Walter (demo-verwalter)')
    expect(area.textContent).toContain('Bedienen')
    expect(area.querySelector('button')).toBeNull()
    const save = d.querySelector<HTMLButtonElement>('.op-release-save')!
    expect(save.disabled).toBe(true)

    /* add max, remove erika */
    const select = d.querySelector<HTMLSelectElement>('select')!
    select.value = '202'
    select.dispatchEvent(new Event('change'))
    await nextTick()
    d.querySelector<HTMLButtonElement>('.op-release-add')!.click()
    await nextTick()
    const removeErika = Array.from(d.querySelectorAll<HTMLButtonElement>('.op-release-user button')).find((b) => b.getAttribute('aria-label')?.includes('erika'))!
    removeErika.click()
    await nextTick()
    expect(save.disabled).toBe(false)
    save.click()
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/operation/9001/release', { users: [202] })
    expect(d.textContent).toContain('Freigabe gespeichert.')
    expect(save.disabled).toBe(true)
  })

  it('shows the refusal of the server', async () => {
    const get = vi.fn(async () => release())
    const put = vi.fn(async () => {
      throw httpError(409, { code: 'NO_SHARING', message: 'x' })
    })
    const w = await mountCard(rawPoint(), { get, put })
    await w.find('.op-release-open').trigger('click')
    await flushPromises()
    const d = dialog()
    const select = d.querySelector<HTMLSelectElement>('select')!
    select.value = '203'
    select.dispatchEvent(new Event('change'))
    await nextTick()
    d.querySelector<HTMLButtonElement>('.op-release-add')!.click()
    await nextTick()
    d.querySelector<HTMLButtonElement>('.op-release-save')!.click()
    await flushPromises()
    expect(d.querySelector('[role="alert"]')!.textContent).toContain('Der Standort hat noch keine Bereichsgruppen')
  })

  it('without the right the dialog shows the reason', async () => {
    const get = vi.fn(async () => {
      throw httpError(403, { code: 'RIGHTS', message: 'x' })
    })
    const w = await mountCard(rawPoint(), { get })
    await w.find('.op-release-open').trigger('click')
    await flushPromises()
    expect(dialog().querySelector('[role="alert"]')!.textContent).toContain('Nur Sys Admins')
    expect(dialog().querySelector('.op-release-save')).toBeNull()
  })
})

describe('connection picker of the control point form', () => {
  const fields = (): AttributeField[] => [
    { name: 'Connection', label: 'Verbindung', editor: 'objectTarget', value: '8800', version: 'f-c' } as AttributeField,
    { name: 'Address', label: 'Adresse', editor: 'text', value: 'demo/heizung/set', version: 'f-a' } as AttributeField,
  ]
  const detail = (jevisClass = 'Control Point'): ObjectDetail => ({
    object: { id: 9001, name: 'Heizung', jevisClass, classLabel: 'Steuerung', isDirectory: false, hasChildren: true, canWrite: true, canCreate: true, canDelete: true, parent: { id: 300, name: 'Steuerungen' } },
    attributes: fields(),
    version: 'v1',
    canWrite: true,
    canDelete: true,
    canCreate: true,
  })
  const connections = { connections: [{ id: 8800, name: 'Demo-Broker', className: 'MQTT Broker', kind: 'MQTT Broker', path: 'Muster AG' }, { id: 8801, name: 'SPS', className: 'Modbus Master', kind: 'Modbus Master', path: 'Muster AG' }] }

  function mountForm(http: Partial<Record<'get' | 'put', Fn>>) {
    const auth = useAuthStore()
    auth.user = { id: 7, name: 'admin' }
    Object.assign(auth.http, http)
    const w = mount(ObjectForm, { props: { objectId: 9001 }, global: { plugins: [i18n] }, attachTo: document.body })
    mounted.push(w)
    return w
  }

  it('chooses the connection from the readable connections and saves the id', async () => {
    const get = vi.fn(async (p: string) => (p.startsWith('/web/operation/connections') ? connections : detail()))
    const put = vi.fn(async (_p: string, _b: unknown) => ({}))
    const w = mountForm({ get, put })
    await flushPromises()
    expect(get.mock.calls.some((c) => String(c[0]).startsWith('/web/operation/connections') && !String(c[0]).includes('site='))).toBe(true)
    const select = w.find('[data-attribute="Connection"] select.obj-choices')
    expect(select.exists()).toBe(true)
    expect(select.findAll('option').map((o) => o.text())).toEqual(['– keine –', 'Demo-Broker (MQTT Broker) – Muster AG', 'SPS (Modbus Master) – Muster AG'])
    expect((select.element as HTMLSelectElement).value).toBe('8800')
    await select.setValue('8801')
    await w.find('form').trigger('submit')
    await flushPromises()
    const call = put.mock.calls.find((c) => String(c[0]).includes('/attributes/Connection'))!
    expect((call[1] as { value: unknown }).value).toBe('8801')
  })

  it('keeps an unknown current value selectable and other classes use the generic target', async () => {
    const get = vi.fn(async (p: string) => (p.startsWith('/web/operation/connections') ? { connections: [] } : { ...detail(), attributes: [{ ...fields()[0], value: '4711' }] }))
    const w = mountForm({ get })
    await flushPromises()
    const options = w.findAll('[data-attribute="Connection"] option').map((o) => o.attributes('value'))
    expect(options).toEqual(['', '4711'])
    expect(w.text()).toContain('Keine Verbindung lesbar')

    const other = vi.fn(async (_p: string) => detail('MQTT Channel'))
    const w2 = mountForm({ get: other })
    await flushPromises()
    expect(other.mock.calls.some((c) => String(c[0]).startsWith('/web/operation/connections'))).toBe(false)
    expect(w2.find('[data-attribute="Connection"] select').exists()).toBe(false)
    expect(w2.find('[data-attribute="Connection"] input[type="text"]').exists()).toBe(true)
  })
})

describe('widget control points from the view configuration', () => {
  it('reads config.controlPoint and never asks for the dashboard source', async () => {
    const get = vi.fn(async (p: string) => (p.startsWith('/web/operation') ? { points: [rawPoint()] } : null))
    const config = ref<DashboardConfig | null>({ widgets: [{ uuid: 3, type: 'Toggle Switch', config: { controlPoint: 9001 } }, { uuid: 4, type: 'Slider', config: { controlPoint: null } }] } as never)
    const Host = defineComponent({
      setup() {
        return useWidgetControlPoints({ http: { get } as never, config, locale: () => 'de' })
      },
      render: () => h('div'),
    })
    const w = mount(Host)
    mounted.push(w)
    await flushPromises()
    const vm = w.vm as unknown as { byWidget: Map<string, number>; points: Map<number, unknown>; loaded: boolean }
    expect([...vm.byWidget]).toEqual([['3', 9001]])
    expect(vm.points.has(9001)).toBe(true)
    expect(vm.loaded).toBe(true)
    expect(get.mock.calls.some((c) => String(c[0]).includes('/source'))).toBe(false)

    /* no point in the configuration: no request at all */
    get.mockClear()
    config.value = { widgets: [{ uuid: 4, type: 'Slider', config: { controlPoint: null } }] } as never
    await flushPromises()
    expect(get).not.toHaveBeenCalled()
  })
})
