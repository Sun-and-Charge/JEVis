/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h, type Component } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AdminScope, RightsMatrix } from '../src/api/admin'
import { cellText, countAtLeast, matrixGrid, matrixRows } from '../src/admin/rightsMatrix'
import { adminPages } from '../src/nav/menu'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import RowPickerDialog from '../src/components/analysis/edit/RowPickerDialog.vue'
import AdminRightsMatrixView from '../src/components/admin/RightsMatrixPanel.vue'
import AdminRightsView from '../src/views/AdminRightsView.vue'

/* Tender point 15: links in the row picker, the rights overview; neutral demo data only */

const t = (key: string, values?: Record<string, unknown>) => key + (values ? JSON.stringify(values) : '')

const MATRIX: RightsMatrix = {
  site: { id: 1, name: 'Musterwerk' },
  usesAreas: true,
  areas: [
    { key: 'ISO', name: 'ISO 50001', nameEn: 'ISO 50001' },
    { key: 'DATA', name: 'Daten', nameEn: 'Data' },
  ],
  users: [
    {
      id: 12,
      account: 'demo-lesen',
      name: 'demo-lesen',
      preset: 'VIEW',
      manage: false,
      areas: { ISO: { level: 'VIEW', implied: false }, DATA: { level: 'VIEW', implied: false } },
      groups: [{ id: 40, name: 'Musterwerk – Ansehen', rights: ['READ'] }],
    },
    {
      id: 11,
      account: 'demo-finanzen',
      name: 'Finanzen Demo',
      preset: 'CUSTOM',
      manage: false,
      areas: { FINANCE: { level: 'EDIT', implied: false }, DATA: { level: 'VIEW', implied: true }, ISO: { level: 'BOGUS' as never, implied: true } },
      groups: [{ id: 41, name: 'Musterwerk – Finanzen', rights: ['READ', 'WRITE', 'EXECUTE', 'CREATE'] }],
    },
  ],
}

describe('rights overview logic', () => {
  it('reads the answer defensively, sorts by account and builds the export grid', () => {
    const rows = matrixRows(MATRIX, 'de')
    expect(rows.map((r) => r.account)).toEqual(['demo-finanzen', 'demo-lesen'])
    const fin = rows[0]
    expect(fin.cells.ISO).toEqual({ level: 'NONE', implied: false })
    expect(fin.cells.OPERATIONS).toEqual({ level: 'NONE', implied: false })
    expect(fin.cells.DATA).toEqual({ level: 'VIEW', implied: true })
    expect(cellText(fin.cells.DATA, t)).toBe('admin.areaLevel.VIEW (admin.sharing.implied)')
    expect(cellText(fin.cells.ISO, t)).toBe('–')
    expect(countAtLeast(rows, 'DATA', 'VIEW')).toBe(2)
    expect(countAtLeast(rows, 'FINANCE', 'EDIT')).toBe(1)
    const grid = matrixGrid(rows, t)
    /* tender point 14: seven areas ("Steuerung" last) */
    expect(grid.header).toHaveLength(11)
    expect(grid.rows[0]).toEqual([
      'demo-finanzen',
      'Finanzen Demo',
      '–',
      '–',
      'admin.areaLevel.VIEW (admin.sharing.implied)',
      '–',
      '–',
      'admin.areaLevel.EDIT',
      '–',
      '–',
      'Musterwerk – Finanzen',
    ])
    expect(grid.rows[1][1]).toBe('')
    expect(matrixRows(null, 'de')).toEqual([])
  })

  it('is no menu entry of its own any more: the tab "Standort" of "Rechte"', () => {
    const pages = adminPages(true, false) as string[]
    expect(pages).toContain('adminRights')
    expect(pages).not.toContain('adminRightsMatrix')
  })
})

/* ------------------------------------------------------------------ components */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []
const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : '')).replace(/\?$/, '')

async function mountIt(component: Component, http: Partial<Record<'get' | 'post', Fn>>, props: Record<string, unknown> = {}) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'demo' }
  const wrapped: Record<string, unknown> = {}
  for (const [k, fn] of Object.entries(http)) wrapped[k] = (p: string, ...rest: unknown[]) => (fn as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest)
  Object.assign(auth.http, wrapped)
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', name: 'home', component: Stub }, { path: '/:p(.*)', name: 'other', component: Stub }] })
  await router.push('/')
  const wrapper = mount(component as never, { props: props as never, global: { plugins: [router, i18n] }, attachTo: document.body })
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

describe('row picker with links', () => {
  it('shows a link as its target row, marks it and picks the real row', async () => {
    const get = vi.fn(async (p: string) => {
      if (p === '/web/rows/tree') return [{ id: 1, name: 'Musterwerk', class: 'Building', hasChildren: true, selectable: false }]
      if (p === '/web/rows/tree?parent=1')
        return [
          { id: 21, link: 31, name: 'Strom Verwaltung', class: 'Data', hasChildren: true, selectable: true, unit: 'kWh', attributes: ['Value'] },
          { id: 34, link: 34, name: 'Weg', class: 'Link', hasChildren: false, selectable: false, missing: true, attributes: [] },
        ]
      throw new Error('unexpected GET ' + p)
    })
    const wrapper = await mountIt(RowPickerDialog, { get }, { present: [], single: true, objects: true })
    await wrapper.find('.rp-expand').trigger('click')
    await flushPromises()
    const text = document.body.textContent ?? ''
    expect(text).toContain('verknüpft')
    expect(text).toContain('Verknüpfung ohne lesbares Ziel')
    /* the missing link cannot be picked even with objects */
    const inputs = document.body.querySelectorAll<HTMLInputElement>('.rp-tree input[type="radio"]')
    expect(inputs).toHaveLength(2)
    inputs[1].click()
    await flushPromises()
    ;(document.body.querySelector('.rp-submit') as HTMLButtonElement).click()
    await flushPromises()
    const added = wrapper.emitted('add') as unknown as [{ node: { id: number } }[]][]
    expect(added[0][0][0].node.id).toBe(21)
  })
})

describe('page "Rechteübersicht"', () => {
  const scope: AdminScope = {
    sysAdmin: false,
    sites: [{ id: 1, name: 'Musterwerk', className: 'Building', groupDirectory: { id: 20, name: 'Gruppen' }, userDirectory: { id: 30, name: 'Benutzer' }, canManage: true }],
  }

  it('shows accounts × areas for the only managed site', async () => {
    const get = vi.fn(async (p: string) => {
      if (p === '/web/admin/scope') return scope
      if (p === '/web/admin/sites/1/rights-matrix') return MATRIX
      throw new Error('unexpected GET ' + p)
    })
    const wrapper = await mountIt(AdminRightsMatrixView, { get })
    expect(get).toHaveBeenCalledWith('/web/admin/sites/1/rights-matrix')
    const rows = wrapper.findAll('tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0].find('th').text()).toContain('demo-finanzen')
    expect(rows[0].text()).toContain('Bearbeiten')
    expect(rows[0].find('.is-implied').text()).toContain('inbegriffen')
    expect(wrapper.find('thead').text()).toContain('Finanzen')
    expect(wrapper.find('.adm-matrix-csv').exists()).toBe(true)
  })

  it('opens the groups and roles of an account from the table (tab "Benutzer")', async () => {
    const userRights = { userId: 11, userName: 'demo-finanzen', sysAdmin: false, enabled: true, groups: [{ groupId: 41, groupName: 'Musterwerk – Finanzen', read: true, write: true, delete: true, create: true, execute: true, roles: [] }], roles: [] }
    const get = vi.fn(async (p: string) => {
      if (p === '/web/admin/scope') return scope
      if (p === '/web/admin/sites/1/rights-matrix') return MATRIX
      if (p === '/web/admin/users' || p === '/web/admin/groups') return []
      if (p.startsWith('/web/admin/rights')) return userRights
      throw new Error('unexpected GET ' + p)
    })
    const wrapper = await mountIt(AdminRightsView, { get })
    /* the site table is the first tab */
    expect(wrapper.find('.adm-matrix').exists()).toBe(true)
    expect(wrapper.findAll('[role="radio"]').find((b) => b.text() === 'Standort')!.attributes('aria-checked')).toBe('true')
    await wrapper.find('.adm-matrix-user').trigger('click')
    await flushPromises()
    expect(get.mock.calls.some(([p]) => String(p).startsWith('/web/admin/rights') && String(p).includes('11'))).toBe(true)
    expect(wrapper.findAll('[role="radio"]').find((b) => b.text() === 'Benutzer')!.attributes('aria-checked')).toBe('true')
    expect(wrapper.find('.adm-matrix').exists()).toBe(false)
    expect(wrapper.text()).toContain('Finanzen')
  })

  it('shows the error of a refused request', async () => {
    const get = vi.fn(async (p: string) => {
      if (p === '/web/admin/scope') return scope
      throw Object.assign(new Error('403'), { status: 403 })
    })
    const wrapper = await mountIt(AdminRightsMatrixView, { get })
    expect(wrapper.find('[role="alert"]').exists()).toBe(true)
  })
})
