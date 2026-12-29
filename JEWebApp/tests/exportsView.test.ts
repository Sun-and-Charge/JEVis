/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ExportJob, ExportSchedule, PurgePreview, ScopesAnswer } from '../src/api/exports'
import { POLL_MS } from '../src/admin/exports'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import AdminExportView from '../src/views/AdminExportView.vue'
import SideNav from '../src/components/nav/SideNav.vue'
import { useNavigationStore } from '../src/stores/navigation'
import type { Navigation } from '../src/api/navigation'
import { PARTS, PRESETS } from './fixtures/exports'

/* Tender point 16: "Verwaltung → Export" with a mocked API; neutral placeholder data. */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []

const CATALOG = { parts: PARTS, presets: PRESETS, aggregations: ['NONE', 'HOUR', 'DAY'], limits: { keepDays: 7, maxYears: 20, folderTarget: false, schedules: true } }

function scopes(over: Partial<ScopesAnswer> = {}, canManage = false): ScopesAnswer {
  return {
    sysAdmin: false,
    scopes: [
      { id: 1, name: 'Musterwerk', className: 'Organization', path: 'Musterwerk', canManage },
      { id: 2, name: 'Halle A', className: 'Building', path: 'Musterwerk / Halle A', canManage },
    ],
    ...over,
  }
}

function job(over: Partial<ExportJob> = {}): ExportJob {
  return { id: 'job-1', name: 'Musterwerk', state: 'running', scope: { id: 1, name: 'Musterwerk', path: 'Musterwerk' }, parts: ['metadata'], created: '2026-12-28T10:00:00+01:00', progress: { part: 'metadata', done: 1, total: 2 }, ...over }
}

function routes(answers: Record<string, unknown | ((p: string) => unknown)>) {
  return vi.fn(async (p: string) => {
    const path = p.split('?')[0]
    if (!(path in answers)) throw new Error('unexpected GET ' + p)
    const a = answers[path]
    if (a instanceof Error) throw a
    return typeof a === 'function' ? (a as (p: string) => unknown)(p) : a
  })
}

async function mountView(http: Partial<Record<'get' | 'post' | 'put' | 'delete' | 'getBlob', Fn>>, query: Record<string, string> = {}) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'demo' }
  Object.assign(auth.http, http)
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/admin/export', name: 'adminExport', component: Stub }, { path: '/:p(.*)*', name: 'other', component: Stub }] })
  await router.push({ path: '/admin/export', query })
  const w = mount(AdminExportView, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(w)
  await flushPromises()
  return { w, router }
}

const checked = (w: VueWrapper) =>
  w
    .findAll<HTMLInputElement>('.exp-part input[type="checkbox"]')
    .filter((c) => c.element.checked)
    .map((c) => c.element.id.replace('exp-part-', ''))

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  vi.useRealTimers()
})

describe('Export: parts and presets', () => {
  it('shows every part with its description; handover parts are locked for readers', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes(), '/web/exports': { jobs: [] } })
    const { w } = await mountView({ get })
    expect(w.find('[role="tablist"]').exists()).toBe(false)
    const items = w.findAll('.exp-part')
    expect(items).toHaveLength(PARTS.length)
    expect(items[0].text()).toContain('Rohwerte')
    expect(items[0].text()).toContain('Werte der Rohdatenreihen.')
    const jex = w.find<HTMLInputElement>('#exp-part-jex')
    expect(jex.element.disabled).toBe(true)
    expect(w.find('[data-part="jex"]').text()).toContain('Nur für Standortverwalter und Sys Admins.')
    expect(w.find<HTMLButtonElement>('[data-preset="handover"]').element.disabled).toBe(true)

    await w.find('[data-preset="data"]').trigger('click')
    expect(checked(w)).toEqual(['values-raw', 'values-clean', 'metadata'])
    expect(w.find('[data-preset="data"]').attributes('aria-pressed')).toBe('true')
    await w.find('#exp-part-values-raw').setValue(false)
    expect(checked(w)).toEqual(['values-clean', 'metadata'])
    expect(w.find('[data-preset="data"]').attributes('aria-pressed')).toBe('false')
  })

  it('"Übergabepaket" selects all parts for site managers and starts the job', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes({}, true), '/web/exports': { jobs: [] } })
    const post = vi.fn(async () => job({ state: 'queued', parts: PARTS.map((p) => p.id) }))
    const { w } = await mountView({ get, post })
    expect(w.findAll('[role="tab"]').map((x) => x.text())).toEqual(['Export', 'Geplante Exporte'])
    await w.find('[data-preset="handover"]').trigger('click')
    expect(checked(w)).toEqual(PARTS.map((p) => p.id))
    await w.find('form.exp-form').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledTimes(1)
    const [path, body] = post.mock.calls[0] as unknown as [string, Record<string, unknown>]
    expect(path).toBe('/web/exports')
    expect(body).toMatchObject({ scope: 1, parts: PARTS.map((p) => p.id), aggregation: 'NONE', xlsx: true, language: 'de' })
    /* the handover package hands over everything: whole period instead of dates */
    expect(body.allTime).toBe(true)
    expect(body.from).toBeUndefined()
    expect(w.find('[data-job="job-1"]').text()).toContain('Wartet')
  })

  it('does not start without a part', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes(), '/web/exports': { jobs: [] } })
    const post = vi.fn()
    const { w } = await mountView({ get, post })
    await w.find('form.exp-form').trigger('submit')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    expect(w.text()).toContain('Bitte wählen Sie mindestens einen Inhalt.')
  })

  it('preselects the handover package from the link of "Organisation löschen"', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes({ sysAdmin: true }), '/web/exports': { jobs: [] }, '/web/admin/purges': { records: [] } })
    const { w } = await mountView({ get }, { scope: '1', preset: 'handover' })
    expect(checked(w)).toEqual(PARTS.map((p) => p.id))
    expect(w.find<HTMLSelectElement>('#exp-scope').element.value).toBe('1')
  })
})

describe('Export: jobs', () => {
  it('polls while a job runs and stops when it is done', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    let answer: ExportJob[] = [job()]
    const listCalls = vi.fn(() => ({ jobs: answer }))
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes(), '/web/exports': listCalls })
    const { w } = await mountView({ get })
    expect(listCalls).toHaveBeenCalledTimes(1)
    expect(w.find('[data-job="job-1"]').text()).toContain('Läuft')
    expect(w.find('[data-job="job-1"]').text()).toContain('Stammdaten und Struktur – 50 %')

    await vi.advanceTimersByTimeAsync(POLL_MS)
    await flushPromises()
    expect(listCalls).toHaveBeenCalledTimes(2)

    answer = [job({ state: 'done', bytes: 2048, sha256: 'a'.repeat(64), fileName: 'Musterwerk.zip', progress: null })]
    await vi.advanceTimersByTimeAsync(POLL_MS)
    await flushPromises()
    expect(listCalls).toHaveBeenCalledTimes(3)
    const row = w.find('[data-job="job-1"]')
    expect(row.text()).toContain('Fertig')
    expect(row.text()).toContain('2 KB')
    expect(row.find('.exp-sha').attributes('title')).toBe('a'.repeat(64))
    expect(row.find('[data-action="download"]').exists()).toBe(true)

    await vi.advanceTimersByTimeAsync(POLL_MS * 3)
    await flushPromises()
    expect(listCalls).toHaveBeenCalledTimes(3)
  })

  it('stops polling when the page is left', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const listCalls = vi.fn(() => ({ jobs: [job()] }))
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes(), '/web/exports': listCalls })
    const { w } = await mountView({ get })
    w.unmount()
    mounted.pop()
    await vi.advanceTimersByTimeAsync(POLL_MS * 3)
    expect(listCalls).toHaveBeenCalledTimes(1)
  })

  it('shows "JOB_RUNNING" when another export of the user runs', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes(), '/web/exports': { jobs: [] } })
    const { HttpError } = await import('../src/api/http')
    const post = vi.fn(async () => {
      throw new HttpError(409, JSON.stringify({ code: 'JOB_RUNNING' }))
    })
    const { w } = await mountView({ get, post })
    await w.find('[data-preset="data"]').trigger('click')
    await w.find('form.exp-form').trigger('submit')
    await flushPromises()
    expect(w.find('[role="alert"]').text()).toContain('Es läuft bereits ein Export von Ihnen.')
  })
})

describe('Export: download by signed link', () => {
  const done = job({ state: 'done', bytes: 2048, sha256: 'a'.repeat(64), fileName: 'Musterwerk.zip', progress: null })

  it('requests a link and lets the browser download it, without a blob', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes(), '/web/exports': { jobs: [done] } })
    const url = '/JEWebService/v1/web/exports/job-1/file?t=7.1800000000.abc'
    const post = vi.fn(async () => ({ url, expiresAt: '2027-01-15T08:05:00Z' }))
    const getBlob = vi.fn(async () => new Blob())
    const clicked: HTMLAnchorElement[] = []
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      clicked.push(this)
    })
    const objectUrl = vi.fn(() => 'blob:x')
    const original = URL.createObjectURL
    URL.createObjectURL = objectUrl
    try {
      const { w } = await mountView({ get, post, getBlob })
      await w.find('[data-job="job-1"] [data-action="download"]').trigger('click')
      await flushPromises()
      expect(post).toHaveBeenCalledTimes(1)
      expect((post.mock.calls[0] as unknown[])[0]).toBe('/web/exports/job-1/link')
      expect(clicked).toHaveLength(1)
      expect(clicked[0].getAttribute('href')).toBe(url)
      expect(clicked[0].download).toBe('Musterwerk.zip')
      expect(clicked[0].isConnected).toBe(false)
      expect(getBlob).not.toHaveBeenCalled()
      expect(objectUrl).not.toHaveBeenCalled()
      expect(w.find('[data-job="job-1"] [data-action="download"]').attributes('disabled')).toBeUndefined()
    } finally {
      click.mockRestore()
      URL.createObjectURL = original
    }
  })

  it('shows the error of the link request in the row', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes(), '/web/exports': { jobs: [done] } })
    const { HttpError } = await import('../src/api/http')
    const post = vi.fn(async () => {
      throw new HttpError(410, JSON.stringify({ code: 'EXPIRED' }))
    })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    try {
      const { w } = await mountView({ get, post })
      await w.find('[data-job="job-1"] [data-action="download"]').trigger('click')
      await flushPromises()
      expect(click).not.toHaveBeenCalled()
      expect(w.find('[data-job="job-1"] [role="alert"]').text()).toContain('Das Paket ist abgelaufen und wurde gelöscht.')
    } finally {
      click.mockRestore()
    }
  })
})

describe('Geplante Exporte', () => {
  const stored: ExportSchedule = {
    id: 900, name: 'Monatsexport', parent: 1, enabled: true, scope: 1, parts: ['data'], period: 'LAST_MONTH', aggregation: 'DAY', xlsx: true, language: 'de', timeZone: 'Europe/Berlin',
    schedule: 'MONTHLY', time: '02:30', day: '1', target: 'SFTP', folder: null,
    sftp: { host: 'sftp.example.org', port: '22', user: 'export', directory: '/in', hostKey: null, hasPassword: true, hasKey: false },
    recipients: [], runAs: { id: 7, account: 'demo' }, runAsValid: true, lastRun: '2026-12-01T02:30:00+01:00', lastStatus: { state: 'done', bytes: 4096 }, nextRun: '2027-01-01T02:30:00+01:00', canWrite: true,
  }

  it('lists schedules and saves without ever sending the stored password back', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes({}, true), '/web/exports/schedules': { schedules: [stored] } })
    const put = vi.fn(async () => stored)
    const { w } = await mountView({ get, put }, { tab: 'schedules' })
    const row = w.find('[data-schedule="900"]')
    expect(row.text()).toContain('Monatlich am 1. um 02:30')
    expect(row.text()).toContain('SFTP: export@sftp.example.org:/in')
    expect(row.text()).toContain('Fertig')
    await row.find('[data-action="edit"]').trigger('click')
    await flushPromises()
    const dialog = w.find('[role="dialog"]')
    expect(dialog.exists()).toBe(true)
    expect(dialog.find('#exs-password').exists()).toBe(false)
    expect(dialog.text()).toContain('Gespeicherten Wert behalten')
    expect(dialog.find('#exs-target').exists()).toBe(false)
    await dialog.find('form').trigger('submit')
    await flushPromises()
    expect(put).toHaveBeenCalledTimes(1)
    const [path, body] = put.mock.calls[0] as unknown as [string, { sftp: Record<string, unknown>; parts: string[] }]
    expect(path).toBe('/web/exports/schedules/900')
    expect(body.sftp).toEqual({ host: 'sftp.example.org', port: '22', user: 'export', directory: '/in' })
    expect('password' in body.sftp).toBe(false)
    expect(body.parts).toEqual(['values-raw', 'values-clean', 'metadata'])
  })

  it('hides the folder target when the server has none', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes({}, true), '/web/exports/schedules': { schedules: [] } })
    const { w } = await mountView({ get }, { tab: 'schedules' })
    await w.find('[data-action="new-schedule"]').trigger('click')
    await flushPromises()
    const radios = w.findAll<HTMLInputElement>('input[name="exs-target"]').map((r) => r.element.value)
    expect(radios).toEqual(['SFTP', 'EMAIL'])
  })
})

describe('Organisation löschen', () => {
  const preview: PurgePreview = {
    organisation: { id: 1, name: 'Musterwerk', path: 'Musterwerk' },
    counts: { objects: 812, rows: 120, values: 350000, files: 3, fileBytes: 4096, notes: 4, alarmConfigurations: 2, corrections: 5, users: 2, groups: 3 },
    users: [
      { id: 501, account: 'emuster', name: 'Erika Muster', inside: true, exclusive: true, action: 'delete' },
      { id: 502, account: 'mmuster', name: 'Max Muster', inside: false, exclusive: false, action: 'keep' },
    ],
    groups: [{ id: 40, name: 'Musterwerk – Ansehen', inside: true, membersOutside: 1 }],
    blockers: [],
    latestHandover: null,
    confirmName: 'Musterwerk',
  }

  async function purgeView(post: Fn, previewAnswer: PurgePreview = preview) {
    const get = routes({
      '/web/exports/parts': CATALOG,
      '/web/exports/scopes': scopes({ sysAdmin: true }),
      '/web/admin/purges': { records: [{ id: '20261201-100000_9', organisation: { id: 9, name: 'Altkunde', path: 'Altkunde' }, time: '2026-12-01T10:00:00+01:00', by: { account: 'admin', name: 'Admin' }, sha256: 'b'.repeat(64) }] },
      '/web/admin/organisations/1/purge-preview': previewAnswer,
    })
    const r = await mountView({ get, post }, { tab: 'purge' })
    await r.w.find('#exp-purge-org').setValue('1')
    await flushPromises()
    return r
  }

  it('is a tab for Sys Admins only', async () => {
    const get = routes({ '/web/exports/parts': CATALOG, '/web/exports/scopes': scopes({}, true), '/web/exports': { jobs: [] } })
    const { w } = await mountView({ get }, { tab: 'purge' })
    expect(w.find('[data-tab="purge"]').exists()).toBe(false)
    expect(w.find('#exp-purge-org').exists()).toBe(false)
  })

  it('shows the preview and keeps the button disabled until the name matches and a reason is given', async () => {
    const post = vi.fn(async () => ({ record: { id: '20261228-120000_1', file: '20261228-120000_1.pdf', sha256: 'c'.repeat(64) }, counts: { objectsDeleted: 815 } }))
    const { w } = await purgeView(post)
    expect(w.text()).toContain('Achtung: Diese Aktion löscht die Organisation')
    expect(w.find('[data-count="objects"]').text()).toContain('812')
    expect(w.find('[data-list="users-deleted"]').text()).toContain('emuster')
    expect(w.find('[data-list="users-kept"]').text()).toContain('mmuster')
    expect(w.find('[data-handover="missing"]').exists()).toBe(true)
    expect(w.find('[data-record="20261201-100000_9"]').text()).toContain('Altkunde')

    const button = () => w.find<HTMLButtonElement>('[data-action="purge"]')
    expect(button().element.disabled).toBe(true)
    await w.find('#exp-purge-reason').setValue('Vertragsende')
    expect(button().element.disabled).toBe(true)
    await w.find('#exp-purge-confirm').setValue('musterwerk')
    expect(button().element.disabled).toBe(true)
    expect(w.text()).toContain('Der Name stimmt noch nicht überein')
    await w.find('#exp-purge-confirm').setValue('Musterwerk')
    expect(button().element.disabled).toBe(false)

    await w.find('form.exp-danger').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledTimes(1)
    expect(post.mock.calls[0]).toEqual(['/web/admin/organisations/1/purge', { confirmName: 'Musterwerk', reason: 'Vertragsende' }])
    expect(w.find('[data-result="purged"]').text()).toContain('„Musterwerk“ wurde gelöscht (815 Objekte)')
    expect(w.find('[data-action="record-pdf"]').exists()).toBe(true)
  })

  it('stays disabled with blockers', async () => {
    const post = vi.fn()
    const { w } = await purgeView(post, { ...preview, blockers: [{ code: 'SHARED_USER', id: 501, name: 'emuster', message: 'x' }] })
    expect(w.find('[data-blockers]').text()).toContain('Der Benutzer „emuster“ gehört auch zu Gruppen außerhalb')
    await w.find('#exp-purge-reason').setValue('Vertragsende')
    await w.find('#exp-purge-confirm').setValue('Musterwerk')
    expect(w.find<HTMLButtonElement>('[data-action="purge"]').element.disabled).toBe(true)
    await w.find('form.exp-danger').trigger('submit')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
  })

  it('links to the handover package of the organisation', async () => {
    const { w, router } = await purgeView(vi.fn())
    await w.find('[data-action="handover"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query).toEqual({ scope: '1', preset: 'handover' })
  })
})

describe('sidebar', () => {
  it('shows "Verwaltung → Export" to users who only read a site', async () => {
    const get = routes({ '/web/admin/scope': { sysAdmin: false, sites: [] }, '/web/analyses/directories': [] })
    Object.assign(useAuthStore().http, { get })
    useNavigationStore().data = { user: { id: 7, name: 'demo', sysAdmin: false }, sites: [{ id: 1, name: 'Musterwerk', className: 'Organization', parentId: null, analyses: [], dashboards: [] }], other: { analyses: [], dashboards: [] } } as unknown as Navigation
    const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/admin/export', name: 'adminExport', component: Stub }, { path: '/:p(.*)*', name: 'home', component: Stub }] })
    await router.push('/')
    const w = mount(SideNav, { props: { rail: false }, global: { plugins: [router, i18n] } })
    mounted.push(w)
    await flushPromises()
    const group = w.findAll('button.group-btn').find((b) => b.text().includes('Verwaltung'))!
    expect(group.exists()).toBe(true)
    await group.trigger('click')
    expect(w.findAll('#nav-group-admin a').map((a) => a.text())).toEqual(['Export'])
  })
})
