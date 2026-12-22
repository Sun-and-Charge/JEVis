/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { WidgetContext } from '../src/dashboard/context'
import { rankingConfig, rankingView, rawRowKeys, storedDivisors, withDivisor } from '../src/dashboard/ranking'
import { taskList, taskRoute, tasksConfig } from '../src/dashboard/tasks'
import { videoSettings } from '../src/dashboard/video'
import { widgetKind } from '../src/dashboard/widgets'
import RankingWidget from '../src/components/dashboard/RankingWidget.vue'
import TasksWidget from '../src/components/dashboard/TasksWidget.vue'
import { i18n } from '../src/i18n'
import { filterShowing, parseDeepId } from '../src/nav/deepLink'
import { useAuthStore } from '../src/stores/auth'
import ActionPlansView from '../src/views/ActionPlansView.vue'
import MaintenanceView from '../src/views/MaintenanceView.vue'
import { drow, widget } from './fixtures/dashboard'
import { action, actionPlan } from './fixtures/iso'
import { maintenanceEntry } from './fixtures/modules'

/* Tender point 05: dashboard widgets Video, Tasks and Ranking, and the deep links the Tasks widget opens. */

const Stub = defineComponent({ render: () => h('div') })

describe('widget kinds', () => {
  it('maps the three new types', () => {
    expect(widgetKind('Video')).toBe('video')
    expect(widgetKind('Tasks')).toBe('tasks')
    expect(widgetKind('Ranking')).toBe('ranking')
    expect(widgetKind('video')).toBe('empty')
  })
})

describe('video settings', () => {
  it('forces muted autoplay and shows the controls when sound was wanted', () => {
    expect(videoSettings({ objectId: 5, autoplay: true, loop: true, muted: true, controls: false })).toEqual({ objectId: 5, autoplay: true, loop: true, muted: true, controls: false })
    expect(videoSettings({ objectId: 5, autoplay: true, muted: false, controls: false })).toMatchObject({ muted: true, controls: true })
    expect(videoSettings({ objectId: 5, autoplay: false, muted: false, controls: false })).toMatchObject({ muted: false, controls: false })
    expect(videoSettings({ objectId: null }).objectId).toBeNull()
    expect(videoSettings(null)).toEqual({ objectId: null, autoplay: true, loop: true, muted: true, controls: false })
  })
})

describe('ranking', () => {
  const rows = [drow('0-1-Value', { name: 'A', objectId: 1 }), drow('0-2-Value', { name: 'B', objectId: 2 }), drow('0-3-Value', { name: 'C', objectId: 3 })]
  const data = (values: (number | null)[], extra = {}) => ({
    rows: values.map((v, i) => ({ key: rows[i].key, status: v == null ? 'NO_DATA' : 'OK', unit: 'kWh', value: v })),
    ...extra,
  })

  it('normalises the configuration with defaults', () => {
    expect(rankingConfig({})).toMatchObject({ order: 'DESC', top: 0, showAverage: true, colorMode: 'RANK', target: null, goodColor: '#2e7d32', badColor: '#c62828', divisors: [] })
    expect(rankingConfig({ order: 'asc', top: 2.7, colorMode: 'target', target: 5 })).toMatchObject({ order: 'ASC', top: 2, colorMode: 'TARGET', target: 5 })
  })

  it('sorts largest first, entries without value at the end, with ranks, shares and average', () => {
    const v = rankingView(widget('1', 'Ranking', { rows }), data([10, null, 30]))
    expect(v.entries.map((e) => [e.name, e.value, e.rank])).toEqual([
      ['C', 30, 1],
      ['A', 10, 2],
      ['B', null, null],
    ])
    expect(v.entries.map((e) => e.share)).toEqual([1, 10 / 30, 0])
    expect(v.average).toBe(20)
    expect(v.averageShare).toBeCloseTo(20 / 30)
    expect(v.unit).toBe('kWh')
    expect(v.more).toBe(0)
  })

  it('sorts smallest first and keeps only the first n', () => {
    const v = rankingView(widget('1', 'Ranking', { rows, config: { order: 'ASC', top: 2 } }), data([10, 20, 30]))
    expect(v.entries.map((e) => e.name)).toEqual(['A', 'B'])
    expect(v.more).toBe(1)
    expect(v.average).toBe(15)
  })

  it('divides by fixed and row divisors; a missing divisor gives no value', () => {
    const config = {
      divisors: [
        { row: '0-1-Value', objectId: null, attribute: null, value: 100, unit: 'm²', readable: true },
        { row: '0-2-Value', objectId: 77, attribute: 'Value', value: null, unit: 'm²', readable: true },
        { row: '0-3-Value', objectId: 78, attribute: 'Value', value: null, unit: 'm²', readable: true },
      ],
    }
    const d = data([1000, 1000, 1000], {
      divisors: { '0-2-Value': { value: 50, status: 'OK' }, '0-3-Value': { value: 0, status: 'OK' } },
    })
    const v = rankingView(widget('1', 'Ranking', { rows, config }), d)
    expect(v.entries.map((e) => [e.name, e.value, e.unit, e.state])).toEqual([
      ['B', 20, 'kWh/m²', 'OK'],
      ['A', 10, 'kWh/m²', 'OK'],
      ['C', null, 'kWh/m²', 'NO_DIVISOR'],
    ])
  })

  it('colours by rank (low is good), by target and by the row colour', () => {
    const good = '#00ff00'
    const bad = '#ff0000'
    const rank = rankingView(widget('1', 'Ranking', { rows, config: { goodColor: good, badColor: bad } }), data([10, 20, 30]))
    /* DESC: rank 1 is the largest value = bad */
    expect(rank.entries[0].color).toBe(bad)
    expect(rank.entries[2].color).toBe(good)
    const asc = rankingView(widget('1', 'Ranking', { rows, config: { order: 'ASC', goodColor: good, badColor: bad } }), data([10, 20, 30]))
    expect(asc.entries[0].color).toBe(good)
    const target = rankingView(widget('1', 'Ranking', { rows, config: { colorMode: 'TARGET', target: 20, goodColor: good, badColor: bad } }), data([10, 20, 30]))
    expect(target.entries.map((e) => [e.value, e.color])).toEqual([
      [30, bad],
      [20, good],
      [10, good],
    ])
    const single = rankingView(widget('1', 'Ranking', { rows: [drow('0-1-Value', { color: '#123456' })], config: { colorMode: 'SINGLE' } }), data([10]))
    expect(single.entries[0].color).toBe('#123456')
  })

  it('keys stored rows like the server and keeps the divisors of existing rows', () => {
    const keys = rawRowKeys([{ chartId: -1, chartData: [{ id: 5, attributeString: 'Value' }, { id: 6, attributeString: 'Value' }, { id: 5, attributeString: 'Value' }] }])
    expect(keys).toEqual(['-1-5-Value', '-1-6-Value', '-1-5-Value-2'])
    const stored = [
      { row: '-1-6-Value', objectID: '77', attribute: 'Value', value: null, unit: 'm²' },
      { row: 'gone', objectID: null, attribute: null, value: 3, unit: null },
    ]
    expect(storedDivisors(stored, keys)).toEqual([{ row: '-1-6-Value', objectID: '77', attribute: 'Value', value: null, unit: 'm²' }])
    const next = withDivisor(stored, keys, '-1-5-Value', { objectID: null, attribute: null, value: 120, unit: 'm²' })
    expect(next.map((d) => d.row)).toEqual(['-1-5-Value', '-1-6-Value'])
    expect(withDivisor(next, keys, '-1-6-Value', null).map((d) => d.row)).toEqual(['-1-5-Value'])
    /* an entry without row and number is not stored */
    expect(withDivisor([], keys, '-1-5-Value', { objectID: null, attribute: null, value: null, unit: 'm²' })).toEqual([])
  })
})

describe('tasks', () => {
  it('normalises the configuration', () => {
    expect(tasksConfig({})).toEqual({
      sources: ['ACTION', 'NONCONFORMITY', 'MAINTENANCE', 'APPOINTMENT', 'READING'],
      objectId: null,
      status: 'DUE',
      days: 14,
      limit: 10,
      showSite: true,
      showResponsible: true,
    })
    expect(tasksConfig({ sources: ['action', 'X'], status: 'overdue', objectId: 9, limit: 0, showSite: false })).toMatchObject({
      sources: ['ACTION'],
      status: 'OVERDUE',
      objectId: 9,
      limit: 1,
      showSite: false,
    })
  })

  it('opens the entry in its module', () => {
    expect(taskRoute({ kind: 'ACTION', id: 5, planId: 2, link: { name: 'actionPlans', query: { plan: 2, id: 5 } } })).toEqual({ name: 'actionPlans', query: { plan: '2', id: '5' } })
    expect(taskRoute({ kind: 'NONCONFORMITY', id: 5, planId: 3, link: null })).toEqual({ name: 'nonconformities', query: { id: '5', plan: '3' } })
    expect(taskRoute({ kind: 'MAINTENANCE', id: 8 })).toEqual({ name: 'maintenance', query: { id: '8' } })
    expect(taskRoute({ kind: 'APPOINTMENT', id: 9, link: { name: 'elsewhere', query: {} } })).toEqual({ name: 'appointments', query: { id: '9' } })
    expect(taskRoute({ kind: 'READING', id: 4 })).toEqual({ name: 'readings', query: { round: '4' } })
    expect(taskRoute({ kind: 'OTHER', id: 4 })).toBeNull()
  })

  it('counts the entries not shown', () => {
    expect(taskList({ tasks: { items: [{ kind: 'ACTION', id: 1, title: 'x', overdue: false }], total: 4 } }).more).toBe(3)
    expect(taskList(undefined)).toEqual({ items: [], more: 0 })
  })
})

describe('deep link helpers', () => {
  it('parses ids', () => {
    expect(parseDeepId('12')).toBe(12)
    expect(parseDeepId(['7'])).toBe(7)
    expect(parseDeepId('0')).toBeNull()
    expect(parseDeepId('x')).toBeNull()
    expect(parseDeepId(undefined)).toBeNull()
  })

  it('relaxes a filter step by step until it shows the entry', () => {
    const f = { text: 'abc', site: 1 as number | 'all', status: 'open' }
    expect(filterShowing(f, [{ text: '' }, { site: 2 }, { status: 'all' }], () => true)).toEqual(f)
    expect(filterShowing(f, [{ text: '' }, { site: 2 }, { status: 'all' }], (x) => x.site === 2)).toEqual({ text: '', site: 2, status: 'open' })
    expect(filterShowing(f, [{ text: '' }, { site: 2 }, { status: 'all' }], () => false)).toEqual({ text: '', site: 2, status: 'all' })
  })
})

function ctx(): WidgetContext {
  return {
    dashboardId: 7,
    locale: 'de',
    scale: 1,
    values: new Map(),
    data: null,
    state: { timeFrame: 'P1D', date: null, from: null, to: null } as never,
    shown: null,
    chart: {} as never,
    now: Date.parse('2026-12-22T10:00:00Z'),
  }
}

function router() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/actionplans', name: 'actionPlans', component: Stub },
      { path: '/nonconformities', name: 'nonconformities', component: Stub },
      { path: '/maintenance', name: 'maintenance', component: Stub },
      { path: '/appointments', name: 'appointments', component: Stub },
      { path: '/readings', name: 'readings', component: Stub },
      { path: '/password', name: 'password', component: Stub },
      { path: '/login', name: 'login', component: Stub },
    ],
  })
}

describe('widget components', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    i18n.global.locale.value = 'de'
  })

  it('lists tasks with links, overdue marks and the rest count', async () => {
    const r = router()
    await r.push('/')
    const data = {
      tasks: {
        items: [
          { kind: 'ACTION', id: 5, planId: 2, number: 'MW 005', title: 'Replace pump', due: '2026-12-01', overdue: true, responsible: 'Team A', site: { id: 1, name: 'Site A' }, link: { name: 'actionPlans', query: { plan: 2, id: 5 } } },
          { kind: 'READING', id: 9, title: 'Round 1', detail: '3/5', due: '2026-12-30', overdue: false },
        ],
        total: 5,
      },
    }
    const w = mount(TasksWidget, { props: { widget: widget('1', 'Tasks', { config: { showResponsible: false } }), data, ctx: ctx() }, global: { plugins: [r, i18n] } })
    const items = w.findAll('li')
    expect(items).toHaveLength(2)
    expect(items[0].classes()).toContain('overdue')
    expect(items[0].text()).toContain('MW 005 Replace pump')
    expect(items[0].text()).toContain('überfällig seit')
    expect(items[0].text()).toContain('Site A')
    expect(items[0].text()).not.toContain('Team A')
    expect(items[0].find('a').attributes('href')).toBe('/actionplans?plan=2&id=5')
    expect(items[1].find('a').attributes('href')).toBe('/readings?round=9')
    expect(items[1].text()).toContain('3/5')
    expect(w.text()).toContain('+ 3 weitere')
    const empty = mount(TasksWidget, { props: { widget: widget('1', 'Tasks'), data: { tasks: { items: [], total: 0 } }, ctx: ctx() }, global: { plugins: [r, i18n] } })
    expect(empty.text()).toContain('Keine offenen Aufgaben')
  })

  it('draws the ranking with values, dash for missing ones and the average', () => {
    const rows = [drow('0-1-Value', { name: 'A' }), drow('0-2-Value', { name: 'B' })]
    const data = { rows: [{ key: '0-1-Value', status: 'OK', unit: 'kWh', value: 1500 }, { key: '0-2-Value', status: 'NO_DATA', unit: 'kWh', value: null }] }
    const w = mount(RankingWidget, { props: { widget: widget('1', 'Ranking', { rows, decimals: 0 }), data, ctx: ctx() }, global: { plugins: [i18n] } })
    const items = w.findAll('li')
    expect(items[0].text()).toContain('A')
    expect(items[0].find('.value').text().replace(/\s+/g, ' ')).toBe('1.500 kWh')
    expect(items[1].find('.value').text()).toContain('–')
    expect(w.text()).toContain('Mittelwert 1.500 kWh')
    expect(w.find('.avg').exists()).toBe(true)
  })
})

describe('deep links of the module lists', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    i18n.global.locale.value = 'de'
    window.localStorage.clear()
  })

  async function mountAt(component: unknown, path: string, get: ReturnType<typeof vi.fn>) {
    Object.assign(useAuthStore().http, { get })
    const r = router()
    await r.push(path)
    const wrapper = mount(component as never, { global: { plugins: [r, i18n] }, attachTo: document.body })
    await flushPromises()
    await flushPromises()
    return wrapper
  }

  it('maintenance: shows a done entry hidden by the default filter and opens it', async () => {
    const get = vi.fn(async () => ({ entries: [maintenanceEntry(1), maintenanceEntry(2, { title: 'Finished', status: 'DONE', active: false })] }))
    const w = await mountAt(MaintenanceView, '/maintenance?id=2', get)
    expect(w.text()).toContain('Finished')
    expect(document.getElementById('mt-d-2') ?? document.getElementById('mt-c-2')).not.toBeNull()
    w.unmount()
  })

  it('action plan: selects the plan and opens the item', async () => {
    const get = vi.fn(async () => ({
      today: '2026-11-06',
      plans: [actionPlan(1, [action(1, { title: 'First' })]), actionPlan(2, [action(5, { title: 'Wanted action', description: 'Wanted text' })])],
    }))
    const w = await mountAt(ActionPlansView, '/actionplans?plan=2&id=5', get)
    expect((w.find('#actions-plan').element as HTMLSelectElement).value).toBe('2')
    const detail = document.getElementById('actions-d-5') ?? document.getElementById('actions-c-5')
    expect(detail?.textContent).toContain('Wanted text')
    w.unmount()
  })
})
