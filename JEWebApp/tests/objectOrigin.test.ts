// SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH

import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter, type Router } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ObjectDetail } from '../src/api/objects'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { clearClassIcons } from '../src/admin/classIcons'
import ObjectForm from '../src/components/objects/ObjectForm.vue'
import ObjectIcon from '../src/components/objects/ObjectIcon.vue'

/* Origin of rows: calculator icon / plug badge, "Berechnet von", "Verwendet in" and "Gehe zu" links; neutral placeholder data. */

const Stub = defineComponent({ render: () => h('div') })
const mounted: VueWrapper[] = []

function makeRouter(): Router {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/admin/objects/:id(\\d+)?', name: 'adminObjects', component: Stub },
    ],
  })
}

function objectDetail(id: number, over: Partial<ObjectDetail> = {}): ObjectDetail {
  return {
    object: { id, name: 'Objekt ' + id, jevisClass: 'Data', classLabel: 'Daten', hasChildren: true, canWrite: true, canCreate: true, canDelete: true, parent: { id: 1, name: 'Musterwerk' } },
    attributes: [{ name: 'Value', editor: 'number', value: 1 }],
    version: 'v' + id,
    canWrite: true,
    canDelete: true,
    canCreate: true,
    ...over,
  }
}

function install(detail: ObjectDetail) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'admin' }
  Object.assign(auth.http, { get: vi.fn(async () => detail) })
}

async function mountForm(detail: ObjectDetail, withRouter = true) {
  install(detail)
  const plugins: unknown[] = [i18n]
  if (withRouter) {
    const router = makeRouter()
    await router.push('/admin/objects/' + detail.object.id)
    plugins.unshift(router)
  }
  const w = mount(ObjectForm, { props: { objectId: detail.object.id }, global: { plugins: plugins as never }, attachTo: document.body })
  mounted.push(w)
  await flushPromises()
  return w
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

describe('tree icon', () => {
  it('shows a calculator for a calculated row', () => {
    const w = mount(ObjectIcon, { props: { node: { isDirectory: false, isLink: false, origin: 'calculation' } } })
    mounted.push(w)
    expect(w.find('[data-origin="calculation"]').exists()).toBe(true)
    expect(w.find('img').exists()).toBe(false)
    expect(w.find('.obj-icon-badge').exists()).toBe(false)
  })

  it('adds a plug badge to a row from a data source', () => {
    const w = mount(ObjectIcon, { props: { node: { isDirectory: false, isLink: false, origin: 'channel' } } })
    mounted.push(w)
    expect(w.find('.obj-icon-wrap').attributes('data-origin')).toBe('channel')
    expect(w.find('.obj-icon-badge').exists()).toBe(true)
  })

  it('keeps the plain icon without origin', () => {
    const w = mount(ObjectIcon, { props: { node: { isDirectory: false, isLink: false, origin: null } } })
    mounted.push(w)
    expect(w.find('.obj-icon-badge').exists()).toBe(false)
    expect(w.find('[data-origin]').exists()).toBe(false)
  })
})

describe('object form', () => {
  it('links the calculation of a row and the calculations using it', async () => {
    const w = await mountForm(
      objectDetail(50, {
        calculatedBy: [{ id: 60, name: 'Gas - Energie', path: ['Musterwerk', 'Berechnungen'], via: null }],
        usedIn: [
          { id: 61, name: 'Gas - Rest', path: ['Musterwerk', 'Berechnungen'], variable: 'gesamt', via: { id: 51, name: 'Bereinigte Daten' } },
          { id: 62, name: 'Gas - Verwaltung', path: ['Musterwerk', 'Berechnungen'], variable: 'gas', via: null },
        ],
      }),
    )
    const facts = w.find('.obj-facts')
    expect(facts.text()).toContain('Berechnet von')
    expect(facts.text()).toContain('Verwendet in')
    const by = w.find('.obj-calculated-by a')
    expect(by.text()).toBe('Gas - Energie')
    expect(by.attributes('href')).toBe('/admin/objects/60')
    expect(by.attributes('title')).toContain('Berechnungen')
    const used = w.findAll('.obj-used-in .obj-calc-link')
    expect(used.map((u) => u.text().replace(/\s+/g, ' '))).toEqual(['Gas - Rest als gesamt · über „Bereinigte Daten“', 'Gas - Verwaltung als gas'])
    expect(w.findAll('.obj-used-in a').map((a) => a.attributes('href'))).toEqual(['/admin/objects/61', '/admin/objects/62'])
  })

  it('names the row through which clean data is calculated', async () => {
    const w = await mountForm(objectDetail(51, { calculatedBy: [{ id: 60, name: 'Gas - Energie', via: { id: 50, name: 'Gas - Hauptzähler' } }], usedIn: [] }))
    expect(w.find('.obj-calculated-by').text().replace(/\s+/g, ' ')).toBe('Gas - Energie · über „Gas - Hauptzähler“')
    expect(w.find('.obj-used-in').exists()).toBe(false)
  })

  it('shows names without links outside the router and nothing without calculations', async () => {
    let w = await mountForm(objectDetail(50, { calculatedBy: [{ id: 60, name: 'Gas - Energie' }], usedIn: [] }), false)
    expect(w.find('.obj-calculated-by').text()).toBe('Gas - Energie')
    expect(w.find('.obj-calculated-by a').exists()).toBe(false)
    w.unmount()
    mounted.pop()
    w = await mountForm(objectDetail(50, { calculatedBy: [], usedIn: [] }))
    expect(w.find('.obj-calculated-by').exists()).toBe(false)
    expect(w.text()).not.toContain('Berechnet von')
  })

  it('links the targets of a target field and of the calculation inputs', async () => {
    const w = await mountForm(
      objectDetail(70, {
        object: { id: 70, name: 'Kanal', jevisClass: 'Test Channel', hasChildren: false, canWrite: true, canCreate: true, canDelete: true },
        attributes: [
          { name: 'Target', label: 'Ziel', editor: 'attributeTarget', value: '50:Value', target: [{ id: 50, name: 'Zähler 1', parentName: 'Messwerte', attribute: 'Value' }] },
          {
            name: 'Expression',
            label: 'Formel',
            editor: 'expression',
            value: { expression: '#{a}', inputs: [{ id: 5, identifier: 'a', target: '51:Value', targetName: 'Bereinigte Daten', targetParentName: 'Zähler 1', inputType: 'PERIODIC' }] },
          },
        ],
      }),
    )
    const target = w.find('[data-attribute="Target"] .obj-target-names a')
    expect(target.attributes('href')).toBe('/admin/objects/50')
    expect(target.attributes('title')).toContain('öffnen')
    const input = w.find('[data-attribute="Expression"] a.obj-target-text')
    expect(input.text()).toBe('Zähler 1 › Bereinigte Daten')
    expect(input.attributes('href')).toBe('/admin/objects/51')
  })
})
