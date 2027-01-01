/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter, type Router } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { HttpError } from '../src/api/http'
import type { DataSource, DataSourceDetail as Detail, UploadedFile } from '../src/api/datasources'
import type { ObjectDetail } from '../src/api/objects'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { useNavigationStore } from '../src/stores/navigation'
import { clearClassIcons } from '../src/admin/classIcons'
import AdminDataSourcesView from '../src/views/AdminDataSourcesView.vue'
import AdminImportView from '../src/views/AdminImportView.vue'
import ObjectForm from '../src/components/objects/ObjectForm.vue'
import ObjectPickerDialog from '../src/components/objects/ObjectPickerDialog.vue'
import NewChannelDialog from '../src/components/datasources/NewChannelDialog.vue'

/* E10.4 data sources, channel mapping and CSV import with a mocked API; neutral placeholder data. */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []

const SCOPE = { sysAdmin: false, sites: [{ id: 1, name: 'Musterwerk', className: 'Organization', groupDirectory: null, userDirectory: null, canManage: true }] }

function source(over: Partial<DataSource> = {}): DataSource {
  return {
    id: 100,
    name: 'Quelle A',
    className: 'OPC UA Server',
    classLabel: 'OPC-UA-Server',
    path: ['Musterwerk', 'Datenquellen'],
    enabled: true,
    manualTrigger: false,
    hasManualTrigger: true,
    cycleMs: 900_000,
    timezone: 'Europe/Berlin',
    lastRun: '2026-12-01T10:00:00Z',
    lastRunState: 'OK',
    lastRunMessage: null,
    nextRun: '2026-12-01T10:15:00Z',
    latestReportedHours: 24,
    channels: { total: 3, overdue: 1, withoutTarget: 1 },
    canWrite: true,
    ...over,
  }
}

function detail(over: Partial<Detail> = {}): Detail {
  return {
    ...source(),
    ...over,
    targets: [
      { id: 11, name: 'Kanal 1', className: 'OPC UA Channel', classLabel: 'OPC-UA-Kanal', channel: { id: 11, name: 'Kanal 1' }, path: ['Kanäle', 'Kanal 1'], lastReadout: '2026-12-01T09:00:00Z', overdue: false, targets: [{ id: 50, attribute: 'Value', name: 'Zähler 1', path: ['Musterwerk', 'Zähler 1'] }], canWrite: true },
      { id: 12, name: 'Kanal 2', className: 'OPC UA Channel', channel: { id: 12, name: 'Kanal 2' }, path: ['Kanäle', 'Kanal 2'], lastReadout: null, overdue: true, targets: [{ id: 77, missing: true }], canWrite: true },
      { id: 13, name: 'Kanal 3', className: 'OPC UA Channel', channel: { id: 13, name: 'Kanal 3' }, path: ['Kanäle', 'Kanal 3'], lastReadout: null, overdue: false, targets: [], canWrite: false },
    ],
  }
}

function objectDetail(id: number, attributes: ObjectDetail['attributes'], over: Partial<ObjectDetail> = {}): ObjectDetail {
  return {
    object: { id, name: 'Objekt ' + id, jevisClass: 'Data', classLabel: 'Daten', hasChildren: false, canWrite: true, canCreate: true, canDelete: true, parent: { id: 1, name: 'Musterwerk' } },
    attributes,
    version: 'v' + id,
    canWrite: true,
    canDelete: true,
    canCreate: true,
    ...over,
  }
}

/* every request carries the app's language (`lang`); the mocks get the path without it */
const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : ''))

function getMock(extra: Record<string, unknown> = {}) {
  return vi.fn(async (p: string) => {
    if (p in extra) {
      const answer = extra[p]
      if (answer instanceof Error) throw answer
      return typeof answer === 'function' ? (answer as () => unknown)() : answer
    }
    if (p === '/web/admin/scope') return SCOPE
    if (p.startsWith('/web/admin/tree')) return []
    throw new Error('unexpected GET ' + p)
  })
}

function install(http: Partial<Record<'get' | 'post' | 'put' | 'postForm' | 'getBlob', Fn>>) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'admin' }
  const wrapped: Record<string, unknown> = {}
  for (const [k, fn] of Object.entries(http)) wrapped[k] = (p: string, ...rest: unknown[]) => (fn as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest)
  Object.assign(auth.http, wrapped)
}

function makeRouter(): Router {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/admin/objects/:id(\\d+)?', name: 'adminObjects', component: Stub },
      { path: '/admin/datasources/:id(\\d+)?', name: 'adminDataSources', component: Stub },
      { path: '/admin/import', name: 'adminImport', component: Stub },
    ],
  })
}

async function mountView<C>(component: C, path: string, http: Partial<Record<'get' | 'post' | 'put' | 'postForm' | 'getBlob', Fn>>) {
  install(http)
  const router = makeRouter()
  await router.push(path)
  const wrapper = mount(component as never, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return { wrapper, router }
}

const dialog = () => document.body.querySelector<HTMLElement>('[role="dialog"]')
const buttonByText = (root: ParentNode, text: string) => Array.from(root.querySelectorAll('button')).find((b) => b.textContent!.trim() === text)

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
  clearClassIcons()
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

describe('data source list', () => {
  it('shows state, runs, cycle and channels', async () => {
    const get = getMock({ '/web/admin/datasources': { sources: [source(), source({ id: 101, name: 'Quelle B', hasManualTrigger: false, lastRunState: 'ERROR', lastRunMessage: 'Verbindung abgelehnt', enabled: false, channels: { total: 2, overdue: 0, withoutTarget: 0 } }), source({ id: 102, name: 'Quelle C', lastRunState: null, canWrite: false })] } })
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources', { get })
    const rows = wrapper.findAll('tr.ds-row')
    expect(rows).toHaveLength(3)
    expect(rows[0].find('.ds-state').text()).toBe('OK')
    expect(rows[0].text()).toContain('alle 15 Minuten')
    expect(rows[0].find('.ds-overdue').text()).toBe('1 überfällig')
    expect(rows[0].find('.ds-without').text()).toBe('1 ohne Ziel')
    expect(rows[0].find('th').text()).toContain('Musterwerk › Datenquellen')
    expect(rows[1].find('.ds-state').text()).toBe('Fehler')
    expect(rows[1].find('.ds-error-text').text()).toBe('Verbindung abgelehnt')
    await rows[1].find('.more-menu > button').trigger('click')
    expect(rows[1].find('[data-action="enabled"]').text()).toBe('Aktivieren')
    expect(rows[2].find('.ds-state').text()).toBe('–')
    expect(rows[2].find('[data-action="trigger"]').exists()).toBe(false)
    expect(rows[1].find('[data-action="trigger"]').exists()).toBe(false)
    expect(rows[2].find('[data-action="open"]').attributes('href')).toBe('/admin/objects/102')
  })

  it('fetches now and shows that it runs in the next cycle', async () => {
    const get = getMock({ '/web/admin/datasources': { sources: [source()] } })
    const post = vi.fn(async () => ({ manualTrigger: true }))
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources', { get, post })
    await wrapper.find('[data-action="trigger"]').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/datasources/100/trigger', {})
    expect(wrapper.find('.ds-note[role="status"]').text()).toBe('Wird im nächsten Zyklus abgerufen.')
    expect(wrapper.text()).toContain('Abruf angefordert')
  })

  it('disables a source with the version of "Enabled"', async () => {
    const get = getMock({
      '/web/admin/datasources': { sources: [source()] },
      '/web/admin/objects/100': objectDetail(100, [{ name: 'Enabled', editor: 'boolean', value: true, version: 'f-en' }]),
    })
    const put = vi.fn(async () => ({}))
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources', { get, put })
    /* Aktivieren / Deaktivieren is in the row's "⋯" menu */
    await wrapper.find('tr.ds-row .more-menu > button').trigger('click')
    const btn = wrapper.find('[data-action="enabled"]')
    expect(btn.text()).toBe('Deaktivieren')
    await btn.trigger('click')
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/objects/100/attributes/Enabled', { value: false, version: 'f-en' })
    await wrapper.find('tr.ds-row .more-menu > button').trigger('click')
    expect(wrapper.find('[data-action="enabled"]').text()).toBe('Aktivieren')
    expect(wrapper.find('tr.ds-row').classes()).toContain('adm-disabled')
  })

  it('shows a refused write at the row', async () => {
    const get = getMock({ '/web/admin/datasources': { sources: [source()] } })
    const post = vi.fn(async () => {
      throw new HttpError(403, '')
    })
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources', { get, post })
    await wrapper.find('[data-action="trigger"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('tr.ds-row [role="alert"]').exists()).toBe(true)
  })

  it('opens the detail with a click on the row', async () => {
    const get = getMock({ '/web/admin/datasources': { sources: [source()] }, '/web/admin/datasources/100': detail() })
    const { wrapper, router } = await mountView(AdminDataSourcesView, '/admin/datasources', { get })
    await wrapper.find('tr.ds-row td').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/admin/datasources/100')
    expect(wrapper.find('.ds-channel-table').exists()).toBe(true)
  })
})

describe('data source detail', () => {
  it('lists the channels with targets, readout and overdue', async () => {
    const get = getMock({ '/web/admin/datasources/100': detail() })
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources/100', { get })
    expect(wrapper.find('h1').text()).toMatch(/^Quelle A/)
    const rows = wrapper.findAll('.ds-channel-table tbody tr')
    expect(rows).toHaveLength(3)
    expect(rows[0].find('.ds-targets a').text()).toBe('Zähler 1')
    expect(rows[0].find('.ds-targets a').attributes('href')).toBe('/admin/objects/50')
    expect(rows[0].text()).toContain('Kanäle › Kanal 1')
    expect(rows[1].find('.ds-overdue-badge').text()).toBe('überfällig')
    expect(rows[1].find('.ds-targets').text()).toBe('Ziel 77 fehlt')
    expect(rows[2].find('.ds-targets').text()).toBe('ohne Ziel')
    expect(rows[2].find('[data-action="target"]').exists()).toBe(false)
  })

  it('lists the files with parser errors and downloads a copy', async () => {
    const get = getMock({
      '/web/admin/datasources/100': detail({
        lastFailedFile: '2026-12-15T08:00:00.000+01:00',
        failedFiles: [
          { channel: { id: 21, name: 'Kanal 1' }, ts: '2026-12-15T08:00:00.000+01:00', name: 'tag-2.csv', info: 'Datei: tag-2.csv · 80 Bytes · def', errors: 'Zeile 4: Datum/Zeit nicht lesbar' },
        ],
      }),
    })
    const getBlob = vi.fn(async (_path: string) => new Blob(['a;b']))
    const created: string[] = []
    const createUrl = vi.spyOn(URL, 'createObjectURL').mockImplementation(() => (created.push('blob:1'), 'blob:1'))
    const revoke = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})
    try {
      const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources/100', { get, getBlob })
      const rows = wrapper.findAll('.ds-failed-table tbody tr')
      expect(rows).toHaveLength(1)
      expect(rows[0].text()).toContain('tag-2.csv')
      expect(rows[0].find('.ds-failed-errors').text()).toBe('Zeile 4: Datum/Zeit nicht lesbar')
      expect(rows[0].find('a').attributes('href')).toBe('/admin/objects/21')
      await rows[0].find('[data-action="download-failed"]').trigger('click')
      await flushPromises()
      expect(getBlob.mock.calls[0][0]).toBe('/web/admin/objects/21/attributes/Failed%20Files/file?ts=2026-12-15T08%3A00%3A00.000%2B01%3A00')
      expect(created).toHaveLength(1)
    } finally {
      createUrl.mockRestore()
      revoke.mockRestore()
    }
  })

  it('says when no file had parser errors', async () => {
    const get = getMock({ '/web/admin/datasources/100': detail() })
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources/100', { get })
    expect(wrapper.find('.ds-failed-table').exists()).toBe(false)
    expect(wrapper.find('.ds-failed-none').text()).toBe('Keine in den letzten 90 Tagen.')
  })

  it('changes the target with the generic attribute write', async () => {
    let calls = 0
    const get = getMock({
      '/web/admin/datasources/100': () => {
        calls++
        return detail()
      },
      '/web/admin/objects/11': objectDetail(11, [{ name: 'Node ID', editor: 'text', value: 'ns=2;s=A' }, { name: 'Target', editor: 'attributeTarget', value: '50:Value', version: 'f-target' }]),
    })
    const put = vi.fn(async () => ({}))
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources/100', { get, put })
    await wrapper.findAll('[data-action="target"]')[0].trigger('click')
    await flushPromises()
    const picker = wrapper.findComponent(ObjectPickerDialog)
    expect(picker.exists()).toBe(true)
    expect(dialog()!.textContent).toContain('Ziel für „Kanal 1“ wählen')
    picker.vm.$emit('pick', { id: 60, name: 'Zähler 2', parentName: null, attribute: 'Value' })
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/objects/11/attributes/Target', { value: '60:Value', version: 'f-target' })
    expect(wrapper.find('[role="status"].alert-ok').text()).toBe('Das Ziel von „Kanal 1“ ist gespeichert.')
    expect(calls).toBe(2)
  })

  it('writes the target attribute the server names', async () => {
    const d = detail()
    d.targets[0] = { ...d.targets[0], targetAttribute: 'Target ID', targetValue: '50' }
    const get = getMock({
      '/web/admin/datasources/100': d,
      '/web/admin/objects/11': objectDetail(11, [{ name: 'Target', editor: 'text', value: '', version: 'f-a' }, { name: 'Target ID', editor: 'text', value: '50', version: 'f-b' }]),
    })
    const put = vi.fn(async () => ({}))
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources/100', { get, put })
    await wrapper.findAll('[data-action="target"]')[0].trigger('click')
    await flushPromises()
    wrapper.findComponent(ObjectPickerDialog).vm.$emit('pick', { id: 60, name: 'Zähler 2', parentName: null, attribute: 'Value' })
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/objects/11/attributes/Target%20ID', { value: '60:Value', version: 'f-b' })
  })

  it('shows a conflict of the target write', async () => {
    const get = getMock({
      '/web/admin/datasources/100': detail(),
      '/web/admin/objects/11': objectDetail(11, [{ name: 'Target ID', editor: 'text', value: '50', version: 'f-t' }]),
    })
    const put = vi.fn(async () => {
      throw new HttpError(409, '{}')
    })
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources/100', { get, put })
    await wrapper.findAll('[data-action="target"]')[0].trigger('click')
    await flushPromises()
    wrapper.findComponent(ObjectPickerDialog).vm.$emit('pick', { id: 60, name: 'Zähler 2', parentName: null, attribute: 'Value' })
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/objects/11/attributes/Target%20ID', { value: '60:Value', version: 'f-t' })
    expect(wrapper.find('.alert-error[role="alert"]').exists()).toBe(true)
  })

  it('creates a new channel with its data row', async () => {
    const get = getMock({
      '/web/admin/datasources/100': detail(),
      '/web/admin/objects/100/target-classes': [
        {
          name: 'OPC UA Channel',
          label: 'OPC-UA-Kanal',
          targetAttribute: 'Target',
          canCreate: true,
          fields: [
            { name: 'Node ID', label: 'Node-ID', editor: 'text', value: null },
            { name: 'Value Index', label: 'Wertindex', editor: 'integer', value: null },
          ],
        },
        { name: 'Other Channel', label: 'Anderer Kanal', targetAttribute: 'Target', canCreate: false, fields: [] },
      ],
      '/web/admin/objects/11/target-classes': [{ name: 'OPC UA Channel', label: 'OPC-UA-Kanal', canCreate: true, fields: [] }],
      '/web/admin/units': [{ group: 'energy', label: 'kWh', formula: 'kWh', prefix: 'NONE' }],
    })
    const post = vi.fn(async () => ({ object: { id: 14, name: 'Kanal 4' }, row: { id: 70, name: 'Kanal 4' }, clean: { id: 71 } }))
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources/100', { get, post })
    await wrapper.find('[data-action="new-channel"]').trigger('click')
    await flushPromises()
    const dlg = wrapper.findComponent(NewChannelDialog)
    const d = dialog()!
    const parent = d.querySelector<HTMLSelectElement>('select')!
    expect(Array.from(parent.options).map((o) => o.textContent)).toEqual(['Quelle A', 'Kanal 1', 'Kanal 2', 'Kanal 3'])
    const classSelect = d.querySelectorAll<HTMLSelectElement>('select')[1]
    expect(Array.from(classSelect.options).map((o) => o.textContent)).toEqual(['OPC-UA-Kanal'])
    const inputs = d.querySelectorAll<HTMLInputElement>('input[type="text"]')
    const set = async (el: HTMLInputElement | HTMLSelectElement, v: string) => {
      el.value = v
      el.dispatchEvent(new Event(el.tagName === 'SELECT' ? 'change' : 'input'))
      await flushPromises()
    }
    await set(inputs[0], 'Kanal 4')
    const node = d.querySelector<HTMLInputElement>('[data-attribute="Node ID"] input')!
    expect(d.querySelector('[data-attribute="Node ID"] label')!.textContent).toBe('Node-ID')
    expect(d.querySelector('[data-attribute="Node ID"] .obj-field-tools')).toBeNull()
    await set(node, 'ns=2;s=B')
    await set(d.querySelectorAll<HTMLSelectElement>('select')[2], 'kWh')
    await set(d.querySelector<HTMLInputElement>('input[placeholder="PT15M"]')!, 'PT15M')

    /* without the folder of the data row */
    d.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(d.querySelector('.iso-field-error')!.textContent).toBe('Bitte wählen Sie den Ordner der Datenreihe.')
    expect(post).not.toHaveBeenCalled()

    ;(d.querySelector('[data-action="folder"]') as HTMLElement).click()
    await flushPromises()
    const pickers = dlg.findAllComponents(ObjectPickerDialog)
    expect(pickers).toHaveLength(1)
    pickers[0].vm.$emit('pick', { id: 40, name: 'Zähler', parentName: null, attribute: null })
    await flushPromises()
    expect(d.querySelector('.ds-folder')!.textContent).toBe('Zähler (40)')
    d.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/objects/100/target-object', {
      className: 'OPC UA Channel',
      name: 'Kanal 4',
      attributes: { 'Node ID': 'ns=2;s=B' },
      row: { parent: 40, name: 'Kanal 4', unit: { label: 'kWh', formula: 'kWh', prefix: 'NONE' }, period: 'PT15M', cleanData: true },
    })
    await flushPromises()
    expect(dialog()).toBeNull()
    expect(wrapper.find('[role="status"].alert-ok').text()).toBe('„Kanal 4“ und die Datenreihe „Kanal 4“ sind angelegt.')
  })

  it('shows NOT_A_TARGET_CLASS in the dialog', async () => {
    const get = getMock({
      '/web/admin/datasources/100': detail(),
      '/web/admin/objects/100/target-classes': [{ name: 'OPC UA Channel', label: 'OPC-UA-Kanal', canCreate: true, fields: [] }],
      '/web/admin/units': [],
    })
    const post = vi.fn(async () => {
      throw new HttpError(422, JSON.stringify({ code: 'NOT_A_TARGET_CLASS' }))
    })
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources/100', { get, post })
    await wrapper.find('[data-action="new-channel"]').trigger('click')
    await flushPromises()
    const d = dialog()!
    const name = d.querySelector<HTMLInputElement>('input[type="text"]')!
    name.value = 'Kanal 4'
    name.dispatchEvent(new Event('input'))
    ;(d.querySelector('[data-action="folder"]') as HTMLElement).click()
    await flushPromises()
    wrapper.findComponent(NewChannelDialog).findComponent(ObjectPickerDialog).vm.$emit('pick', { id: 40, name: 'Zähler', parentName: null, attribute: null })
    await flushPromises()
    d.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'))
    await flushPromises()
    expect(d.querySelector('.alert-error')!.textContent!.trim()).toBe('Diese Klasse hat kein Ziel-Attribut.')
  })
})

/* ---------- CSV import ---------- */

const UPLOAD: UploadedFile = {
  token: 'tok-1',
  fileName: 'werte.csv',
  detected: {
    charset: 'UTF-8',
    delimiter: ';',
    quote: '"',
    headerRows: 1,
    decimalSeparator: ',',
    columns: [
      { index: 0, header: 'Zeit', kind: 'DATETIME', format: 'dd.MM.yyyy HH:mm' },
      { index: 1, header: 'Wert', kind: 'NUMBER' },
      { index: 2, header: 'Notiz', kind: 'TEXT' },
    ],
  },
  rows: [
    ['01.12.2026 00:00', '1,5', 'a'],
    ['01.12.2026 00:15', '2,5', 'b'],
  ],
}

const PREVIEW = {
  rows: [{ column: 1, target: { id: 50, attribute: 'Value', name: 'Zähler 1', path: ['Musterwerk', 'Zähler 1'], unit: 'kWh' }, values: 2, first: '2026-11-30T23:00:00Z', last: '2026-11-30T23:15:00Z', conflicts: 1, errors: 1, allowed: true }],
  skippedLines: 0,
  errors: [{ line: 4, column: 1, message: 'keine Zahl: x' }],
  samples: [],
}

async function chooseFile(wrapper: VueWrapper, name = 'werte.csv', size = 100) {
  const input = wrapper.find('input[type="file"]')
  const file = new File(['x'.repeat(size)], name, { type: 'text/csv' })
  Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
  await input.trigger('change')
  await flushPromises()
}

describe('CSV import', () => {
  it('runs the five steps with the row of the form preselected', async () => {
    const get = getMock({ '/web/admin/objects/50': objectDetail(50, [], { object: { id: 50, name: 'Zähler 1', jevisClass: 'Data', hasChildren: false, canWrite: true, canCreate: true, canDelete: true } }) })
    const postForm = vi.fn(async () => UPLOAD)
    const post = vi.fn(async (p: string) => (p === '/web/admin/import/preview' ? PREVIEW : { rows: [{ column: 1, target: PREVIEW.rows[0].target, written: 1, kept: 0, failed: 0 }], dependents: { rows: 2, samples: 10 } }))
    const { wrapper } = await mountView(AdminImportView, '/admin/import?row=50', { get, post, postForm })
    expect(wrapper.find('[aria-current="step"]').text()).toContain('Datei')
    expect(wrapper.text()).toContain('„Zähler 1“')

    await chooseFile(wrapper)
    expect(postForm).toHaveBeenCalledTimes(1)
    expect((postForm.mock.calls[0] as unknown[])[0]).toBe('/web/admin/import/files')
    expect(((postForm.mock.calls[0] as unknown[])[1] as FormData).get('file')).toBeInstanceOf(File)
    expect(wrapper.find('[aria-current="step"]').text()).toContain('Format')
    expect(wrapper.findAll('.csv-raw tbody tr')).toHaveLength(2)
    expect(wrapper.find('.csv-raw thead').text()).toContain('Zeit')

    await wrapper.find('form.csv-format').trigger('submit')
    await flushPromises()
    expect(wrapper.find('[aria-current="step"]').text()).toContain('Spalten')
    const roles = wrapper.findAll('.csv-columns tbody select').map((s) => (s.element as HTMLSelectElement).value)
    expect(roles).toEqual(['dateTime', 'value', 'ignore'])
    expect(wrapper.find('.csv-columns [data-column="1"] .csv-target').text()).toContain('Zähler 1')
    expect((wrapper.find('.csv-columns [data-column="0"] input').element as HTMLInputElement).value).toBe('dd.MM.yyyy HH:mm')

    await wrapper.find('[data-action="next"]').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/import/preview', expect.objectContaining({ token: 'tok-1', timestamp: { dateTime: { column: 0, format: 'dd.MM.yyyy HH:mm' } }, columns: [{ column: 1, target: '50:Value' }], conflict: 'keep', recalculate: false }))
    const row = wrapper.find('.csv-preview tbody tr')
    expect(row.find('th').text()).toContain('Zähler 1')
    expect(row.text()).toContain('wird importiert')
    expect(wrapper.find('.csv-errors').text()).toContain('Zeile 4, Wert: keine Zahl: x')
    const keep = wrapper.find('input[type="radio"][value="keep"]')
    expect((keep.element as HTMLInputElement).checked).toBe(true)
    expect(wrapper.find('.csv-conflict').text()).toContain('Vorhandene Werte behalten')
    await wrapper.find('input[type="radio"][value="overwrite"]').setValue(true)
    await wrapper.find('.adm-check input[type="checkbox"]').setValue(true)
    /* R11: overwriting the conflict needs "Grund der Korrektur" */
    expect(wrapper.find('[data-action="import"]').attributes('disabled')).toBeDefined()
    await wrapper.find('.corr-reason textarea').setValue('Korrigierte Exportdatei')

    await wrapper.find('[data-action="import"]').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith('/web/admin/import', expect.objectContaining({ conflict: 'overwrite', recalculate: true, reason: 'Korrigierte Exportdatei' }))
    expect(wrapper.find('[aria-current="step"]').text()).toContain('Ergebnis')
    expect(wrapper.find('.alert-ok[role="status"]').text()).toBe('1 Werte geschrieben, 0 vorhandene behalten, 0 fehlgeschlagen.')
    expect(wrapper.text()).toContain('2 abhängige Datenreihen')
  })

  it('R11: lists the plausibility warnings per row; the import needs "Warnungen geprüft"', async () => {
    const warned = {
      ...PREVIEW,
      rows: [{ ...PREVIEW.rows[0], conflicts: 0, warnings: 7, firstWarnings: Array.from({ length: 5 }, (_, i) => ({ timestamp: '2026-11-30T23:00:00Z', value: 10 - i, text: 'Zählerstand fällt' })) }],
    }
    const get = getMock({ '/web/admin/objects/50': objectDetail(50, [], { object: { id: 50, name: 'Zähler 1', jevisClass: 'Data', hasChildren: false, canWrite: true, canCreate: true, canDelete: true } }) })
    const post = vi.fn(async (p: string, _body?: unknown) => (p === '/web/admin/import/preview' ? warned : { rows: [] }))
    const { wrapper } = await mountView(AdminImportView, '/admin/import?row=50', { get, post, postForm: vi.fn(async () => UPLOAD) })
    await chooseFile(wrapper)
    await wrapper.find('form.csv-format').trigger('submit')
    await flushPromises()
    await wrapper.find('[data-action="next"]').trigger('click')
    await flushPromises()
    const cell = wrapper.find('.csv-preview .csv-warnings')
    expect(cell.find('strong').text()).toBe('7 Warnungen')
    expect(cell.findAll('li')).toHaveLength(5)
    expect(cell.text()).toContain('Zählerstand fällt')
    expect(cell.text()).toContain('… und 2 weitere')
    expect(wrapper.find('.corr-reason').exists()).toBe(false)
    const imp = wrapper.find('[data-action="import"]')
    expect(imp.attributes('disabled')).toBeDefined()
    await wrapper.find('.csv-warnings-checked input').setValue(true)
    await imp.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith('/web/admin/import', expect.objectContaining({ confirmWarnings: true }))
    expect((post.mock.calls.at(-1)![1] as Record<string, unknown>).reason).toBeUndefined()
  })

  it('reads the file anew with changed format settings', async () => {
    const postForm = vi.fn(async () => ({ ...UPLOAD, totalRows: 1234 }))
    const reread: UploadedFile = { ...UPLOAD, detected: { ...UPLOAD.detected, headerRows: 2, columns: [UPLOAD.detected.columns[0], { index: 1, header: 'Wert neu', kind: 'NUMBER' }] }, rows: [['01.12.2026 00:15', '2,5']], totalRows: 1233 }
    const post = vi.fn(async () => reread)
    const { wrapper } = await mountView(AdminImportView, '/admin/import', { get: getMock(), post, postForm })
    await chooseFile(wrapper)
    expect(wrapper.find('.csv-file').text()).toContain('1.234 Datenzeilen')
    await wrapper.find('#csv-imp-header').setValue('2')
    await wrapper.find('#csv-imp-delim').setValue('	')
    await wrapper.find('form.csv-format').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/admin/import/parse', { token: 'tok-1', headerRows: 2, decimalSeparator: ',', delimiter: '	', quote: '"', charset: 'UTF-8' })
    expect(wrapper.find('[aria-current="step"]').text()).toContain('Spalten')
    expect(wrapper.findAll('.csv-columns tbody th').map((th) => th.text())).toEqual(['Zeit', 'Wert neu'])
  })

  it('needs a data row for each value column', async () => {
    const postForm = vi.fn(async () => UPLOAD)
    const post = vi.fn()
    const { wrapper } = await mountView(AdminImportView, '/admin/import', { get: getMock(), post, postForm })
    await chooseFile(wrapper)
    await wrapper.find('form.csv-format').trigger('submit')
    await flushPromises()
    await wrapper.find('[data-action="next"]').trigger('click')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    expect(wrapper.find('.iso-field-error[role="alert"]').text()).toBe('Wählen Sie die Datenreihe für die Spalte „Wert“.')
    await wrapper.find('.csv-columns [data-action="row"]').trigger('click')
    await flushPromises()
    wrapper.findComponent(ObjectPickerDialog).vm.$emit('pick', { id: 51, name: 'Zähler 2', parentName: null, attribute: null })
    await flushPromises()
    expect(wrapper.find('.csv-columns [data-column="1"] .csv-target').text()).toContain('Zähler 2')
  })

  it('refuses other file types without uploading', async () => {
    const postForm = vi.fn()
    const { wrapper } = await mountView(AdminImportView, '/admin/import', { get: getMock(), postForm })
    await chooseFile(wrapper, 'bild.png')
    expect(postForm).not.toHaveBeenCalled()
    expect(wrapper.find('.iso-field-error').text()).toBe('Wählen Sie eine CSV-, TXT- oder XLSX-Datei.')
  })

  it('asks to upload again when the file expired', async () => {
    const postForm = vi.fn(async () => UPLOAD)
    const post = vi.fn(async () => {
      throw new HttpError(404, JSON.stringify({ code: 'IMPORT_EXPIRED' }))
    })
    const get = getMock({ '/web/admin/objects/50': objectDetail(50, []) })
    const { wrapper } = await mountView(AdminImportView, '/admin/import?row=50', { get, post, postForm })
    await chooseFile(wrapper)
    await wrapper.find('form.csv-format').trigger('submit')
    await flushPromises()
    await wrapper.find('[data-action="next"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('.alert-error').text()).toContain('Die hochgeladene Datei ist abgelaufen.')
    await wrapper.find('[data-action="upload-again"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[aria-current="step"]').text()).toContain('Datei')
    expect(wrapper.find('input[type="file"]').exists()).toBe(true)
  })

  it('shows TOO_LARGE of the upload', async () => {
    const postForm = vi.fn(async () => {
      throw new HttpError(422, JSON.stringify({ code: 'TOO_LARGE' }))
    })
    const { wrapper } = await mountView(AdminImportView, '/admin/import', { get: getMock(), postForm })
    await chooseFile(wrapper)
    expect(wrapper.find('.alert-error').text()).toContain('Die Datei ist zu groß')
  })
})

/* ---------- object form of a data row ---------- */

describe('data row form', () => {
  it('shows the sources with links and offers the CSV import', async () => {
    const row = objectDetail(50, [{ name: 'Value', editor: 'number', value: 1, version: 'f-v' }], {
      object: { id: 50, name: 'Zähler 1', jevisClass: 'Data', classLabel: 'Daten', hasChildren: false, canWrite: true, canCreate: true, canDelete: true },
      sources: [{ id: 11, name: 'Kanal 1', className: 'OPC UA Channel', dataSource: { id: 100, name: 'Quelle A' }, attribute: 'Value' }],
    })
    install({ get: vi.fn(async () => row) })
    const router = makeRouter()
    await router.push('/admin/objects/50')
    const w = mount(ObjectForm, { props: { objectId: 50 }, global: { plugins: [router, i18n] }, attachTo: document.body })
    mounted.push(w)
    await flushPromises()
    const facts = w.find('.obj-facts')
    expect(facts.text()).toContain('Quelle')
    expect(w.find('.obj-source').text().replace(/\s+/g, ' ')).toBe('Kanal 1 (Quelle A)')
    const links = w.findAll('.obj-source a')
    expect(links.map((a) => a.attributes('href'))).toEqual(['/admin/objects/11', '/admin/datasources/100'])
    const imp = w.find('[data-action="import"]')
    expect(imp.text()).toBe('CSV importieren …')
    expect(imp.attributes('href')).toBe('/admin/import?row=50')
  })

  it('shows no source line and no import without router or sources', async () => {
    install({ get: vi.fn(async () => objectDetail(50, [{ name: 'Value', editor: 'number', value: 1 }], { sources: [] })) })
    const w = mount(ObjectForm, { props: { objectId: 50 }, global: { plugins: [i18n] }, attachTo: document.body })
    mounted.push(w)
    await flushPromises()
    expect(w.find('.obj-sources').exists()).toBe(false)
    expect(w.find('[data-action="import"]').exists()).toBe(false)
    expect(buttonByText(document.body, 'CSV importieren …')).toBeUndefined()
  })
})

describe('readouts through areas (finer site roles)', () => {
  /* a user with "Daten" edit: no administration (scope without managed sites), navigation `admin.readouts` */
  const NO_ADMIN = { sysAdmin: false, sites: [] }

  async function readoutUser(path: string, extra: Record<string, unknown>) {
    useNavigationStore().data = { user: { id: 9, name: 'demo-user', sysAdmin: false }, sites: [], other: { analyses: [], dashboards: [] }, admin: { readouts: true } }
    const get = getMock({ '/web/admin/scope': NO_ADMIN, ...extra })
    return mountView(AdminDataSourcesView, path, { get })
  }

  it('shows the list read-only without import and object links', async () => {
    const { wrapper } = await readoutUser('/admin/datasources', { '/web/admin/datasources': { sources: [source({ canWrite: false })] } })
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.findAll('tr.ds-row')).toHaveLength(1)
    expect(wrapper.find('[data-action="trigger"]').exists()).toBe(false)
    expect(wrapper.find('tr.ds-row .more-menu').exists()).toBe(false)
    expect(wrapper.find('[data-action="open"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('CSV-Import')
    expect(wrapper.find('.info-strip').text()).toContain('Nur Ansicht')
  })

  it('shows the detail without links into the object tree', async () => {
    const { wrapper } = await readoutUser('/admin/datasources/100', { '/web/admin/datasources/100': detail({ canWrite: false }) })
    expect(wrapper.find('h1').text()).toMatch(/^Quelle A/)
    /* "Im Objektbaum öffnen" is in the header's "⋯" menu, which read-only users do not get */
    expect(wrapper.find('.page-actions .more-menu').exists()).toBe(false)
    expect(wrapper.find('[data-action="open"]').exists()).toBe(false)
    expect(wrapper.find('[data-action="new-channel"]').exists()).toBe(false)
    const rows = wrapper.findAll('.ds-channel-table tbody tr')
    expect(rows[0].find('.ds-targets').text()).toContain('Zähler 1')
    expect(rows[0].find('a[href^="/admin/objects"]').exists()).toBe(false)
  })

  it('still refuses users without administration and without readouts', async () => {
    useNavigationStore().data = { user: { id: 9, name: 'demo-user', sysAdmin: false }, sites: [], other: { analyses: [], dashboards: [] }, admin: { readouts: false } }
    const get = getMock({ '/web/admin/scope': NO_ADMIN, '/web/admin/datasources': { sources: [] } })
    const { wrapper } = await mountView(AdminDataSourcesView, '/admin/datasources', { get })
    expect(wrapper.find('.alert-error').exists()).toBe(true)
  })
})
