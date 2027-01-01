/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { defineComponent, h, ref } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { i18n } from '../../src/i18n'
import { singleSiteFor } from '../../src/nav/useSingleSite'
import EmptyState from '../../src/components/page/EmptyState.vue'
import FilterChip from '../../src/components/page/FilterChip.vue'
import KpiTile from '../../src/components/page/KpiTile.vue'
import PageHeader from '../../src/components/page/PageHeader.vue'
import SegmentedControl from '../../src/components/page/SegmentedControl.vue'
import TableCount from '../../src/components/page/TableCount.vue'

const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: { render: () => null } }] })
const global = { plugins: [router, i18n] }

describe('single-site pages (design system 5)', () => {
  const offered = [{ id: 1 }, { id: 2 }, { id: 3 }]
  it('takes the picked site when the page offers it', () => {
    expect(singleSiteFor(2, 3, offered)).toBe(2)
  })
  it('with "Alle" keeps the current site, else the last site, else the first', () => {
    expect(singleSiteFor('all', 3, offered, 1)).toBe(1)
    expect(singleSiteFor('all', 3, offered)).toBe(3)
    expect(singleSiteFor('all', 9, offered)).toBe(1)
    expect(singleSiteFor(9, null, offered)).toBe(1)
  })
  it('prefers a site below a picked organisation the page does not offer', () => {
    const within = (site: number, ancestor: number) => ancestor === 10 && site === 3
    expect(singleSiteFor(10, 1, offered, null, within)).toBe(3)
    expect(singleSiteFor(10, 1, offered, 2, within)).toBe(3)
  })
  it('is null only without any site', () => {
    expect(singleSiteFor('all', 3, [])).toBeNull()
  })
})

describe('page components', () => {
  it('header shows title, description, breadcrumb and the actions in order', () => {
    const w = mount(PageHeader, {
      props: { title: 'Notizen', description: 'Notizen an Datenreihen.', breadcrumb: [{ label: 'Betrieb' }], titleId: 't' },
      slots: { actions: '<button class="sec">Export</button>', primary: '<button class="btn-primary">Neue Notiz</button>' },
      global,
    })
    expect(w.get('h1#t').text()).toBe('Notizen')
    expect(w.get('.page-description').text()).toBe('Notizen an Datenreihen.')
    expect(w.get('.page-breadcrumb').text()).toContain('Betrieb')
    expect(w.findAll('.page-actions button').map((b) => b.text())).toEqual(['Export', 'Neue Notiz'])
  })
  it('header without actions has no action area', () => {
    const w = mount(PageHeader, { props: { title: 'X' }, global })
    expect(w.find('.page-actions').exists()).toBe(false)
  })
  it('more menu opens and closes after a choice', async () => {
    const w = mount(PageHeader, { props: { title: 'X' }, slots: { more: '<button role="menuitem">CSV-Import</button>' }, global, attachTo: document.body })
    const toggle = w.get('.more-menu > button')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    await toggle.trigger('click')
    expect(w.find('[role="menu"]').exists()).toBe(true)
    await w.get('[role="menuitem"]').trigger('click')
    expect(w.find('[role="menu"]').exists()).toBe(false)
    w.unmount()
  })
  it('selectable KPI tile is a toggle button', async () => {
    const w = mount(KpiTile, { props: { label: 'Offen', value: 3, selectable: true, pressed: true, variant: 'warn' }, global })
    expect(w.element.tagName).toBe('BUTTON')
    expect(w.attributes('aria-pressed')).toBe('true')
    await w.trigger('click')
    expect(w.emitted('select')).toHaveLength(1)
  })
  it('table count in German', () => {
    i18n.global.locale.value = 'de'
    expect(mount(TableCount, { props: { shown: 19, total: 19 }, global }).text()).toBe('19 Einträge')
    expect(mount(TableCount, { props: { shown: 1, total: 1 }, global }).text()).toBe('1 Eintrag')
    expect(mount(TableCount, { props: { shown: 9, total: 19 }, global }).text()).toBe('9 von 19 Einträgen')
  })
  it('filter chip removes its filter', async () => {
    const w = mount(FilterChip, { props: { label: 'Status', value: 'Offen' }, global })
    expect(w.text()).toContain('Status: Offen')
    await w.get('button').trigger('click')
    expect(w.emitted('remove')).toHaveLength(1)
  })
  it('segmented control switches the value', async () => {
    const Host = defineComponent(() => {
      const view = ref('table')
      return () => h('div', [h(SegmentedControl, { label: 'Ansicht', options: [{ value: 'table', label: 'Tabelle' }, { value: 'chart', label: 'Diagramm' }], modelValue: view.value, 'onUpdate:modelValue': (v: string | number) => (view.value = String(v)) }), h('span', { class: 'v' }, view.value)])
    })
    const w = mount(Host, { global })
    await w.findAll('[role="radio"]')[1].trigger('click')
    expect(w.get('.v').text()).toBe('chart')
    expect(w.findAll('[role="radio"]')[1].attributes('aria-checked')).toBe('true')
  })
  it('empty state with action', () => {
    const w = mount(EmptyState, { slots: { default: 'Noch keine Notizen.', action: '<button>Neue Notiz</button>' }, global })
    expect(w.get('.empty-state-text').text()).toBe('Noch keine Notizen.')
    expect(w.get('.empty-state-action button').text()).toBe('Neue Notiz')
  })
})
