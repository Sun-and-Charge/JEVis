/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ObjectDetail, TreeNode } from '../src/api/objects'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { clearClassIcons } from '../src/admin/classIcons'
import AdminObjectsView from '../src/views/AdminObjectsView.vue'

/* E10.2 "Verwaltung → Objekte" with a mocked API; neutral placeholder data. */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []

function node(id: number, over: Partial<TreeNode> = {}): TreeNode {
  return { id, name: 'Objekt ' + id, jevisClass: 'Folder', classLabel: 'Ordner', isDirectory: true, hasChildren: false, canWrite: true, canCreate: true, canDelete: true, ...over }
}

const ROOT = node(1, { name: 'Musterwerk', jevisClass: 'Organization', classLabel: 'Organisation', hasChildren: true })
const METER = node(10, { name: 'Zähler 1', jevisClass: 'Data', classLabel: 'Daten', isDirectory: false })
const FOLDER = node(11, { name: 'Zähler', hasChildren: false })

function detail(over: Partial<ObjectDetail> = {}, rights: Partial<TreeNode> = {}): ObjectDetail {
  return {
    object: { ...METER, ...rights, parent: { id: 1, name: 'Musterwerk' }, localNames: { de: 'Zähler 1' } },
    attributes: [
      { name: 'Value', label: 'Wert', editor: 'number', value: 12.5, ts: '2026-11-01T00:00:00Z', sampleCount: 3, displayUnit: 'kWh', version: 'f-value' },
      { name: 'Password', label: 'Passwort', editor: 'passwordHash', value: null, isSet: true, version: 'f-pw' },
      { name: 'Period', label: 'Periode', editor: 'period', value: 'PT15M' },
    ],
    version: 'v1',
    canWrite: rights.canWrite ?? true,
    canDelete: rights.canDelete ?? true,
    canCreate: rights.canCreate ?? true,
    ...over,
  }
}

function getMock(extra: Record<string, unknown> = {}, rights: Partial<TreeNode> = {}) {
  return vi.fn(async (p: string) => {
    if (p in extra) {
      const answer = extra[p]
      if (answer instanceof Error) throw answer
      return typeof answer === 'function' ? (answer as () => unknown)() : answer
    }
    if (p === '/web/admin/scope') return { sysAdmin: false, sites: [{ id: 1, name: 'Musterwerk', className: 'Organization', groupDirectory: null, userDirectory: null, canManage: true }] }
    if (p === '/web/admin/tree') return [ROOT]
    if (p === '/web/admin/tree?parent=1') return [{ ...METER, ...rights }, FOLDER]
    if (p.startsWith('/web/admin/tree/path')) return [1, 10]
    if (p === '/web/admin/objects/10') return detail({}, rights)
    if (p === '/web/admin/objects/1') return detail({ object: { ...ROOT, parent: null }, attributes: [] })
    throw new Error('unexpected GET ' + p)
  })
}

/* every objects request carries the app's language (`lang`, appended last); the mocks get the path without it */
const rawPaths: string[] = []
const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : ''))

async function mountView(http: Partial<Record<'get' | 'post' | 'put' | 'delete' | 'postBlob' | 'getBlob', Fn>>, path = '/admin/objects') {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'admin' }
  rawPaths.length = 0
  const wrapped: Record<string, unknown> = {}
  for (const [k, fn] of Object.entries(http)) {
    wrapped[k] = (p: string, ...rest: unknown[]) => {
      rawPaths.push(p)
      return (fn as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest)
    }
  }
  Object.assign(auth.http, wrapped)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/admin/objects/:id(\\d+)?', name: 'adminObjects', component: Stub },
      { path: '/recycle', name: 'recycle', component: Stub },
    ],
  })
  await router.push(path)
  const wrapper = mount(AdminObjectsView, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

const treeItems = (w: VueWrapper, root = '.obj-side') => w.findAll(`${root} [role="treeitem"]`)
const item = (w: VueWrapper, id: number, root = '.obj-side') => w.find(`${root} [role="treeitem"][data-id="${id}"]`)
/* the object actions: "Neues Objekt", two buttons and the rest in the "⋯" menu (opened here) */
async function openMore(w: VueWrapper) {
  const more = w.find('.obj-toolbar .more-menu > button')
  if (more.exists() && more.attributes('aria-expanded') !== 'true') await more.trigger('click')
}
const toolbar = async (w: VueWrapper) => {
  await openMore(w)
  return w.findAll('.obj-toolbar [data-action]').map((b) => b.text())
}
async function action(w: VueWrapper, a: string) {
  await openMore(w)
  await w.find(`.obj-toolbar [data-action="${a}"]`).trigger('click')
}
const dialogs = () => Array.from(document.body.querySelectorAll<HTMLElement>('[role="dialog"]'))

async function openRoot(w: VueWrapper) {
  await item(w, 1).find('.obj-twisty').trigger('click')
  await flushPromises()
}

async function selectMeter(w: VueWrapper) {
  await openRoot(w)
  await item(w, 10).trigger('click')
  await flushPromises()
}

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
  clearClassIcons()
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

describe('object tree', () => {
  it('loads the roots and the children lazily', async () => {
    const get = getMock()
    const w = await mountView({ get })
    expect(treeItems(w).map((x) => x.text())).toEqual([expect.stringContaining('Musterwerk')])
    expect(w.find('[role="tree"]').exists()).toBe(true)
    expect(item(w, 1).attributes('aria-expanded')).toBe('false')
    expect(get).not.toHaveBeenCalledWith('/web/admin/tree?parent=1')
    await openRoot(w)
    expect(get).toHaveBeenCalledWith('/web/admin/tree?parent=1')
    expect(item(w, 1).attributes('aria-expanded')).toBe('true')
    expect(item(w, 10).attributes('aria-level')).toBe('2')
    expect(treeItems(w)).toHaveLength(3)
  })

  it('opens children with the keyboard', async () => {
    const get = getMock()
    const w = await mountView({ get })
    await w.find('.obj-side [role="tree"]').trigger('keydown', { key: 'ArrowRight' })
    await flushPromises()
    expect(item(w, 10).exists()).toBe(true)
    await w.find('.obj-side [role="tree"]').trigger('keydown', { key: 'ArrowDown' })
    await w.find('.obj-side [role="tree"]').trigger('keydown', { key: 'Enter' })
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/web/admin/objects/10')
  })

  it('opens the path of a deep link', async () => {
    const get = getMock()
    const w = await mountView({ get }, '/admin/objects/10')
    expect(get).toHaveBeenCalledWith('/web/admin/tree/path?id=10')
    expect(item(w, 10).attributes('aria-selected')).toBe('true')
    expect(w.find('.obj-form-head h2').text()).toBe('Zähler 1')
  })

  it('opens a search hit', async () => {
    const get = getMock({ '/web/admin/tree/search?q=z%C3%A4hler&limit=50': [{ id: 10, name: 'Zähler 1', path: ['Musterwerk'] }] })
    const w = await mountView({ get })
    const input = w.find('.obj-tree-search input')
    await input.setValue('zähler')
    await input.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    const hit = w.find('.obj-hit')
    expect(hit.text()).toContain('Musterwerk')
    await hit.trigger('click')
    await flushPromises()
    expect(item(w, 10).attributes('aria-selected')).toBe('true')
    expect(get).toHaveBeenCalledWith('/web/admin/objects/10')
  })
})

describe('attribute form', () => {
  it('shows the class icons of the server, else the generic icon', async () => {
    const created = vi.spyOn(URL, 'createObjectURL').mockImplementation(() => 'blob:icon-data')
    const getBlob = vi.fn(async (p: string) => {
      if (p === '/web/admin/classes/Data/icon') return new Blob(['png'], { type: 'image/png' })
      throw new Error('404')
    })
    const w = await mountView({ get: getMock(), getBlob })
    await openRoot(w)
    await flushPromises()
    expect(getBlob).toHaveBeenCalledWith('/web/admin/classes/Data/icon')
    expect(item(w, 10).find('img.obj-icon').attributes('src')).toBe('blob:icon-data')
    expect(item(w, 11).find('img').exists()).toBe(false)
    expect(item(w, 11).find('svg.obj-icon').exists()).toBe(true)
    created.mockRestore()
  })

  it('chooses units from the list of the server', async () => {
    const units = [
      { group: 'none', label: '', formula: 'one', prefix: 'NONE' },
      { group: 'energy', label: 'kWh', formula: 'kW·h', prefix: 'NONE' },
      { group: 'power', label: 'kW', formula: 'kW', prefix: 'NONE' },
    ]
    const put = vi.fn(async () => ({}))
    const w = await mountView({ get: getMock({ '/web/admin/units': units }), put })
    await selectMeter(w)
    await w.findAll('[data-attribute="Value"] .obj-field-tools button')[1].trigger('click')
    await flushPromises()
    const dlg = dialogs().at(-1)!
    const [input, display] = Array.from(dlg.querySelectorAll('select'))
    expect(display.value).toBe('kWh')
    expect(input.value).toBe('')
    expect(Array.from(input.querySelectorAll('optgroup')).map((g) => g.label)).toEqual(['Energie', 'Leistung'])
    expect(input.querySelector('option[value=""]')!.textContent!.trim()).toBe('Ohne Einheit')
    input.value = 'kW'
    input.dispatchEvent(new Event('change'))
    await flushPromises()
    ;(dlg.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/objects/10/attributes/Value/settings', {
      inputUnit: { label: 'kW', formula: 'kW', prefix: 'NONE' },
      displayUnit: 'kWh',
      inputSampleRate: null,
      displaySampleRate: null,
    })
  })

  it('notes a link whose target is in the recycle bin', async () => {
    const link = detail({ object: { ...METER, jevisClass: 'Link', isLink: true, link: { id: 99, name: 'Ziel', deleted: true }, parent: { id: 1, name: 'Musterwerk' } }, attributes: [] })
    const w = await mountView({ get: getMock({ '/web/admin/objects/10': link }) })
    await selectMeter(w)
    expect(w.find('.obj-link-note').text()).toContain('liegt im Papierkorb')
    expect(w.text()).not.toContain('keine Eigenschaften')
  })

  it('shows calculation inputs by name and the labels of the input types', async () => {
    const calc = detail({
      attributes: [
        {
          name: 'Expression',
          label: 'Formel',
          editor: 'expression',
          description: '<P class="x">Die Formel <ul><li>mit Variablen</li></ul><script>bad()</script>',
          value: {
            expression: '#{a}',
            inputs: [{ id: 5, identifier: 'a', target: '9:Value', targetName: 'Bereinigte Daten', targetParentName: 'Zähler 1', inputType: 'STATIC' }],
            inputTypes: [
              { value: 'PERIODIC', label: 'Periodisch' },
              { value: 'STATIC', label: 'Statisch' },
            ],
          },
        },
      ],
    })
    const w = await mountView({ get: getMock({ '/web/admin/objects/10': calc }) })
    await selectMeter(w)
    const field = w.find('[data-attribute="Expression"]')
    expect(field.find('.obj-target-text').text()).toBe('Zähler 1 › Bereinigte Daten')
    expect(field.findAll('input').some((i) => (i.element as HTMLInputElement).value === '9:Value')).toBe(false)
    const select = field.find('.obj-inputs select').element as HTMLSelectElement
    expect(select.value).toBe('STATIC')
    expect(Array.from(select.options).map((o) => o.textContent!.trim())).toEqual(['Periodisch', 'Statisch'])
    expect(field.find('.obj-desc li').text()).toBe('mit Variablen')
    expect(field.find('.obj-desc').element.innerHTML).not.toMatch(/script|class=/)
  })

  it('shows the form of the selected object', async () => {
    const w = await mountView({ get: getMock() })
    await selectMeter(w)
    expect(w.find('.obj-form-head h2').text()).toBe('Zähler 1')
    const labels = w.findAll('.obj-field-label').map((l) => l.text())
    expect(labels).toEqual(['Wert', 'Passwort', 'Periode'])
    expect((w.find('[data-attribute="Value"] input').element as HTMLInputElement).value).toBe('12,5')
    /* the sample count of the server is only a flag: no count, the time of the latest value */
    expect(w.find('[data-attribute="Value"]').text()).not.toContain('3 Werte')
    expect(w.find('[data-attribute="Value"] .obj-field-meta').text()).toContain('Stand:')
    /* the actions sit in the form header next to the name */
    expect(w.find('.obj-form-top .obj-toolbar').exists()).toBe(true)
    /* the class is only in the tooltip of the node */
    expect(item(w, 10).text()).toBe('Zähler 1')
    expect(item(w, 10).attributes('title')).toBe('Zähler 1 · Daten')
    expect(w.find('[data-attribute="Period"]').text()).toContain('Gültig ab')
  })

  it('saves only the changed field with the version of the field, in the app language', async () => {
    const put = vi.fn(async () => ({ version: 'v2' }))
    const w = await mountView({ get: getMock(), put })
    await selectMeter(w)
    const save = w.findAll('.obj-form-foot button').find((b) => b.text() === 'Speichern')!
    expect(save.attributes('disabled')).toBeDefined()
    await w.find('[data-attribute="Value"] input').setValue('5,5')
    expect(w.find('[data-attribute="Value"]').classes()).toContain('is-dirty')
    await w.find('form.obj-attrs').trigger('submit')
    await flushPromises()
    expect(put).toHaveBeenCalledTimes(1)
    expect(put).toHaveBeenCalledWith('/web/admin/objects/10/attributes/Value', { value: 5.5, version: 'f-value' })
    expect(rawPaths).toContain('/web/admin/objects/10/attributes/Value?lang=de')
    expect(w.text()).toContain('Eine Eigenschaft gespeichert.')
  })

  it('shows a problem at the field and does not write', async () => {
    const put = vi.fn()
    const w = await mountView({ get: getMock(), put })
    await selectMeter(w)
    await w.find('[data-attribute="Period"] input').setValue('15 Minuten')
    await w.find('form.obj-attrs').trigger('submit')
    await flushPromises()
    expect(put).not.toHaveBeenCalled()
    expect(w.find('[data-attribute="Period"] .iso-field-error').text()).toContain('PT15M')
  })

  it('keeps passwords write-only', async () => {
    const put = vi.fn(async () => ({}))
    const w = await mountView({ get: getMock(), put })
    await selectMeter(w)
    const pw = w.find('[data-attribute="Password"]')
    expect(pw.text()).toContain('Passwort ist gesetzt.')
    const input = pw.find('input[type="password"]')
    expect((input.element as HTMLInputElement).value).toBe('')
    await input.setValue('geheim-123')
    await w.find('form.obj-attrs').trigger('submit')
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/objects/10/attributes/Password', { value: 'geheim-123', version: 'f-pw' })
  })

  it('shows the error of a refused write at the field', async () => {
    const { httpError } = await import('./fixtures/edit')
    const put = vi.fn(async () => {
      throw httpError(400, { code: 'INVALID_VALUE', message: 'x' })
    })
    const w = await mountView({ get: getMock(), put })
    await selectMeter(w)
    await w.find('[data-attribute="Value"] input').setValue('7')
    await w.find('form.obj-attrs').trigger('submit')
    await flushPromises()
    expect(w.find('[data-attribute="Value"] .iso-field-error').text()).toBe('Der Wert wurde nicht angenommen. (x)')
    expect(w.find('[data-attribute="Value"]').classes()).toContain('is-dirty')
  })

  it('loads the history of an attribute in a side panel', async () => {
    const get = getMock({
      '/web/admin/objects/10/attributes/Value/samples?limit=100': [
        { ts: '2026-10-01T00:00:00Z', value: 10 },
        { ts: '2026-11-01T00:00:00Z', value: 12.5 },
      ],
    })
    const w = await mountView({ get })
    await selectMeter(w)
    await w.find('[data-attribute="Value"] .obj-field-tools button').trigger('click')
    await flushPromises()
    const rows = Array.from(document.body.querySelectorAll('.obj-history tbody tr')).map((r) => r.querySelector('td')!.textContent!.trim())
    expect(rows).toEqual(['12,5', '10'])
  })
})

describe('actions', () => {
  it('follows the rights of the node', async () => {
    const w = await mountView({ get: getMock({}, { canWrite: false, canCreate: false, canDelete: false }) })
    await selectMeter(w)
    expect(await toolbar(w)).toEqual(['Kopieren', 'Verknüpfen'])
    expect(w.text()).toContain('Nur Ansicht')
  })

  it('offers all actions with all rights', async () => {
    const w = await mountView({ get: getMock() })
    await selectMeter(w)
    expect(await toolbar(w)).toEqual(['Umbenennen', 'Kopieren', 'Verknüpfen', 'Verschieben', 'Löschen', 'Neues Objekt'])
  })

  it('creates an object of the chosen class', async () => {
    const get = getMock({
      '/web/admin/objects/10/classes': [
        { name: 'Folder', label: 'Ordner' },
        { name: 'Data', label: 'Daten', default: true },
        { name: 'Clean Data', label: 'Bereinigte Daten' },
      ],
    })
    const post = vi.fn(async () => [{ id: 50, name: 'Neuer Zähler' }])
    const w = await mountView({ get, post })
    await selectMeter(w)
    await w.find('.obj-toolbar [data-action="new"]').trigger('click')
    await flushPromises()
    const dlg = dialogs().at(-1)!
    const select = dlg.querySelector('select') as HTMLSelectElement
    expect(select.value).toBe('Data')
    expect(dlg.textContent).toContain('Mit bereinigten Daten')
    select.value = 'Folder'
    select.dispatchEvent(new Event('change'))
    await flushPromises()
    const name = dlg.querySelector('input[type="text"]') as HTMLInputElement
    name.value = 'Neuer Zähler'
    name.dispatchEvent(new Event('input'))
    ;(dlg.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/objects', { parent: 10, jevisClass: 'Folder', name: 'Neuer Zähler', count: 1 })
  })

  it('starts a copy job and shows its progress', async () => {
    const get = getMock({
      '/web/admin/jobs/j1': { state: 'running', objects: 2, samples: 400, total: 1000, current: 400, created: [{ id: 60, name: 'Zähler 1 (Kopie)' }], errors: [] },
    })
    const post = vi.fn(async () => ({ job: 'j1' }))
    const del = vi.fn(async () => undefined)
    const w = await mountView({ get, post, delete: del })
    await selectMeter(w)
    await w.find('.obj-toolbar [data-action="copy"]').trigger('click')
    await flushPromises()
    const dlg = dialogs().at(-1)!
    const target = dlg.querySelector('[role="treeitem"][data-id="1"]') as HTMLElement
    target.click()
    await flushPromises()
    ;(dlg.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/objects/10/copy', {
      parent: 1,
      name: 'Zähler 1',
      count: 1,
      recursive: true,
      withValues: false,
      withSettings: true,
      remapTargets: true,
    })
    expect(get).toHaveBeenCalledWith('/web/admin/jobs/j1')
    expect(dlg.textContent).toContain('Kopie läuft')
    expect(dlg.textContent).toContain('40 %')
    expect(dlg.textContent).toContain('Zähler 1 (Kopie)')
    const cancel = Array.from(dlg.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Kopie abbrechen')!
    cancel.click()
    await flushPromises()
    expect(del).toHaveBeenCalledWith('/web/admin/jobs/j1')
  })

  it('deletes into the recycle bin after a question', async () => {
    const del = vi.fn(async () => undefined)
    const w = await mountView({ get: getMock(), delete: del })
    await selectMeter(w)
    await action(w, 'delete')
    await flushPromises()
    const dlg = dialogs().at(-1)!
    expect(dlg.textContent).toContain('in den Papierkorb verschoben')
    const ok = Array.from(dlg.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Löschen')!
    ok.click()
    await flushPromises()
    expect(del).toHaveBeenCalledWith('/web/admin/objects/10?version=v1')
    expect(w.text()).toContain('liegt jetzt im Papierkorb')
    expect(w.find('a.btn-link').text()).toBe('Zum Papierkorb')
    expect(w.find('a.btn-link').attributes('href')).toBe('/recycle?kind=objects')
  })

  it('moves from the target dialog without a second question', async () => {
    const post = vi.fn(async () => ({}))
    const w = await mountView({ get: getMock(), post })
    await selectMeter(w)
    await action(w, 'move')
    await flushPromises()
    const dlg = dialogs().at(-1)!
    /* the target tree opens at the current parent */
    expect(dlg.querySelector('[role="treeitem"][data-id="1"]')!.getAttribute('aria-expanded')).toBe('true')
    ;(dlg.querySelector('[role="treeitem"][data-id="11"]') as HTMLElement).click()
    await flushPromises()
    Array.from(dlg.querySelectorAll('button'))
      .find((b) => b.textContent!.trim() === 'Verschieben')!
      .click()
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/objects/10/move', { parent: 11, version: 'v1' })
    expect(dialogs().some((d) => d.textContent!.includes('verschieben?'))).toBe(false)
  })

  it('asks before a move by drag and drop', async () => {
    const post = vi.fn(async () => ({}))
    const w = await mountView({ get: getMock(), post })
    await openRoot(w)
    const data = new Map<string, string>()
    const dataTransfer = { setData: (k: string, v: string) => data.set(k, v), getData: (k: string) => data.get(k) ?? '', effectAllowed: '' }
    await item(w, 10).trigger('dragstart', { dataTransfer })
    await item(w, 11).trigger('dragover', { dataTransfer })
    await item(w, 11).trigger('drop', { dataTransfer })
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    const confirm = dialogs().at(-1)!
    expect(confirm.textContent).toContain('nach „Zähler“ verschieben')
    Array.from(confirm.querySelectorAll('button'))
      .find((b) => b.textContent!.trim() === 'Verschieben')!
      .click()
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/objects/10/move', { parent: 11, version: 'v1' })
  })

  it('links instead of moving when chosen in the drop question (tender point 15)', async () => {
    const post = vi.fn(async () => ({ id: 99, name: 'Objekt 10' }))
    const w = await mountView({ get: getMock(), post })
    await openRoot(w)
    const data = new Map<string, string>()
    const dataTransfer = { setData: (k: string, v: string) => data.set(k, v), getData: (k: string) => data.get(k) ?? '', effectAllowed: '' }
    await item(w, 10).trigger('dragstart', { dataTransfer })
    await item(w, 11).trigger('dragover', { dataTransfer })
    await item(w, 11).trigger('drop', { dataTransfer })
    await flushPromises()
    const confirm = dialogs().at(-1)!
    ;(confirm.querySelector('input[value="link"]') as HTMLInputElement).click()
    await flushPromises()
    expect(dialogs().at(-1)!.textContent).toContain('verknüpfen?')
    Array.from(dialogs().at(-1)!.querySelectorAll('button'))
      .find((b) => b.textContent!.trim() === 'Hier verknüpfen')!
      .click()
    await flushPromises()
    expect((post.mock.calls[0] as unknown[])[0]).toBe('/web/admin/objects/10/link')
    expect((post.mock.calls[0] as unknown[])[1]).toMatchObject({ parent: 11 })
  })
})
