/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { HttpError } from '../src/api/http'
import type { OnDemandState, ReportDirectory, ReportList } from '../src/api/reports'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import ReportOnDemand from '../src/components/reports/ReportOnDemand.vue'
import ReportsView from '../src/views/ReportsView.vue'
import { config } from './fixtures/reportConfig'
import { monthlyFiles, report } from './fixtures/reports'

/* tender point 07 in the report list: run status, "Neuer Bericht", "Bearbeiten" and "Jetzt ausführen" */

const Stub = defineComponent({ render: () => h('div') })

const LIST: ReportList = {
  reports: [
    report(23801, {
      canWrite: true,
      status: { status: 'WAITING', message: 'Gas ohne Daten', periodStart: '2026-11-01T00:00:00+01:00', periodEnd: '2026-12-01T00:00:00+01:00', kind: 'SCHEDULED' },
    }),
    report(23802, { name: 'Monatsbericht Musterwerk', latest: null, count: 0, canWrite: true, status: { status: 'FAILED', message: 'Vorlage fehlt' } }),
    report(23803, { name: 'Jahresbericht Wasser', latest: null, count: 0 }),
  ],
}

const DIRS: ReportDirectory[] = [
  { id: 300, name: 'Berichte', site: { id: 7100, name: 'Musterwerk' } },
  { id: 301, name: 'Energie', path: 'Berichte', site: { id: 7101, name: 'Zweigwerk' } },
]

const onDemand = (requests: OnDemandState['requests'] = []): OnDemandState => ({
  id: 23801,
  name: 'Monatsbericht Energie',
  schedule: 'MONTHLY',
  timeZone: 'Europe/Berlin',
  canRequest: true,
  reason: null,
  periods: [
    { start: '2026-12-01T00:00:00+01:00', end: '2027-01-01T00:00:00+01:00', current: true },
    { start: '2026-11-01T00:00:00+01:00', end: '2026-12-01T00:00:00+01:00', current: false },
  ],
  requests,
})

function api(dirs: ReportDirectory[] = []) {
  let requests: OnDemandState['requests'] = []
  const get = vi.fn(async (path: string) => {
    if (path === '/web/reports') return LIST
    if (path === '/web/reports/directories') return dirs
    if (/^\/web\/reports\/\d+\/on-demand$/.test(path)) return onDemand(requests)
    if (/^\/web\/reports\/\d+\/files$/.test(path)) return monthlyFiles()
    if (path === '/web/reports/23801/config') return config({ id: 23801 })
    throw new Error('unexpected ' + path)
  })
  const post = vi.fn(async (path: string, body?: unknown) => {
    if (path === '/web/reports') return config({ id: 24099, name: (body as { name: string }).name })
    if (path === '/web/reports/23801/run-now') {
      requests = [
        { id: 'now-1', kind: 'NOW', start: null, end: null, requestedAt: '2026-12-28T10:00:00+01:00', requestedByName: 'Demo Nutzer', mine: true, mail: true, status: 'PENDING', pdf: false, xlsx: false },
      ]
      return requests[0]
    }
    throw new Error('unexpected ' + path)
  })
  const getBlob = vi.fn(async () => new Blob(['%PDF'], { type: 'application/pdf' }))
  return { get, post, getBlob }
}

async function mountView(client: ReturnType<typeof api>, query: Record<string, string> = {}) {
  const auth = useAuthStore()
  Object.assign(auth.http, client)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/reports', name: 'reports', component: Stub },
      { path: '/reports/:id/edit', name: 'reportEdit', component: Stub },
    ],
  })
  await router.push({ path: '/reports', query })
  const wrapper = mount(ReportsView, { global: { plugins: [router, i18n] }, attachTo: document.body })
  await flushPromises()
  return { wrapper, router }
}

describe('report list with the editor (tender point 07)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    i18n.global.locale.value = 'de'
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:test/1'), revokeObjectURL: vi.fn() }))
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    document.body.innerHTML = ''
  })

  it('shows the run status with the message as tooltip and opens writable reports without output', async () => {
    const { wrapper: w } = await mountView(api())
    const items = w.findAll('.rep-item')
    const waiting = items[0].find('.rep-status')
    expect(waiting.text()).toBe('Wartet')
    expect(waiting.classes()).toContain('is-waiting')
    expect(waiting.attributes('title')).toContain('Gas ohne Daten')
    expect(items[1].find('.rep-status').text()).toBe('Fehler')
    expect(items[1].attributes('disabled')).toBeUndefined()
    expect(items[2].attributes('disabled')).toBeDefined()
    expect(items[2].find('.rep-status').exists()).toBe(false)
    /* writable reports: no "view only" note; no folders: no "Neuer Bericht" */
    expect(w.find('.read-only').exists()).toBe(false)
    expect(w.find('.rep-new').exists()).toBe(false)
    w.unmount()
  })

  it('creates a report in a folder and opens the editor', async () => {
    const client = api(DIRS)
    const { wrapper: w, router } = await mountView(client)
    await w.find('.rep-new').trigger('click')
    const select = document.body.querySelector('.rep-new-dir') as HTMLSelectElement
    expect([...select.options].map((o) => o.textContent)).toEqual(['Musterwerk / Berichte', 'Zweigwerk / Berichte / Energie'])
    select.value = '301'
    select.dispatchEvent(new Event('change'))
    const name = document.body.querySelector('.rep-new-name') as HTMLInputElement
    /* empty name: not sent */
    ;(document.body.querySelector('.rep-new-form') as HTMLFormElement).dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(client.post).not.toHaveBeenCalled()
    name.value = 'Monatsbericht Musterwerk'
    name.dispatchEvent(new Event('input'))
    ;(document.body.querySelector('.rep-new-form') as HTMLFormElement).dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(client.post).toHaveBeenCalledWith('/web/reports', { directoryId: 301, name: 'Monatsbericht Musterwerk' })
    expect(router.currentRoute.value.name).toBe('reportEdit')
    expect(router.currentRoute.value.params.id).toBe('24099')
    w.unmount()
  })

  it('names an existing report on 409', async () => {
    const client = api(DIRS)
    client.post.mockRejectedValueOnce(new HttpError(409, ''))
    const { wrapper: w } = await mountView(client)
    await w.find('.rep-new').trigger('click')
    const name = document.body.querySelector('.rep-new-name') as HTMLInputElement
    name.value = 'Monatsbericht Energie'
    name.dispatchEvent(new Event('input'))
    ;(document.body.querySelector('.rep-new-form') as HTMLFormElement).dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(document.body.querySelector('.edit-dialog .alert-error')?.textContent).toContain('bereits einen Bericht „Monatsbericht Energie“')
    w.unmount()
  })

  it('offers "Bearbeiten" and "Jetzt ausführen" with period and recipients, then shows the request', async () => {
    const client = api()
    const { wrapper: w } = await mountView(client, { id: '23801' })
    const edit = w.find('.rep-edit-link')
    expect(edit.text()).toBe('Bearbeiten')
    expect(edit.attributes('href')).toBe('/reports/23801/edit')
    expect(w.find('.rep-detail .rep-run .rep-status').text()).toBe('Wartet')

    await w.find('.rep-run-now').trigger('click')
    await flushPromises()
    expect(client.get).toHaveBeenCalledWith('/web/reports/23801/config')
    const dialog = document.body.querySelector('.edit-dialog')!
    expect(dialog.textContent).toContain('Zeitraum November 2026')
    expect(dialog.textContent).toContain('an 3 Empfänger gesendet')
    ;(dialog.querySelector('.edit-submit') as HTMLButtonElement).click()
    await flushPromises()
    expect(client.post).toHaveBeenCalledWith('/web/reports/23801/run-now')
    expect(document.body.querySelector('.edit-dialog')).toBeNull()
    expect(w.find('.rep-run-info').text()).toContain('Angefordert')
    const item = w.find('.rep-od-item')
    expect(item.find('.rep-od-now').text()).toBe('Jetzt ausführen')
    expect(item.find('strong').text()).toBe('Letzter abgeschlossener Zeitraum')
    expect(item.find('.rep-od-status').text()).toBe('Wartet')
    w.unmount()
  })

  it('names an open run (409) in the dialog', async () => {
    const client = api()
    const { wrapper: w } = await mountView(client, { id: '23801' })
    await w.find('.rep-run-now').trigger('click')
    await flushPromises()
    client.post.mockRejectedValueOnce(new HttpError(409, ''))
    ;(document.body.querySelector('.edit-dialog .edit-submit') as HTMLButtonElement).click()
    await flushPromises()
    expect(document.body.querySelector('.edit-dialog .alert-error')?.textContent).toContain('läuft bereits eine Ausführung')
    w.unmount()
  })

  it('has no edit actions without write right and no "Jetzt ausführen" for other schedules', async () => {
    const { wrapper: w } = await mountView(api(), { id: '23801' })
    expect(w.find('.rep-run-now').attributes('disabled')).toBeUndefined()
    w.unmount()
    const list = LIST.reports
    const saved = list[0]
    list[0] = { ...saved, schedule: 'CUSTOM' }
    const { wrapper: w2 } = await mountView(api(), { id: '23801' })
    expect(w2.find('.rep-run-now').attributes('disabled')).toBeDefined()
    expect(w2.text()).toContain('nur für Berichte mit täglichem bis jährlichem Rhythmus')
    w2.unmount()
    list[0] = { ...saved, canWrite: false }
    const { wrapper: w3 } = await mountView(api(), { id: '23801' })
    expect(w3.find('.rep-edit-link').exists()).toBe(false)
    expect(w3.find('.rep-run-now').exists()).toBe(false)
    w3.unmount()
    list[0] = saved
  })
  it('tells the details when an open request has finished (run status and latest report reload)', async () => {
    const open: OnDemandState['requests'][number] = { id: 'now-1', kind: 'NOW', start: null, end: null, requestedAt: '2026-12-28T10:00:00+01:00', requestedByName: 'Demo Nutzer', mine: true, mail: false, status: 'PENDING', pdf: false, xlsx: false }
    let requests: OnDemandState['requests'] = [open]
    const auth = useAuthStore()
    Object.assign(auth.http, { get: vi.fn(async () => onDemand(requests)) })
    const w = mount(ReportOnDemand, { props: { reportId: 23801, reportName: 'Monatsbericht Energie', refresh: 0 }, global: { plugins: [i18n] } })
    await flushPromises()
    expect(w.emitted('finished')).toBeUndefined()
    requests = [{ ...open, status: 'DONE', pdf: true, xlsx: true }]
    await w.setProps({ refresh: 1 })
    await flushPromises()
    expect(w.emitted('finished')).toHaveLength(1)
    w.unmount()
  })
})
