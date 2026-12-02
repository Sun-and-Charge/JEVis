/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { TreeNode } from '../src/api/objects'
import { deleteForever, loadObjectBin, parseKind, recycleKinds, restoreEntry, type ObjectRecycleEntry } from '../src/api/recycle'
import { clearClassIcons } from '../src/admin/classIcons'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import RecycleBinView from '../src/views/RecycleBinView.vue'
import { httpError } from './fixtures/edit'

/* E10.2 recycle bin for all objects ("Objekte" tab) with a mocked API; neutral placeholder data. */

const Stub = defineComponent({ render: () => h('div') })
const App = defineComponent({ render: () => h(RouterView) })
const sp = (s: string) => s.replace(/\s+/g, ' ').trim()
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []

function entry(over: Partial<ObjectRecycleEntry> = {}): ObjectRecycleEntry {
  return {
    id: 20,
    name: 'Zähler A',
    kind: 'objects',
    jevisClass: 'Data',
    classLabel: 'Daten',
    isDirectory: false,
    deletedAt: '2026-11-20T10:00:00.000+01:00',
    deletedBy: 'max.muster',
    subtreeCount: 2,
    parentId: 11,
    path: 'Musterwerk / Messwerte',
    parentGone: false,
    openAt: 11,
    canRestore: true,
    canDeleteForever: true,
    ...over,
  }
}

const node = (id: number, over: Partial<TreeNode> = {}): TreeNode => ({
  id, name: 'Objekt ' + id, jevisClass: 'Folder', isDirectory: true, hasChildren: false, canWrite: true, canCreate: true, canDelete: true, ...over,
})

const MANAGER = { sysAdmin: false, sites: [{ id: 1, name: 'Musterwerk', className: 'Organization', groupDirectory: null, userDirectory: null, canManage: true }] }

interface Server {
  scope?: unknown
  pages?: (q: string, offset: number) => unknown
}

const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : ''))

async function mountView(server: Server, path = '/recycle?kind=objects', http: Partial<Record<'post' | 'delete', Fn>> = {}) {
  const get = vi.fn(async (raw: string) => {
    const p = stripLang(raw)
    if (p === '/web/navigation') return { sites: [], other: { analyses: [], dashboards: [] } }
    if (p === '/web/admin/scope') {
      if (server.scope instanceof Error) throw server.scope
      return server.scope ?? MANAGER
    }
    const m = /^\/web\/recycle\?kind=objects(?:&q=([^&]*))?&limit=200&offset=(\d+)$/.exec(p)
    if (m) return server.pages ? server.pages(decodeURIComponent(m[1] ?? ''), Number(m[2])) : { total: 1, offset: 0, limit: 200, items: [entry()] }
    if (p === '/web/recycle?kind=dashboards') return []
    if (p === '/web/admin/tree') return [node(1, { name: 'Musterwerk', jevisClass: 'Organization', hasChildren: true })]
    if (p === '/web/admin/tree?parent=1') return [node(11, { name: 'Messwerte' }), node(12, { name: 'Archiv', canCreate: false })]
    if (p.startsWith('/web/admin/tree/path')) return { ids: [1, 11] }
    throw new Error('GET ' + raw)
  })
  const post = http.post ?? vi.fn(async () => ({ id: 20, name: 'Zähler A', kind: 'objects', parentId: 11, path: 'Musterwerk / Messwerte' }))
  const del = http.delete ?? vi.fn(async () => undefined)
  Object.assign(useAuthStore().http, { get, post, delete: del, getBlob: vi.fn(async () => { throw new Error('no icon') }) })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/recycle', name: 'recycle', component: RecycleBinView },
      { path: '/dashboards', name: 'dashboards', component: Stub },
      { path: '/analyses', name: 'analyses', component: Stub },
      { path: '/dashboards/:id', name: 'dashboard', component: Stub },
      { path: '/analyses/:id', name: 'analysis', component: Stub },
      { path: '/admin/objects/:id(\\d+)?', name: 'adminObjects', component: Stub },
    ],
  })
  await router.push(path)
  const wrapper = mount(App, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return { wrapper, router, get, post, del }
}

const dialog = () => Array.from(document.querySelectorAll<HTMLElement>('[role="dialog"]')).at(-1) ?? null
const button = (w: VueWrapper, text: string) => w.findAll('button').find((b) => sp(b.text()) === text)!
const dialogButton = (text: string) => Array.from(dialog()!.querySelectorAll('button')).find((b) => sp(b.textContent ?? '') === text)!

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
  clearClassIcons()
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

describe('recycle api for objects', () => {
  it('builds the requests', async () => {
    const get = vi.fn(async () => ({}))
    const post = vi.fn(async () => ({}))
    const del = vi.fn(async () => undefined)
    await loadObjectBin({ get } as never, 'de')
    expect(get).toHaveBeenLastCalledWith('/web/recycle?kind=objects&lang=de&limit=200&offset=0')
    await loadObjectBin({ get } as never, 'en', ' Zähler ', 200)
    expect(get).toHaveBeenLastCalledWith('/web/recycle?kind=objects&lang=en&q=Z%C3%A4hler&limit=200&offset=200')
    await restoreEntry({ post } as never, 7, 'de', null, 'objects')
    expect(post).toHaveBeenLastCalledWith('/web/recycle/7/restore?lang=de&kind=objects', {})
    await restoreEntry({ post } as never, 7, 'de', 12, 'objects')
    expect(post).toHaveBeenLastCalledWith('/web/recycle/7/restore?lang=de&kind=objects', { parent: 12 })
    await deleteForever({ delete: del } as never, 7, 'objects')
    expect(del).toHaveBeenLastCalledWith('/web/recycle/7?kind=objects')
    expect(parseKind('objects')).toBe('objects')
    expect(recycleKinds(false)).toEqual(['dashboards', 'analyses'])
    expect(recycleKinds(true)).toEqual(['dashboards', 'analyses', 'objects'])
  })
})

describe('recycle bin: objects', () => {
  it('shows the tab only for the users of the object administration', async () => {
    const { wrapper } = await mountView({ scope: httpError(403, 'no') }, '/recycle?kind=dashboards')
    expect(wrapper.findAll('.rb-switch a').map((a) => a.text())).toEqual(['Dashboards', 'Analysen'])
    mounted.pop()!.unmount()
    setActivePinia(createPinia())
    const second = await mountView({}, '/recycle?kind=dashboards')
    expect(second.wrapper.findAll('.rb-switch a').map((a) => a.text())).toEqual(['Dashboards', 'Analysen', 'Objekte'])
  })

  it('refuses the tab without administration', async () => {
    const { wrapper, get } = await mountView({ scope: { sysAdmin: false, sites: [] } })
    expect(wrapper.text()).toContain('fehlt Ihnen die Berechtigung')
    expect(get.mock.calls.some((c) => String(c[0]).includes('kind=objects'))).toBe(false)
  })

  it('lists the objects with class, contents, original place and deletion', async () => {
    const { wrapper } = await mountView({
      pages: () => ({ total: 2, offset: 0, limit: 200, items: [entry(), entry({ id: 32, name: 'Zähler C', subtreeCount: 0, parentGone: true, path: null, parentId: null })] }),
    })
    const items = wrapper.findAll('.rb-item')
    expect(items).toHaveLength(2)
    const first = sp(items[0].text())
    expect(first).toContain('Zähler A (20)')
    expect(first).toContain('Daten · enthält 2 weitere Objekte')
    expect(first).toContain('Ursprünglicher Ort: Musterwerk / Messwerte')
    expect(first).toContain('von max.muster')
    expect(items[0].find('.obj-icon').exists()).toBe(true)
    expect(items[0].findAll('button').map((b) => sp(b.text()))).toEqual(['Wiederherstellen', 'Wiederherstellen nach …', 'Endgültig löschen'])
    expect(sp(items[1].text())).toContain('Ursprünglicher Ort existiert nicht mehr')
    expect(items[1].findAll('button').map((b) => sp(b.text()))).toEqual(['Wiederherstellen nach …', 'Endgültig löschen'])
    expect(wrapper.text()).toContain('2 von 2 Objekten')
    expect(wrapper.find('.rb-back').attributes('href')).toBe('/admin/objects')
  })

  it('searches and loads more pages', async () => {
    const pages = vi.fn((q: string, offset: number) =>
      q ? { total: 1, offset: 0, limit: 200, items: [entry({ id: 40, name: 'Gesucht' })] } : { total: 3, offset, limit: 200, items: offset ? [entry({ id: 41 + offset })] : [entry(), entry({ id: 21 })] },
    )
    const { wrapper } = await mountView({ pages })
    expect(wrapper.findAll('.rb-item')).toHaveLength(2)
    await button(wrapper, 'Weitere laden').trigger('click')
    await flushPromises()
    expect(pages).toHaveBeenLastCalledWith('', 2)
    expect(wrapper.findAll('.rb-item')).toHaveLength(3)
    expect(wrapper.findAll('button').some((b) => sp(b.text()) === 'Weitere laden')).toBe(false)

    await wrapper.find('input[type="search"]').setValue('gesucht')
    await new Promise((r) => setTimeout(r, 350))
    await flushPromises()
    expect(pages).toHaveBeenLastCalledWith('gesucht', 0)
    expect(wrapper.findAll('.rb-item').map((i) => i.find('.rb-name').text())).toEqual([expect.stringContaining('Gesucht')])
  })

  it('restores to the original place and links to the object tree', async () => {
    const { wrapper, post, get } = await mountView({})
    const before = get.mock.calls.length
    await button(wrapper, 'Wiederherstellen').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/recycle/20/restore?lang=de&kind=objects', {})
    expect(wrapper.text()).toContain('„Zähler A“ wurde wiederhergestellt in Musterwerk / Messwerte.')
    const link = wrapper.findAll('a').find((a) => a.text() === 'Im Objektbaum öffnen')!
    expect(link.attributes('href')).toBe('/admin/objects/20')
    /* list and navigation are reloaded */
    expect(get.mock.calls.slice(before).map((c) => stripLang(String(c[0])))).toEqual(
      expect.arrayContaining(['/web/navigation', '/web/recycle?kind=objects&limit=200&offset=0']),
    )
  })

  it('restores below an object chosen in the tree, opened at the original place', async () => {
    const { wrapper, post, get } = await mountView({})
    await button(wrapper, 'Wiederherstellen nach …').trigger('click')
    await flushPromises()
    expect(dialog()!.textContent).toContain('„Zähler A“ wiederherstellen nach …')
    expect(get.mock.calls.some((c) => stripLang(String(c[0])) === '/web/admin/tree/path?id=11')).toBe(true)
    expect(dialog()!.querySelector('[role="treeitem"][data-id="1"]')!.getAttribute('aria-expanded')).toBe('true')
    ;(dialog()!.querySelector('[role="treeitem"][data-id="11"]') as HTMLElement).click()
    await flushPromises()
    dialogButton('Wiederherstellen').click()
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/recycle/20/restore?lang=de&kind=objects', { parent: 11 })
    expect(dialog()).toBeNull()
    expect(wrapper.text()).toContain('wurde wiederhergestellt')
  })

  it('shows a refused target in the dialog', async () => {
    const post = vi.fn(async () => {
      throw httpError(400, { code: 'CLASS_NOT_ALLOWED', message: 'This class is not allowed below Messwerte' })
    })
    const { wrapper } = await mountView({}, '/recycle?kind=objects', { post })
    await button(wrapper, 'Wiederherstellen nach …').trigger('click')
    await flushPromises()
    ;(dialog()!.querySelector('[role="treeitem"][data-id="11"]') as HTMLElement).click()
    await flushPromises()
    dialogButton('Wiederherstellen').click()
    await flushPromises()
    expect(dialog()).not.toBeNull()
    expect(dialog()!.querySelector('[role="alert"]')).not.toBeNull()
  })

  it('asks for a target when the original place is gone', async () => {
    const post = vi.fn(async () => {
      throw httpError(409, { parentGone: true })
    })
    const { wrapper } = await mountView({}, '/recycle?kind=objects', { post })
    await button(wrapper, 'Wiederherstellen').trigger('click')
    await flushPromises()
    expect(dialog()!.textContent).toContain('wiederherstellen nach …')
  })

  it('deletes for good after a confirmation naming the contents', async () => {
    const { wrapper, del } = await mountView({})
    await button(wrapper, 'Endgültig löschen').trigger('click')
    await flushPromises()
    expect(dialog()!.textContent).toContain('„Zähler A“ und 2 enthaltene Objekte werden mit allen Werten unwiderruflich gelöscht.')
    expect(del).not.toHaveBeenCalled()
    dialogButton('Endgültig löschen').click()
    await flushPromises()
    expect(del).toHaveBeenCalledWith('/web/recycle/20?kind=objects')
    expect(wrapper.text()).toContain('„Zähler A“ wurde endgültig gelöscht.')
  })
})
