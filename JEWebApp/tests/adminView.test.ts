/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h, type Component } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AdminGroup, AdminScope, AdminUser, ApiKey, ObjectRights, SiteSharing } from '../src/api/admin'
import type { Navigation } from '../src/api/navigation'
import SideNav from '../src/components/nav/SideNav.vue'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { useNavigationStore } from '../src/stores/navigation'
import AdminApiKeysView from '../src/views/AdminApiKeysView.vue'
import AdminGroupsView from '../src/views/AdminGroupsView.vue'
import AdminRightsView from '../src/views/AdminRightsView.vue'
import AdminSharingView from '../src/views/AdminSharingView.vue'
import AdminUsersView from '../src/views/AdminUsersView.vue'
import { httpError } from './fixtures/edit'

/* E10.1 administration pages with a mocked API; neutral placeholder data. */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []
const SELF = 7

function scope(over: Partial<AdminScope> = {}): AdminScope {
  return {
    sysAdmin: false,
    sites: [{ id: 1, name: 'Musterwerk', className: 'Organization', groupDirectory: { id: 20, name: 'Gruppen' }, userDirectory: { id: 30, name: 'Benutzer' }, canManage: true }],
    ...over,
  }
}

function user(over: Partial<AdminUser> = {}): AdminUser {
  return {
    id: 501,
    account: 'emuster',
    firstName: 'Erika',
    lastName: 'Muster',
    email: 'erika.muster@example.com',
    enabled: true,
    sysAdmin: false,
    mfa: true,
    directory: { id: 30, name: 'Benutzer', site: { id: 1, name: 'Musterwerk' } },
    groups: [
      { id: 40, name: 'Musterwerk – Bearbeiten', rights: ['READ', 'WRITE'] },
      { id: 41, name: 'Zentrale – Ansehen', rights: ['READ'] },
    ],
    canWrite: true,
    version: 'v1',
    ...over,
  }
}

function group(over: Partial<AdminGroup> = {}): AdminGroup {
  return { id: 40, name: 'Musterwerk – Bearbeiten', site: { id: 1, name: 'Musterwerk' }, path: 'Musterwerk › Gruppen', members: 2, canWrite: true, canDelete: true, version: 'g1', ...over }
}

const groups = () => [group(), group({ id: 41, name: 'Zentrale – Ansehen', site: null, canWrite: false, canDelete: false }), group({ id: 42, name: 'Musterwerk – Ansehen', members: 0 })]

function api(routes: Record<string, unknown>, fallback?: (p: string) => unknown) {
  return vi.fn(async (p: string) => {
    for (const [prefix, answer] of Object.entries(routes)) {
      if (p === prefix || p.startsWith(prefix + '?')) {
        if (answer instanceof Error) throw answer
        return typeof answer === 'function' ? (answer as (p: string) => unknown)(p) : answer
      }
    }
    if (fallback) return fallback(p)
    throw new Error('unexpected GET ' + p)
  })
}

async function mountView(component: Component, http: Partial<Record<'get' | 'post' | 'put' | 'delete', Fn>>) {
  const auth = useAuthStore()
  auth.user = { id: SELF, name: 'admin' }
  Object.assign(auth.http, http)
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', name: 'home', component: Stub }, { path: '/:p(.*)', name: 'other', component: Stub }] })
  await router.push('/')
  const wrapper = mount(component, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

function field(w: VueWrapper, label: string) {
  const l = w.findAll('[role="dialog"] label').find((x) => x.text().replace(/\s*\*$/, '').trim() === label)
  if (!l) throw new Error('no field ' + label)
  return w.find<HTMLInputElement>('#' + l.attributes('for'))
}

const dialog = (w: VueWrapper) => w.find('[role="dialog"]')
const button = (w: VueWrapper, text: string, root = 'body') =>
  w.findAll(root === 'dialog' ? '[role="dialog"] button' : 'button').find((b) => b.text().trim() === text)

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
})

describe('navigation group "Verwaltung"', () => {
  async function side(scopeAnswer: unknown) {
    const get = api({ '/web/admin/scope': scopeAnswer, '/web/analyses/directories': [] })
    const auth = useAuthStore()
    Object.assign(auth.http, { get })
    const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/:p(.*)*', name: 'home', component: Stub }, ...['adminUsers', 'adminGroups', 'adminSharing', 'adminRights', 'adminRightsMatrix', 'adminObjects', 'adminDataSources', 'adminImport', 'adminServices', 'adminCo2', 'adminApiKeys', 'dashboard'].map((n) => ({ path: '/' + n, name: n, component: Stub }))] })
    await router.push('/')
    const w = mount(SideNav, { props: { rail: false }, global: { plugins: [router, i18n] } })
    mounted.push(w)
    await flushPromises()
    return w
  }

  it('is shown for site managers without API keys', async () => {
    const w = await side(scope())
    const btn = w.findAll('button.group-btn').find((b) => b.text().includes('Verwaltung'))!
    expect(btn.exists()).toBe(true)
    await btn.trigger('click')
    const items = w.findAll('#nav-group-admin a').map((a) => a.text())
    expect(items).toEqual(['Benutzer', 'Gruppen', 'Freigaben', 'Wer darf was?', 'Rechteübersicht', 'Objekte', 'Datenquellen', 'CSV-Import', 'Dienste', 'CO₂-Faktoren'])
  })

  it('offers API keys to Sys Admins', async () => {
    const w = await side(scope({ sysAdmin: true }))
    expect(w.findAll('#nav-group-admin a').map((a) => a.text())).toContain('API-Schlüssel')
  })

  it('is hidden without managed sites and on 403', async () => {
    let w = await side(scope({ sites: [{ ...scope().sites[0], canManage: false }] }))
    expect(w.find('#nav-group-admin').exists()).toBe(false)
    w.unmount()
    mounted.pop()
    setActivePinia(createPinia())
    w = await side(httpError(403))
    expect(w.find('#nav-group-admin').exists()).toBe(false)
  })
})

describe('Benutzer', () => {
  it('lists the users and saves changed memberships', async () => {
    const saved = user({ version: 'v2', groups: [{ id: 40, name: 'Musterwerk – Bearbeiten', rights: ['READ', 'WRITE', 'DELETE'] }, { id: 41, name: 'Zentrale – Ansehen', rights: ['READ'] }] })
    const get = api({ '/web/admin/scope': scope(), '/web/admin/users': [user(), user({ id: 502, account: 'mmuster', firstName: 'Max', mfa: false, groups: [] })], '/web/admin/groups': groups() })
    const put = vi.fn(async () => saved)
    const w = await mountView(AdminUsersView, { get, put })
    const rows = w.findAll('tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0].text()).toContain('erika.muster@example.com')
    expect(rows[0].text()).toContain('Musterwerk – Bearbeiten, Zentrale – Ansehen')

    await rows[0].find('button').trigger('click')
    await flushPromises()
    expect(dialog(w).text()).toContain('Benutzer „Erika Muster“')
    /* not a Sys Admin: no Sys Admin checkbox */
    expect(w.findAll('[role="dialog"] label').some((l) => l.text() === 'Sys Admin')).toBe(false)
    /* group 41 is not writable: read-only */
    const boxes41 = w.findAll('[role="dialog"] input[aria-label$="Zentrale – Ansehen"]')
    expect(boxes41.every((b) => (b.element as HTMLInputElement).disabled)).toBe(true)
    await w.find('[role="dialog"] input[aria-label="Löschen – Musterwerk – Bearbeiten"]').setValue(true)
    await button(w, 'Speichern', 'dialog')!.trigger('click')
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/users/501/groups', {
      version: 'v1',
      groups: [
        { id: 40, rights: ['READ', 'WRITE', 'DELETE'] },
        { id: 41, rights: ['READ'] },
      ],
    })
    expect(dialog(w).text()).toContain('wurde gespeichert')
  })

  it('shows the GRANT refusal and a version conflict', async () => {
    const get = api({ '/web/admin/scope': scope(), '/web/admin/users': [user()], '/web/admin/groups': groups() })
    const put = vi.fn(async () => {
      throw httpError(403, { error: 'GRANT' })
    })
    const w = await mountView(AdminUsersView, { get, put })
    await w.find('tbody tr button').trigger('click')
    await flushPromises()
    await w.find('[role="dialog"] input[aria-label="Löschen – Musterwerk – Bearbeiten"]').setValue(true)
    await button(w, 'Speichern', 'dialog')!.trigger('click')
    await flushPromises()
    expect(w.find('[role="dialog"] [role="alert"]').text()).toBe('Sie können nur Rechte vergeben, die Sie in dieser Gruppe selbst haben.')

    put.mockImplementationOnce(async () => {
      throw httpError(409, user({ version: 'v9', lastName: 'Beispiel' }))
    })
    await field(w, 'Vorname').setValue('Eri')
    await button(w, 'Speichern', 'dialog')!.trigger('click')
    await flushPromises()
    expect(w.find('[role="dialog"] [role="alert"]').text()).toContain('inzwischen geändert')
    expect(field(w, 'Nachname').element.value).toBe('Beispiel')
    expect(field(w, 'Vorname').element.value).toBe('Erika')
  })

  it('creates a user, reports an existing account and clears the passwords', async () => {
    const get = api({ '/web/admin/scope': scope(), '/web/admin/users': [], '/web/admin/groups': [] })
    const post = vi.fn(async () => {
      throw httpError(409, { error: 'ACCOUNT_EXISTS' })
    })
    const w = await mountView(AdminUsersView, { get, post })
    await button(w, 'Neuer Benutzer')!.trigger('click')
    await flushPromises()
    await field(w, 'Benutzername').setValue('emuster')
    await field(w, 'Passwort').setValue('kurz')
    await field(w, 'Passwort wiederholen').setValue('kurz')
    await button(w, 'Anlegen', 'dialog')!.trigger('click')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    expect(dialog(w).text()).toContain('mindestens 8 Zeichen')
    expect(field(w, 'Passwort').element.value).toBe('')

    await field(w, 'Passwort').setValue('geheim123')
    await field(w, 'Passwort wiederholen').setValue('geheim123')
    await button(w, 'Anlegen', 'dialog')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/users', { directory: 30, account: 'emuster', firstName: '', lastName: '', email: '', enabled: true, password: 'geheim123' })
    expect(dialog(w).text()).toContain('Diesen Benutzernamen gibt es bereits.')
    expect(field(w, 'Passwort').element.value).toBe('')
    expect(field(w, 'Passwort wiederholen').element.value).toBe('')
  })

  it('offers Sys Admin and 2FA reset to Sys Admins, never for oneself', async () => {
    const get = api({ '/web/admin/scope': scope({ sysAdmin: true }), '/web/admin/users': [user(), user({ id: SELF, account: 'admin', firstName: null, lastName: null })], '/web/admin/groups': groups() })
    const post = vi.fn(async () => undefined)
    const w = await mountView(AdminUsersView, { get, post })
    const rowOf = (account: string) => w.findAll('tbody tr').find((r) => r.find('th').text() === account)!
    await rowOf('admin').find('button').trigger('click')
    await flushPromises()
    expect(w.findAll('[role="dialog"] label').some((l) => l.text() === 'Sys Admin')).toBe(false)
    expect(dialog(w).text()).toContain('Ihr eigenes Konto')
    await button(w, 'Schließen', 'dialog')!.trigger('click')
    await flushPromises()

    await rowOf('emuster').find('button').trigger('click')
    await flushPromises()
    expect(w.findAll('[role="dialog"] label').some((l) => l.text() === 'Sys Admin')).toBe(true)
    await button(w, 'Passwort setzen', 'dialog')!.trigger('click')
    await field(w, 'Neues Passwort').setValue('geheim123')
    await field(w, 'Passwort wiederholen').setValue('geheim123')
    const set = w.findAll('[role="dialog"] .adm-subform button').find((b) => b.text() === 'Passwort setzen')!
    await set.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/users/501/password', { password: 'geheim123' })
    expect(dialog(w).text()).toContain('Das Passwort wurde gesetzt.')

    await button(w, '2FA zurücksetzen', 'dialog')!.trigger('click')
    await flushPromises()
    const confirm = w.findAll('[role="dialog"]').at(-1)!
    await confirm.findAll('button').find((b) => b.text() === '2FA zurücksetzen')!.trigger('click')
    await flushPromises()
    expect((post.mock.calls.at(-1) as unknown[] | undefined)?.[0]).toBe('/web/admin/users/501/mfa-reset')
    expect(dialog(w).text()).toContain('wurde zurückgesetzt')
  })
})

describe('Gruppen', () => {
  it('lists the groups and allows deleting only without members', async () => {
    const get = api({
      '/web/admin/scope': scope(),
      '/web/admin/groups': groups(),
      '/web/admin/groups/40/members': [{ user: { id: 501, account: 'emuster', name: 'Erika Muster' }, rights: ['READ', 'WRITE'] }],
      '/web/admin/groups/42/members': [],
      '/web/admin/users': [user(), user({ id: 502, account: 'mmuster', firstName: 'Max', groups: [] })],
    })
    const put = vi.fn(async () => ({}))
    const del = vi.fn(async () => undefined)
    const w = await mountView(AdminGroupsView, { get, put, delete: del })
    expect(w.findAll('tbody tr')).toHaveLength(3)

    const open = async (name: string) => {
      await w.findAll('tbody tr').find((r) => r.find('th').text() === name)!.find('button').trigger('click')
      await flushPromises()
    }
    await open('Musterwerk – Bearbeiten')
    expect((button(w, 'Gruppe löschen', 'dialog')!.element as HTMLButtonElement).disabled).toBe(true)
    /* add a member and save */
    await w.find('[role="dialog"] .adm-add select').setValue('502')
    await button(w, 'Benutzer hinzufügen', 'dialog')!.trigger('click')
    await button(w, 'Speichern', 'dialog')!.trigger('click')
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/groups/40/members', {
      version: 'g1',
      members: [
        { user: 501, rights: ['READ', 'WRITE'] },
        { user: 502, rights: ['READ'] },
      ],
    })
    await button(w, 'Schließen', 'dialog')!.trigger('click')
    await flushPromises()

    await open('Musterwerk – Ansehen')
    const delBtn = button(w, 'Gruppe löschen', 'dialog')!
    expect((delBtn.element as HTMLButtonElement).disabled).toBe(false)
    await delBtn.trigger('click')
    await flushPromises()
    const confirm = w.findAll('[role="dialog"]').at(-1)!
    await confirm.findAll('button').find((b) => b.text() === 'Gruppe löschen')!.trigger('click')
    await flushPromises()
    expect(del).toHaveBeenCalledWith('/web/admin/groups/42')
    expect(w.text()).toContain('in den Papierkorb verschoben')
  })
})

describe('Freigaben', () => {
  it('previews and applies the changed presets', async () => {
    const sharing: SiteSharing = {
      groups: { VIEW: { id: 42, name: 'Musterwerk – Ansehen' }, EDIT: null, MANAGE: null },
      users: [{ id: 501, account: 'emuster', name: 'Erika Muster', preset: 'VIEW' }],
    }
    const get = api({ '/web/admin/scope': scope(), '/web/admin/sites/1/sharing': sharing, '/web/admin/users': [user()] })
    const post = vi.fn(async (p: string) =>
      p.endsWith('/preview')
        ? { actions: [{ type: 'CREATE_OBJECT', name: 'Musterwerk – Bearbeiten', className: 'Group', parent: { id: 20, name: 'Gruppen' } }, { type: 'ADD_RELATIONSHIP', text: 'emuster wird Mitglied von „Musterwerk – Bearbeiten“' }], warnings: ['Hinweis'] }
        : { done: 1, failed: [{ text: 'emuster → Musterwerk – Bearbeiten', error: 'keine Berechtigung' }] },
    )
    const w = await mountView(AdminSharingView, { get, post })
    /* one managed site: chosen at once */
    expect(w.findAll('tbody tr')).toHaveLength(1)
    expect((button(w, 'Übernehmen')!.element as HTMLButtonElement).disabled).toBe(true)
    await w.find('tbody select').setValue('EDIT')
    await button(w, 'Vorschau')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/sites/1/sharing/preview', { assignments: { '501': 'EDIT' }, includeSubtree: false })
    expect(w.find('.adm-plan').text()).toContain('Anlegen: „Musterwerk – Bearbeiten“ (Group) unter „Gruppen“')
    expect(w.find('.adm-plan').text()).toContain('Hinweis')
    await button(w, 'Übernehmen')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith('/web/admin/sites/1/sharing/apply', { assignments: { '501': 'EDIT' }, includeSubtree: false })
    expect(w.text()).toContain('1 Änderung ausgeführt · 1 fehlgeschlagen')
    expect(w.text()).toContain('keine Berechtigung')
  })

  it('checks an unchanged site for missing owners', async () => {
    const sharing: SiteSharing = {
      groups: { VIEW: null, EDIT: null, MANAGE: { id: 43, name: 'Musterwerk – Verwalten' } },
      users: [{ id: 501, account: 'emuster', name: 'Erika Muster', preset: 'MANAGE' }],
    }
    const get = api({ '/web/admin/scope': scope(), '/web/admin/sites/1/sharing': sharing, '/web/admin/users': [user()] })
    const post = vi.fn(async () => ({ actions: [{ type: 'ADD_RELATIONSHIP', text: 'Administration gehört „Musterwerk – Verwalten“' }], warnings: [] }))
    const w = await mountView(AdminSharingView, { get, post })
    expect((button(w, 'Vorschau')!.element as HTMLButtonElement).disabled).toBe(false)
    await button(w, 'Vorschau')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/sites/1/sharing/preview', { assignments: {}, includeSubtree: false })
    expect(w.find('.adm-plan li').exists()).toBe(true)
    expect((button(w, 'Übernehmen')!.element as HTMLButtonElement).disabled).toBe(false)
  })
})

describe('API-Schlüssel', () => {
  const key: ApiKey = { id: 'k1', userId: 501, userName: 'emuster', name: 'Export', created: Date.UTC(2026, 9, 1), createdBy: SELF, expires: null, lastUsed: null, revoked: false }

  it('creates a key and shows it once', async () => {
    const get = api({ '/web/admin/scope': scope({ sysAdmin: true }), '/web/admin/apikeys': [key], '/web/admin/users': [user()] })
    const post = vi.fn(async () => ({ ...key, id: 'k2', name: 'Import', key: 'jevis_beispiel_123' }))
    const w = await mountView(AdminApiKeysView, { get, post })
    expect(w.find('tbody').text()).toContain('Export')
    await button(w, 'Neuer API-Schlüssel')!.trigger('click')
    await flushPromises()
    await button(w, 'Erzeugen', 'dialog')!.trigger('click')
    expect(dialog(w).text()).toContain('Bitte wählen Sie einen Benutzer.')
    await w.find('#adm-key-user').setValue('501')
    await w.find('#adm-key-name').setValue('Import')
    await button(w, 'Erzeugen', 'dialog')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/apikeys', { userId: 501, name: 'Import', expires: null })
    expect(w.find('.adm-key-text').text()).toBe('jevis_beispiel_123')
    await button(w, 'Schließen', 'dialog')!.trigger('click')
    await flushPromises()
    expect(w.text()).not.toContain('jevis_beispiel_123')
  })

  it('is refused for site managers', async () => {
    const get = api({ '/web/admin/scope': scope() })
    const w = await mountView(AdminApiKeysView, { get })
    expect(w.text()).toContain('nur Sys Admins')
    expect(get).not.toHaveBeenCalledWith('/web/admin/apikeys')
  })
})

describe('Freigaben mit Bereichen', () => {
  const areas = (over: Record<string, string> = {}) => ({ ISO: 'NONE', OPERATIONS: 'NONE', DATA: 'NONE', ANALYSIS: 'NONE', CONFIG: 'NONE', FINANCE: 'NONE', ...over }) as never
  const sharing = (): SiteSharing => ({
    groups: { VIEW: null, EDIT: null, MANAGE: { id: 43, name: 'Musterwerk – Verwalten' } },
    usesAreas: true,
    areas: [
      { key: 'DATA', name: 'Daten', group: { id: 60, name: 'Musterwerk – Daten' }, directories: [{ id: 70, name: 'Messwerte', className: 'Data Directory' }] },
      { key: 'ANALYSIS', name: 'Auswertungen', group: null, directories: [] },
    ],
    access: { id: 61, name: 'Musterwerk – Zugang' },
    users: [{ id: 501, account: 'emuster', name: 'Erika Muster', preset: 'CUSTOM', areas: areas({ DATA: 'EDIT' }), implied: [], manage: false }],
  })
  const cell = (w: VueWrapper, area: string) => w.find(`tbody tr[data-id="501"] td[data-area="${area}"]`)

  it('sets levels per area, shows the implied view and sends only the changes', async () => {
    const get = api({ '/web/admin/scope': scope(), '/web/admin/sites/1/sharing': sharing(), '/web/admin/users': [user(), user({ id: 502, account: 'demo-user', firstName: null, lastName: null })] })
    const post = vi.fn(async (p: string) => (p.endsWith('/preview') ? { actions: [{ type: 'ADD_RELATIONSHIP', category: 'AREA_MEMBERSHIP', from: { id: 501, name: 'emuster' }, to: { id: 62, name: 'Musterwerk – Auswertungen' }, relType: 101 }], warnings: [] } : { done: 1, failed: [] }))
    const w = await mountView(AdminSharingView, { get, post })
    expect(w.text()).toContain('in Bereiche gegliedert')
    expect(w.find('.adm-area-groups').text()).toContain('Daten: Musterwerk – Daten')
    expect(w.find('.adm-area-groups').text()).toContain('Ordner: Messwerte')
    expect(w.find('.adm-area-groups').text()).toContain('Zugang: Musterwerk – Zugang')
    expect(w.findAll('thead th').map((th) => th.text())).toEqual(['Benutzer', 'ISO 50001', 'Betrieb', 'Daten', 'Auswertungen', 'Konfiguration', 'Finanzen', 'Verwalten', 'Schnellauswahl'])
    expect(cell(w, 'DATA').find('select').attributes('aria-label')).toBe('Daten für emuster')
    expect(cell(w, 'DATA').find('select').element.value).toBe('EDIT')
    expect(w.find('tr.adm-changed').exists()).toBe(false)

    /* "Daten" back to none, "Auswertungen" view: the data view is included (live) */
    await cell(w, 'DATA').find('select').setValue('NONE')
    expect(cell(w, 'DATA').find('.adm-implied').exists()).toBe(false)
    await cell(w, 'ANALYSIS').find('select').setValue('VIEW')
    expect(cell(w, 'DATA').find('.adm-implied').text()).toBe('inbegriffen')
    expect(cell(w, 'DATA').classes()).toContain('is-implied')
    expect(cell(w, 'ANALYSIS').classes()).toContain('adm-cell-changed')
    expect(w.find('tr.adm-changed').exists()).toBe(true)

    await button(w, 'Vorschau')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/sites/1/sharing/preview', { assignments: { '501': { areas: { DATA: 'NONE', ANALYSIS: 'VIEW' } } }, includeSubtree: false })
    expect(w.find('.adm-plan').text()).toContain('„emuster“ erhält in „Musterwerk – Auswertungen“: Lesen')

    /* a change after the preview makes it stale */
    await w.find('tbody tr[data-id="501"] input[type="checkbox"]').setValue(true)
    expect(w.find('.adm-plan').exists()).toBe(false)
    expect((button(w, 'Übernehmen')!.element as HTMLButtonElement).disabled).toBe(true)
    await button(w, 'Vorschau')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith('/web/admin/sites/1/sharing/preview', { assignments: { '501': { manage: true, areas: { DATA: 'NONE', ANALYSIS: 'VIEW' } } }, includeSubtree: false })
    await button(w, 'Übernehmen')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith('/web/admin/sites/1/sharing/apply', { assignments: { '501': { manage: true, areas: { DATA: 'NONE', ANALYSIS: 'VIEW' } } }, includeSubtree: false })
    expect(w.text()).toContain('1 Änderung ausgeführt')
  })

  it('offers row shortcuts and adds users with view on all areas', async () => {
    const get = api({ '/web/admin/scope': scope(), '/web/admin/sites/1/sharing': sharing(), '/web/admin/users': [user(), user({ id: 502, account: 'demo-user', firstName: null, lastName: null })] })
    const post = vi.fn(async () => ({ actions: [], warnings: [] }))
    const w = await mountView(AdminSharingView, { get, post })
    await w.find('select[aria-label="Schnellauswahl für emuster"]').setValue('EDIT')
    expect(w.findAll('tbody tr[data-id=\"501\"] td[data-area] select').map((x) => (x.element as HTMLSelectElement).value)).toEqual(['EDIT', 'EDIT', 'EDIT', 'EDIT', 'EDIT', 'EDIT'])
    await w.find('select[aria-label="Schnellauswahl für emuster"]').setValue('NONE')
    expect(w.findAll('tbody tr[data-id=\"501\"] td[data-area] select').map((x) => (x.element as HTMLSelectElement).value)).toEqual(['NONE', 'NONE', 'NONE', 'NONE', 'NONE', 'NONE'])
    await w.find('#adm-sharing-add').setValue('502')
    await button(w, 'Benutzer hinzufügen')!.trigger('click')
    expect(w.findAll('tbody tr[data-id=\"502\"] td[data-area] select').map((x) => (x.element as HTMLSelectElement).value)).toEqual(['VIEW', 'VIEW', 'VIEW', 'VIEW', 'VIEW', 'VIEW'])
    await button(w, 'Vorschau')!.trigger('click')
    await flushPromises()
    const all = (level: string) => ({ ISO: level, OPERATIONS: level, DATA: level, ANALYSIS: level, CONFIG: level, FINANCE: level })
    expect(post).toHaveBeenCalledWith('/web/admin/sites/1/sharing/preview', { assignments: { '501': { areas: { DATA: 'NONE' } }, '502': { areas: all('VIEW') } }, includeSubtree: false })
  })

  it('converts a site with presets to areas after a preview', async () => {
    const old: SiteSharing = {
      groups: { VIEW: { id: 42, name: 'Musterwerk – Ansehen' }, EDIT: null, MANAGE: null },
      usesAreas: false,
      areas: [],
      access: null,
      users: [{ id: 501, account: 'emuster', name: 'Erika Muster', preset: 'VIEW', areas: areas(), implied: [], manage: false }],
    }
    let converted = false
    const get = api({ '/web/admin/scope': scope(), '/web/admin/sites/1/sharing': () => (converted ? sharing() : old), '/web/admin/users': [user()] })
    const post = vi.fn(async (p: string) => {
      if (p.endsWith('/convert/apply')) {
        converted = true
        return { done: 3, failed: [] }
      }
      return { actions: [{ type: 'REMOVE_RELATIONSHIP', category: 'LEGACY', from: { id: 501, name: 'emuster' }, to: { id: 42, name: 'Musterwerk – Ansehen' }, relType: 101 }], warnings: [] }
    })
    const w = await mountView(AdminSharingView, { get, post })
    /* presets as before, plus the conversion */
    expect(w.find('tbody select').attributes('aria-label')).toBe('Neuer Zugriff für emuster')
    expect(w.find('#adm-convert-title').text()).toBe('In Bereiche umstellen')
    expect((button(w, 'Umstellen')!.element as HTMLButtonElement).disabled).toBe(true)
    await button(w, 'Vorschau der Umstellung')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/sites/1/sharing/convert/preview', { includeSubtree: false })
    expect(w.find('.adm-convert').text()).toContain('„emuster“ verlässt „Musterwerk – Ansehen“ (Lesen) – ersetzt durch Bereiche')
    await button(w, 'Umstellen')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith('/web/admin/sites/1/sharing/convert/apply', { includeSubtree: false })
    expect(w.text()).toContain('3 Änderungen ausgeführt')
    /* now with areas */
    expect(w.find('.adm-convert').exists()).toBe(false)
    expect(w.find('.adm-area-table').exists()).toBe(true)
  })

  it('opens the area table for a site with presets, prefilled as the conversion', async () => {
    const old: SiteSharing = {
      groups: { VIEW: null, EDIT: { id: 44, name: 'Musterwerk – Bearbeiten' }, MANAGE: null },
      usesAreas: false,
      users: [{ id: 501, account: 'emuster', name: 'Erika Muster', preset: 'EDIT', areas: areas(), implied: [], manage: false }],
    }
    const get = api({ '/web/admin/scope': scope(), '/web/admin/sites/1/sharing': old, '/web/admin/users': [user()] })
    const post = vi.fn(async () => ({ actions: [], warnings: [] }))
    const w = await mountView(AdminSharingView, { get, post })
    await button(w, 'Bereiche selbst festlegen')!.trigger('click')
    expect(w.text()).toContain('nutzt noch Vorlagen')
    expect(w.findAll('tbody tr[data-id=\"501\"] td[data-area] select').map((x) => (x.element as HTMLSelectElement).value)).toEqual(['EDIT', 'EDIT', 'EDIT', 'EDIT', 'EDIT', 'EDIT'])
    await cell(w, 'FINANCE').find('select').setValue('NONE')
    await button(w, 'Vorschau')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/sites/1/sharing/preview', {
      assignments: { '501': { areas: { ISO: 'EDIT', OPERATIONS: 'EDIT', DATA: 'EDIT', ANALYSIS: 'EDIT', CONFIG: 'EDIT' } } },
      includeSubtree: false,
    })
    await button(w, 'Zurück zu den Vorlagen')!.trigger('click')
    expect(w.find('.adm-area-table').exists()).toBe(false)
  })
})

describe('Wer darf was? with areas', () => {
  it('names the area of the granting groups', async () => {
    const rights: ObjectRights = {
      objectId: 70,
      objectName: 'Messwerte',
      jevisClass: 'Data Directory',
      publicObject: false,
      complete: true,
      ownerGroups: [{ id: 60, name: 'Musterwerk – Daten' }],
      users: [
        {
          userId: 501,
          userName: 'emuster',
          sysAdmin: false,
          enabled: true,
          publicObject: false,
          ownObject: false,
          read: true,
          write: false,
          create: false,
          delete: false,
          execute: false,
          readSources: [{ groupId: 61, groupName: 'Musterwerk – Zugang', roles: [] }, { groupId: 60, groupName: 'Musterwerk – Daten', roles: [] }],
          writeSources: [],
          createSources: [],
          deleteSources: [],
          executeSources: [],
        },
      ],
    }
    const get = api({ '/web/admin/scope': scope(), '/web/admin/users': [user()], '/web/admin/groups': [], '/web/admin/rights': rights })
    const w = await mountView(AdminRightsView, { get })
    await w.find('#adm-rights-id').setValue('70')
    await w.find('form').trigger('submit')
    await flushPromises()
    expect(w.text()).toContain('Eigentümergruppen: Musterwerk – Daten (Bereich Daten)')
    expect(w.find('.adm-reason').text()).toContain('Musterwerk – Zugang (Zugang zum Standort); Musterwerk – Daten (Bereich Daten)')
  })
})

describe('sidebar: overdue readouts', () => {
  async function side(scopeAnswer: unknown, nav: Partial<Navigation>) {
    const get = api({ '/web/admin/scope': scopeAnswer, '/web/analyses/directories': [] })
    const auth = useAuthStore()
    Object.assign(auth.http, { get })
    useNavigationStore().data = { user: { id: SELF, name: 'demo-user', sysAdmin: false }, sites: [], other: { analyses: [], dashboards: [] }, ...nav }
    const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/:p(.*)*', name: 'home', component: Stub }, ...['adminUsers', 'adminGroups', 'adminSharing', 'adminRights', 'adminRightsMatrix', 'adminObjects', 'adminDataSources', 'adminImport', 'adminServices', 'adminCo2', 'adminApiKeys', 'dashboard'].map((n) => ({ path: '/' + n, name: n, component: Stub }))] })
    await router.push('/')
    const w = mount(SideNav, { props: { rail: false }, global: { plugins: [router, i18n] } })
    mounted.push(w)
    await flushPromises()
    return w
  }

  it('gives users with readouts through their areas an own entry with a blinking badge', async () => {
    const w = await side(scope({ sites: [] }), { admin: { readouts: true }, modules: { readouts: 9, readoutsOpen: 2 } })
    expect(w.find('#nav-group-admin').exists()).toBe(false)
    const link = w.findAll('a').find((a) => a.attributes('href') === '/adminDataSources')!
    expect(link.text()).toContain('Datenquellen')
    const badge = link.find('.module-count')
    expect(badge.classes()).toEqual(expect.arrayContaining(['is-alert', 'is-blink']))
    expect(badge.text()).toContain('2 überfällige Auslesungen')
  })

  it('shows no badge without overdue readouts and nothing without readouts', async () => {
    let w = await side(scope({ sites: [] }), { admin: { readouts: true }, modules: { readouts: 9, readoutsOpen: 0 } })
    const link = w.findAll('a').find((a) => a.attributes('href') === '/adminDataSources')!
    expect(link.find('.module-count').exists()).toBe(false)
    w.unmount()
    mounted.pop()
    setActivePinia(createPinia())
    w = await side(scope({ sites: [] }), { admin: { readouts: false } })
    expect(w.findAll('a').some((a) => a.attributes('href') === '/adminDataSources')).toBe(false)
  })

  it('puts the badge at "Verwaltung → Datenquellen" for site managers', async () => {
    const w = await side(scope(), { admin: { readouts: true }, modules: { readoutsOpen: 4 } })
    const btn = w.findAll('button.group-btn').find((b) => b.text().includes('Verwaltung'))!
    expect(btn.find('.module-count.is-blink').text()).toContain('4')
    await btn.trigger('click')
    const item = w.findAll('#nav-group-admin a').find((a) => a.text().includes('Datenquellen'))!
    expect(item.find('.module-count.is-blink').text()).toContain('4 überfällige Auslesungen')
    expect(w.findAll('.nav-list > li > a').some((a) => a.attributes('href') === '/adminDataSources')).toBe(false)
  })
})
