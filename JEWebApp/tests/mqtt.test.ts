/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { HttpError } from '../src/api/http'
import type { DataSourceDetail as Detail } from '../src/api/datasources'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { clearClassIcons } from '../src/admin/classIcons'
import {
  browseErrorText,
  browseResultOf,
  browseSeconds,
  channelPrefill,
  dataTopic,
  filterProblem,
  isMqttSource,
  prefillDrafts,
  topicName,
  valueText,
} from '../src/admin/mqtt'
import AdminDataSourcesView from '../src/views/AdminDataSourcesView.vue'
import NewChannelDialog from '../src/components/datasources/NewChannelDialog.vue'
import ObjectPickerDialog from '../src/components/objects/ObjectPickerDialog.vue'

/* MQTT topic browser on the data source page with a mocked API; neutral placeholder topics. */

const t = (key: string) => key

describe('mqtt helpers', () => {
  it('knows the MQTT sources', () => {
    expect(isMqttSource('MQTT Broker')).toBe(true)
    expect(isMqttSource('OPC UA Server')).toBe(false)
    expect(isMqttSource(null)).toBe(false)
  })

  it('checks topic filters as the server does', () => {
    expect(filterProblem('#')).toBeNull()
    expect(filterProblem('')).toBeNull()
    expect(filterProblem('werk/+/strom')).toBeNull()
    expect(filterProblem('werk/halle1/#')).toBeNull()
    expect(filterProblem('werk/#/strom')).toBe('datasources.mqtt.problem.hash')
    expect(filterProblem('werk/halle#')).toBe('datasources.mqtt.problem.hash')
    expect(filterProblem('werk/hal+le')).toBe('datasources.mqtt.problem.plus')
  })

  it('limits the seconds to 1 … 30', () => {
    expect(browseSeconds(5)).toBe(5)
    expect(browseSeconds('12')).toBe(12)
    expect(browseSeconds(0)).toBe(1)
    expect(browseSeconds(120)).toBe(30)
    expect(browseSeconds('')).toBe(5)
    expect(browseSeconds('x')).toBe(5)
  })

  it('turns Sparkplug births into data topics', () => {
    expect(dataTopic('spBv1.0/Werk/NBIRTH/edge1')).toBe('spBv1.0/Werk/NDATA/edge1')
    expect(dataTopic('spBv1.0/Werk/DBIRTH/edge1/z1')).toBe('spBv1.0/Werk/DDATA/edge1/z1')
    expect(dataTopic('spBv1.0/Werk/DDATA/edge1/z1')).toBe('spBv1.0/Werk/DDATA/edge1/z1')
    expect(dataTopic('werk/NBIRTH/x/y')).toBe('werk/NBIRTH/x/y')
    expect(topicName('werk/halle1/strom')).toBe('strom')
    expect(topicName('werk/halle1/')).toBe('halle1')
  })

  it('prefills the new channel for a topic, a path and a metric', () => {
    expect(channelPrefill({ kind: 'topic', topic: 'werk/halle1/temp' })).toEqual({ className: 'MQTT Channel', name: 'temp', attributes: { Topic: 'werk/halle1/temp', Format: 'PLAIN' } })
    expect(channelPrefill({ kind: 'path', topic: 'werk/halle1/strom', path: 'ENERGY.Total' })).toEqual({
      className: 'MQTT Channel',
      name: 'strom ENERGY.Total',
      attributes: { Topic: 'werk/halle1/strom', Format: 'JSON', 'Value Path': 'ENERGY.Total' },
    })
    expect(channelPrefill({ kind: 'metric', topic: 'spBv1.0/Werk/DBIRTH/edge1/z1', metric: 'Halle1/Strom' })).toEqual({
      className: 'MQTT Channel',
      name: 'Halle1/Strom',
      attributes: { Topic: 'spBv1.0/Werk/DDATA/edge1/z1', Format: 'SPARKPLUG_B', 'Sparkplug Metric': 'Halle1/Strom' },
    })
  })

  it('fills only the fields the class has', () => {
    const prefill = channelPrefill({ kind: 'path', topic: 'a/b', path: 'x' })
    expect(prefillDrafts({ Topic: '', Format: '', 'Minimum Interval': '' }, ['Topic', 'Format', 'Minimum Interval'], prefill)).toEqual({ Topic: 'a/b', Format: 'JSON', 'Minimum Interval': '' })
    expect(prefillDrafts({ Topic: '' }, ['Topic'], null)).toEqual({ Topic: '' })
  })

  it('reads the answer tolerantly', () => {
    const r = browseResultOf({
      filter: 'werk/#',
      seconds: 3,
      messages: 4,
      more: true,
      topics: [{ topic: 'werk/a', count: 2, payload: '1', format: 'PLAIN', numeric: 1, paths: [{ path: 'x', value: 1 }, { value: 2 }], metrics: [{ name: 'm', value: true, type: 'boolean' }, {}] }, { count: 1 }, null],
    })
    expect(r.filter).toBe('werk/#')
    expect(r.more).toBe(true)
    expect(r.topics).toHaveLength(1)
    expect(r.topics[0].paths).toEqual([{ path: 'x', value: 1 }])
    expect(r.topics[0].metrics).toEqual([{ name: 'm', value: true, type: 'boolean' }])
    expect(r.topics[0].encoding).toBe('utf8')
    expect(browseResultOf(null)).toEqual({ filter: '#', seconds: 5, messages: 0, more: false, topics: [] })
    expect(browseResultOf({ topics: [{ topic: 'a', format: 'XML', numeric: 'x' }] }).topics[0]).toMatchObject({ format: 'PLAIN', numeric: null })
  })

  it('shows values and errors', () => {
    expect(valueText(1234.5, 'de-DE')).toBe('1.234,5')
    expect(valueText(true)).toBe('true')
    expect(valueText(null)).toBe('–')
    const fallback = () => 'allgemein'
    expect(browseErrorText(new HttpError(502, JSON.stringify({ code: 'MQTT_CONNECT', message: 'Connection to mqtt://broker.example:1883 failed: refused' })), t, fallback)).toBe(
      'datasources.mqtt.error.MQTT_CONNECT (Connection to mqtt://broker.example:1883 failed: refused)',
    )
    expect(browseErrorText(new HttpError(403, JSON.stringify({ code: 'RIGHTS', message: 'No write right on this data source' })), t, fallback)).toBe('datasources.mqtt.error.RIGHTS')
    expect(browseErrorText(new HttpError(500, ''), t, fallback)).toBe('allgemein')
  })
})

/* ---------- the dialog on the data source page ---------- */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []
const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : ''))

function broker(over: Partial<Detail> = {}): Detail {
  return {
    id: 200,
    name: 'Broker Halle',
    className: 'MQTT Broker',
    classLabel: 'MQTT-Broker',
    path: ['Musterwerk', 'Datenquellen'],
    enabled: true,
    manualTrigger: false,
    hasManualTrigger: true,
    cycleMs: 60_000,
    timezone: 'Europe/Berlin',
    lastRun: null,
    lastRunState: null,
    lastRunMessage: null,
    nextRun: null,
    latestReportedHours: 24,
    channels: { total: 0, overdue: 0, withoutTarget: 0 },
    canWrite: true,
    targets: [],
    ...over,
  }
}

const MQTT_CHANNEL = {
  name: 'MQTT Channel',
  label: 'MQTT-Kanal',
  targetAttribute: 'Target ID',
  canCreate: true,
  fields: [
    { name: 'Topic', label: 'Topic', editor: 'text', value: null },
    {
      name: 'Format',
      label: 'Format',
      editor: 'dynamicEnum',
      value: null,
      options: [
        { value: 'PLAIN', label: 'Einfacher Wert' },
        { value: 'JSON', label: 'JSON' },
        { value: 'SPARKPLUG_B', label: 'Sparkplug B' },
      ],
    },
    { name: 'Value Path', label: 'Wertpfad', editor: 'text', value: null },
    { name: 'Sparkplug Metric', label: 'Sparkplug-Metrik', editor: 'text', value: null },
  ],
}

const ANSWER = {
  filter: 'werk/#',
  seconds: 2,
  messages: 3,
  more: false,
  topics: [
    { topic: 'werk/halle1/status', count: 1, retained: true, payload: 'ON', encoding: 'utf8', truncated: false, format: 'PLAIN', numeric: null, paths: [], metrics: [] },
    {
      topic: 'werk/halle1/strom',
      count: 2,
      retained: false,
      payload: '{"ENERGY":{"Total":1234.5}}',
      encoding: 'utf8',
      truncated: false,
      format: 'JSON',
      numeric: null,
      paths: [{ path: 'ENERGY.Total', value: 1234.5 }],
      metrics: [],
    },
  ],
}

async function mountDetail(detail: Detail, post: Fn) {
  const get = vi.fn(async (p: string) => {
    if (p === '/web/admin/datasources/200') return detail
    if (p === '/web/admin/objects/200/target-classes') return [MQTT_CHANNEL, { name: 'MQTT Channel Directory', label: 'MQTT-Kanäle', canCreate: true, fields: [] }]
    if (p === '/web/admin/units') return []
    if (p === '/web/admin/scope') return { sysAdmin: false, sites: [] }
    if (p.startsWith('/web/admin/tree')) return []
    throw new Error('unexpected GET ' + p)
  })
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'admin' }
  Object.assign(auth.http, {
    get: (p: string, ...rest: unknown[]) => (get as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest),
    post: (p: string, ...rest: unknown[]) => (post as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest),
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/admin/objects/:id(\\d+)?', name: 'adminObjects', component: Stub },
      { path: '/admin/datasources/:id(\\d+)?', name: 'adminDataSources', component: Stub },
      { path: '/admin/import', name: 'adminImport', component: Stub },
    ],
  })
  await router.push('/admin/datasources/200')
  const wrapper = mount(AdminDataSourcesView as never, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

const dialog = () => document.body.querySelector<HTMLElement>('[role="dialog"]')

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
  clearClassIcons()
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

describe('topic browser dialog', () => {
  it('is offered on MQTT Broker sources with write right only', async () => {
    let wrapper = await mountDetail(broker({ canWrite: false }), vi.fn())
    expect(wrapper.find('[data-action="mqtt-topics"]').exists()).toBe(false)
    wrapper.unmount()
    mounted.pop()
    wrapper = await mountDetail(broker({ className: 'OPC UA Server' }), vi.fn())
    expect(wrapper.find('[data-action="mqtt-topics"]').exists()).toBe(false)
    wrapper.unmount()
    mounted.pop()
    wrapper = await mountDetail(broker(), vi.fn())
    expect(wrapper.find('[data-action="mqtt-topics"]').text()).toBe('Topics anzeigen')
  })

  it('browses and opens the new channel filled in', async () => {
    const post = vi.fn(async (p: string) => {
      if (p === '/web/admin/datasources/200/mqtt/browse') return ANSWER
      if (p === '/web/admin/objects/200/target-object') return { object: { id: 210, name: 'strom ENERGY.Total' }, row: { id: 300, name: 'strom ENERGY.Total' } }
      throw new Error('unexpected POST ' + p)
    })
    const wrapper = await mountDetail(broker(), post)
    await wrapper.find('[data-action="mqtt-topics"]').trigger('click')
    await flushPromises()
    let d = dialog()!
    expect(d.textContent).toContain('MQTT-Topics von Broker Halle')
    const filter = d.querySelector<HTMLInputElement>('input[type="text"]')!
    filter.value = 'werk/#/x'
    filter.dispatchEvent(new Event('input'))
    await flushPromises()
    expect(d.querySelector('.iso-field-error')!.textContent).toBe('# darf nur allein als letzte Ebene stehen.')
    filter.value = 'werk/#'
    filter.dispatchEvent(new Event('input'))
    const seconds = d.querySelector<HTMLInputElement>('input[type="number"]')!
    seconds.value = '2'
    seconds.dispatchEvent(new Event('input'))
    await flushPromises()
    d.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/datasources/200/mqtt/browse', { filter: 'werk/#', seconds: 2 })
    const rows = d.querySelectorAll('tr.mqtt-topic')
    expect(rows).toHaveLength(2)
    expect(rows[0].textContent).toContain('gespeichert (retained)')
    expect(rows[0].querySelector('[data-pick="topic"]')!.textContent!.trim()).toBe('als Text übernehmen')
    expect(rows[1].querySelector('[data-pick="path"]')!.textContent).toContain('ENERGY.Total')
    expect(rows[1].querySelector('[data-pick="path"]')!.textContent).toContain('1.234,5')

    ;(rows[1].querySelector('[data-pick="path"]') as HTMLElement).click()
    await flushPromises()
    d = dialog()!
    const dlg = wrapper.findComponent(NewChannelDialog)
    expect(dlg.exists()).toBe(true)
    expect(document.body.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    const classSelect = d.querySelectorAll<HTMLSelectElement>('select')[1]
    expect(classSelect.value).toBe('MQTT Channel')
    expect(d.querySelector<HTMLInputElement>('input[type="text"]')!.value).toBe('strom ENERGY.Total')
    expect(d.querySelector<HTMLInputElement>('[data-attribute="Topic"] input')!.value).toBe('werk/halle1/strom')
    expect(d.querySelector<HTMLInputElement>('[data-attribute="Value Path"] input')!.value).toBe('ENERGY.Total')

    ;(d.querySelector('[data-action="folder"]') as HTMLElement).click()
    await flushPromises()
    dlg.findComponent(ObjectPickerDialog).vm.$emit('pick', { id: 40, name: 'Zähler', parentName: null, attribute: null })
    await flushPromises()
    d.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/objects/200/target-object', {
      className: 'MQTT Channel',
      name: 'strom ENERGY.Total',
      attributes: { Topic: 'werk/halle1/strom', Format: 'JSON', 'Value Path': 'ENERGY.Total' },
      row: { parent: 40, name: 'strom ENERGY.Total', cleanData: true },
    })
  })

  it('shows a failed connection with the server message', async () => {
    const post = vi.fn(async () => {
      throw new HttpError(502, JSON.stringify({ code: 'MQTT_CONNECT', message: 'Connection to mqtt://broker.example:1883 failed: refused' }))
    })
    const wrapper = await mountDetail(broker(), post)
    await wrapper.find('[data-action="mqtt-topics"]').trigger('click')
    await flushPromises()
    const d = dialog()!
    d.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/datasources/200/mqtt/browse', { filter: '#', seconds: 5 })
    expect(d.querySelector('.alert-error')!.textContent!.trim()).toBe('Verbindung zum Broker fehlgeschlagen (Connection to mqtt://broker.example:1883 failed: refused)')
  })
})
