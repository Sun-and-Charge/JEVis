/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { HttpError } from '../src/api/http'
import type { Service } from '../src/api/services'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { useNavigationStore } from '../src/stores/navigation'
import AdminServicesView from '../src/views/AdminServicesView.vue'
import RecalcDialog from '../src/components/objects/RecalcDialog.vue'

/* E10.5 services page with a mocked API; neutral placeholder data. */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []

const SCOPE = { sysAdmin: true, sites: [{ id: 1, name: 'Musterwerk', className: 'Organization', groupDirectory: null, userDirectory: null, canManage: true }] }

function service(over: Partial<Service> = {}): Service {
  return {
    id: 200,
    name: 'Berechnung',
    className: 'JECalc',
    classLabel: 'JECalc',
    enabled: true,
    cycleMs: 900_000,
    maxThreads: 4,
    state: 'RUNNING',
    stateSince: '2026-12-01T10:00:00Z',
    lastReport: '2026-12-01T10:05:00Z',
    perRun: true,
    versions: { Enable: '2026-01-01T00:00:00Z', 'Cycle Time': '2026-02-01T00:00:00Z' },
    ...over,
  }
}

const HEALTH = {
  checkedAt: '2026-12-01T11:00:00Z',
  sources: { total: 1, items: [{ id: 100, name: 'Quelle A', path: ['Musterwerk'], state: 'ERROR', message: 'Verbindung abgelehnt', lastRun: '2026-12-01T09:00:00Z', overdueChannels: 2, withoutTarget: 0 }] },
  cleanData: { total: 1, items: [{ id: 300, name: 'Zähler 1', path: ['Musterwerk'], rawId: 299, rawLast: '2026-12-01T10:00:00Z', cleanLast: '2026-11-30T10:00:00Z', lagMs: 86_400_000, periodMs: 900_000, canWrite: true }] },
  calculations: { total: 0, items: [] },
  reports: { total: 1, items: [{ id: 400, name: 'Monatsbericht', schedule: 'MONTHLY', overdueSince: '2026-11-02T00:00:00Z', lastOutput: null, failedRequests: [] }] },
}

const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : ''))

function getMock(extra: Record<string, unknown>) {
  return vi.fn(async (p: string) => {
    if (p in extra) {
      const answer = extra[p]
      return typeof answer === 'function' ? (answer as () => unknown)() : answer
    }
    if (p === '/web/admin/scope') return SCOPE
    throw new Error('unexpected GET ' + p)
  })
}

async function mountView(http: Partial<Record<'get' | 'put', Fn>>) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'admin' }
  const wrapped: Record<string, unknown> = {}
  for (const [k, fn] of Object.entries(http)) wrapped[k] = (p: string, ...rest: unknown[]) => (fn as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest)
  Object.assign(auth.http, wrapped)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin/services', name: 'adminServices', component: Stub },
      { path: '/admin/objects/:id(\\d+)?', name: 'adminObjects', component: Stub },
      { path: '/admin/datasources/:id(\\d+)?', name: 'adminDataSources', component: Stub },
      { path: '/reports', name: 'reports', component: Stub },
    ],
  })
  await router.push('/admin/services')
  const wrapper = mount(AdminServicesView, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

describe('services page', () => {
  it('shows services, tiles, problems and disk space', async () => {
    const get = getMock({
      '/web/admin/services': {
        services: [service(), service({ id: 201, name: 'Datenabruf', state: 'SILENT' }), service({ id: 202, name: 'Bericht', enabled: false, state: 'STOPPED' })],
        canWrite: true,
        disk: [{ name: 'data', mount: '/data', totalBytes: 1000, freeBytes: 50 }],
      },
      '/web/admin/health': HEALTH,
    })
    const wrapper = await mountView({ get })
    const rows = wrapper.findAll('tr.svc-row')
    expect(rows).toHaveLength(3)
    expect(rows[0].find('.svc-state').text()).toBe('läuft')
    expect(rows[0].text()).toContain('seit')
    expect(rows[0].text()).toContain('alle 15 Minuten')
    expect(rows[1].find('.svc-state').text()).toBe('keine Meldung')
    expect(rows[2].find('[data-action="enabled"]').text()).toBe('Aktivieren')
    expect(wrapper.find('[data-tile="services"]').text()).toContain('1 mit Problem')
    expect(wrapper.find('[data-tile="calculations"]').text()).toContain('Keine Probleme')
    expect(wrapper.find('[data-section="sources"] a').attributes('href')).toBe('/admin/datasources/100')
    expect(wrapper.find('[data-section="cleanData"] a').attributes('href')).toBe('/admin/objects/300')
    expect(wrapper.find('[data-section="cleanData"]').text()).toContain('24 Stunden')
    expect(wrapper.find('[data-section="reports"] a').attributes('href')).toBe('/reports?id=400')
    expect(wrapper.find('tr.svc-disk-low').exists()).toBe(true)
    expect(wrapper.text()).toContain('Stand:')
  })

  it('is read-only for site managers', async () => {
    const get = getMock({ '/web/admin/services': { services: [service({ versions: undefined })], canWrite: false }, '/web/admin/health': HEALTH })
    const wrapper = await mountView({ get })
    expect(wrapper.find('[data-action="enabled"]').exists()).toBe(false)
    expect(wrapper.find('[data-action="cycle"]').exists()).toBe(false)
    expect(wrapper.find('.svc-disk').exists()).toBe(false)
  })

  it('tells site managers without readable services that none are visible', async () => {
    const get = getMock({ '/web/admin/services': { services: [], canWrite: false }, '/web/admin/health': HEALTH })
    const wrapper = await mountView({ get })
    expect(wrapper.find('[data-tile="services"]').text()).toContain('keine sichtbar')
    expect(wrapper.text()).toContain('Keine Dienste, die Sie sehen dürfen.')
  })

  it('disables a service with the version of "Enable"', async () => {
    const get = getMock({ '/web/admin/services': { services: [service()], canWrite: true }, '/web/admin/health': HEALTH })
    const put = vi.fn(async () => service({ enabled: false }))
    const wrapper = await mountView({ get, put })
    await wrapper.find('[data-action="enabled"]').trigger('click')
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/services/200', { enabled: false, versions: { Enable: '2026-01-01T00:00:00Z' } })
    expect(wrapper.find('[data-action="enabled"]').text()).toBe('Aktivieren')
    expect(wrapper.find('.ds-note').text()).toBe('„Berechnung“ ist deaktiviert.')
  })

  it('changes the cycle and reloads on a conflict', async () => {
    let calls = 0
    const get = getMock({
      '/web/admin/services': () => {
        calls++
        return { services: [service()], canWrite: true }
      },
      '/web/admin/health': HEALTH,
    })
    const put = vi
      .fn()
      .mockImplementationOnce(async () => service({ cycleMs: 1_800_000 }))
      .mockImplementationOnce(async () => {
        throw new HttpError(409, '')
      })
    const wrapper = await mountView({ get, put })
    await wrapper.find('[data-action="cycle"]').trigger('click')
    await flushPromises()
    const input = document.body.querySelector<HTMLInputElement>('[role="dialog"] input')!
    expect(input.value).toBe('15')
    input.value = '20000'
    input.dispatchEvent(new Event('input'))
    document.body.querySelector<HTMLFormElement>('[role="dialog"] form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(document.body.querySelector('[role="dialog"]')!.textContent).toContain('zwischen 10 Sekunden und 7 Tagen')
    expect(put).not.toHaveBeenCalled()

    input.value = '30'
    input.dispatchEvent(new Event('input'))
    document.body.querySelector<HTMLFormElement>('[role="dialog"] form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/services/200', { cycleMs: 1_800_000, versions: { 'Cycle Time': '2026-02-01T00:00:00Z' } })
    expect(document.body.querySelector('[role="dialog"]')).toBeNull()
    expect(wrapper.find('tr.svc-row').text()).toContain('alle 30 Minuten')

    await wrapper.find('[data-action="cycle"]').trigger('click')
    await flushPromises()
    const input2 = document.body.querySelector<HTMLInputElement>('[role="dialog"] input')!
    input2.value = '1'
    input2.dispatchEvent(new Event('input'))
    document.body.querySelector<HTMLSelectElement>('[role="dialog"] select')!.value = 'h'
    document.body.querySelector<HTMLSelectElement>('[role="dialog"] select')!.dispatchEvent(new Event('change'))
    document.body.querySelector<HTMLFormElement>('[role="dialog"] form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(put).toHaveBeenLastCalledWith('/web/admin/services/200', { cycleMs: 3_600_000, versions: { 'Cycle Time': '2026-02-01T00:00:00Z' } })
    expect(calls).toBe(2)
    expect(wrapper.find('tr.svc-row [role="alert"]').text()).toContain('inzwischen geändert')
  })

  it('opens the recalculation for a stuck row', async () => {
    const get = getMock({ '/web/admin/services': { services: [], canWrite: false }, '/web/admin/health': HEALTH })
    const wrapper = await mountView({ get })
    await wrapper.find('[data-section="cleanData"] [data-action="recalc"]').trigger('click')
    await flushPromises()
    const dlg = wrapper.findComponent(RecalcDialog)
    expect(dlg.exists()).toBe(true)
    expect(dlg.props('objectId')).toBe(300)
  })
})

describe('readouts through areas (finer site roles)', () => {
  it('shows only the data source problems, without services and forbidden note', async () => {
    useNavigationStore().data = { user: { id: 9, name: 'demo-user', sysAdmin: false }, sites: [], other: { analyses: [], dashboards: [] }, admin: { readouts: true } }
    const get = getMock({
      '/web/admin/scope': { sysAdmin: false, sites: [] },
      '/web/admin/services': () => {
        throw new HttpError(403, '{"code":"RIGHTS"}')
      },
      '/web/admin/health': { ...HEALTH, cleanData: { total: 0, items: [] }, reports: { total: 0, items: [] } },
    })
    const wrapper = await mountView({ get })
    expect(wrapper.find('.alert-error').exists()).toBe(false)
    expect(wrapper.find('.svc-tiles').exists()).toBe(false)
    expect(wrapper.find('#svc-services').exists()).toBe(false)
    expect(wrapper.find('#svc-clean').exists()).toBe(false)
    expect(wrapper.find('#svc-sources').exists()).toBe(true)
    expect(wrapper.find('[data-section="sources"]').text()).toContain('Quelle A')
  })
})
