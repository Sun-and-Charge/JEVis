/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { HttpError } from '../src/api/http'
import type { ReportConfig, ReportConfigBody } from '../src/api/reports'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import ReportEditView from '../src/views/ReportEditView.vue'
import { config } from './fixtures/reportConfig'

const saveBlob = vi.hoisted(() => vi.fn())
vi.mock('../src/iso/download', async (importOriginal) => ({ ...(await importOriginal<typeof import('../src/iso/download')>()), saveBlob }))

const Stub = defineComponent({ render: () => h('div') })

function api(start: ReportConfig = config()) {
  let current = start
  const get = vi.fn(async (path: string) => {
    if (path === '/web/reports/24001/config') return current
    if (path.startsWith('/web/rows/tree')) return []
    throw new Error('unexpected ' + path)
  })
  const put = vi.fn(async (_path: string, body: ReportConfigBody) => {
    current = { ...current, version: 'v2', name: body.name ?? current.name }
    return current
  })
  const post = vi.fn(async (path: string) => {
    if (path === '/web/reports/24001/template/standard') return { ...current.template, standard: true }
    throw new Error('unexpected ' + path)
  })
  const postForm = vi.fn(async () => {
    current = {
      ...current,
      version: 'v3',
      template: { standard: false, xlsx: { ts: '2026-12-28T10:00:00+01:00', name: 'Eigene.xlsx' }, docx: null, check: { unknown: ['r9.sum'], unused: ['r2'] } },
    }
    return current.template
  })
  const del = vi.fn(async () => undefined)
  const getBlob = vi.fn(async () => new Blob(['xlsx']))
  return {
    client: { get, put, post, postForm, delete: del, getBlob },
    set(c: ReportConfig) {
      current = c
    },
  }
}

async function mountView(client: ReturnType<typeof api>['client']) {
  const auth = useAuthStore()
  Object.assign(auth.http, client)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/reports', name: 'reports', component: Stub },
      { path: '/reports/:id/edit', name: 'reportEdit', component: Stub },
    ],
  })
  await router.push('/reports/24001/edit')
  const wrapper = mount(ReportEditView, { props: { id: 24001 }, global: { plugins: [router, i18n] }, attachTo: document.body })
  await flushPromises()
  return { wrapper, router }
}

describe('report editor view (mocked API)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    i18n.global.locale.value = 'de'
    saveBlob.mockClear()
  })

  it('shows the four sections with the loaded values', async () => {
    const { client } = api()
    const { wrapper: w } = await mountView(client)
    expect(w.find('h1').text()).toBe('Monatsbericht Musterwerk')
    expect(w.find('.page-breadcrumb').text()).toContain('Berichte')
    expect(w.findAll('.rep-edit-section h2').map((x) => x.text())).toEqual(['Allgemein', 'Datenreihen', 'Empfänger', 'Vorlage'])
    expect((w.find('#rep-edit-24001-name').element as HTMLInputElement).value).toBe('Monatsbericht Musterwerk')
    expect((w.find('#rep-edit-24001-start').element as HTMLInputElement).value).toBe('2026-12-01T00:00')
    expect(w.find('.rep-run .rep-status').text()).toBe('OK')
    const rows = w.findAll('.rep-row')
    expect(rows).toHaveLength(2)
    expect(rows[0].find('.rep-row-object').text()).toBe('Strom - Gesamt')
    expect(rows[0].find('.rep-row-var').text()).toBe('Variable r1')
    expect((rows[0].find('.rep-row-vj').element as HTMLInputElement).checked).toBe(true)
    expect((rows[1].find('.rep-row-mode').element as HTMLSelectElement).value).toBe('FIXED')
    expect((rows[1].find('.rep-row-fixed').element as HTMLSelectElement).value).toBe('YEAR')
    expect(w.find('.rep-tpl-standard').element).toHaveProperty('checked', true)
    expect(w.find('.rep-tpl-check-ok').exists()).toBe(true)
    expect(w.find('.reg-edit-state').text()).toBe('Keine Änderungen')
    w.unmount()
  })

  it('edits, adds, moves and removes rows and saves only the rows block', async () => {
    const { client } = api()
    const { wrapper: w } = await mountView(client)
    await w.findAll('.rep-row-title')[1].setValue('Gas gesamt')
    await w.find('.rep-add-rows').trigger('click')
    const picker = w.findComponent({ name: 'RowPickerDialog' })
    expect(picker.exists()).toBe(true)
    picker.vm.$emit('add', [{ node: { id: 9003, name: 'Fernwärme', class: 'Data', hasChildren: false, selectable: true }, attribute: 'Value' }])
    await flushPromises()
    expect(w.findAll('.rep-row')).toHaveLength(3)
    /* the new row up, then the first one removed */
    await w.findAll('.rep-row-up')[2].trigger('click')
    await w.findAll('.rep-row-remove')[0].trigger('click')
    expect(w.findAll('.rep-row-object').map((b) => b.text())).toEqual(['Fernwärme', 'Gas - Gesamt'])
    await w.findAll('.rep-row-vj')[0].setValue(true)
    expect(w.find('.reg-edit-state').text()).toBe('Ungespeicherte Änderungen')

    await w.find('form').trigger('submit')
    await flushPromises()
    expect(client.put).toHaveBeenCalledTimes(1)
    const [path, body] = client.put.mock.calls[0] as [string, ReportConfigBody]
    expect(path).toBe('/web/reports/24001/config')
    expect(Object.keys(body).sort()).toEqual(['rows', 'version'])
    expect(body.version).toBe('v1')
    expect(body.rows).toEqual([
      { object: 9003, attribute: 'Value', title: 'Fernwärme', aggregation: 'DAILY', manipulation: 'NONE', period: 'CURRENT', optional: false, previousYear: true },
      { linkId: 24020, variable: 'r2', object: 9002, attribute: 'Value', title: 'Gas gesamt', aggregation: 'MONTHLY', manipulation: 'MAX', period: 'FIXED/YEAR', optional: true, previousYear: false },
    ])
    expect(w.find('.rep-edit-info').text()).toBe('Gespeichert.')
    w.unmount()
  })

  it('changes the data row of a row with the single picker and the period mode', async () => {
    const { client } = api()
    const { wrapper: w } = await mountView(client)
    await w.findAll('.rep-row-object')[0].trigger('click')
    const picker = w.findComponent({ name: 'RowPickerDialog' })
    expect(picker.props('single')).toBe(true)
    picker.vm.$emit('add', [{ node: { id: 9100, name: 'Strom - Halle 2', class: 'Clean Data', hasChildren: false, selectable: true, link: 9200 }, attribute: 'Value' }])
    await flushPromises()
    const row = w.findAll('.rep-row')[0]
    expect(row.find('.rep-row-object').text()).toBe('Strom - Halle 2')
    /* the title followed the data row because it was the old name */
    expect((row.find('.rep-row-title').element as HTMLInputElement).value).toBe('Strom - Halle 2')
    await row.find('.rep-row-mode').setValue('RELATIVE')
    expect((w.findAll('.rep-row')[0].find('.rep-row-fixed').element as HTMLSelectElement).value).toBe('YEAR')
    await w.find('form').trigger('submit')
    await flushPromises()
    const body = client.put.mock.calls[0][1] as ReportConfigBody
    expect(body.rows![0]).toMatchObject({ linkId: 24010, object: 9100, period: 'RELATIVE/YEAR' })
    w.unmount()
  })

  it('does not send an invalid form and marks the fields', async () => {
    const { client } = api()
    const { wrapper: w } = await mountView(client)
    await w.find('#rep-edit-24001-name').setValue('')
    await w.find('.rep-mail-addresses').setValue('energie@example.org, kaputt')
    await w.find('form').trigger('submit')
    await flushPromises()
    expect(client.put).not.toHaveBeenCalled()
    expect(w.find('#rep-edit-24001-name').attributes('aria-invalid')).toBe('true')
    expect(w.text()).toContain('Keine gültigen E-Mail-Adressen: kaputt')
    w.unmount()
  })

  it('sends people as ids and shows "Neu laden" after a 409', async () => {
    const { client, set } = api()
    const { wrapper: w } = await mountView(client)
    await w.find('.rep-mail-subject').setValue('Bericht November')
    client.put.mockRejectedValueOnce(new HttpError(409, ''))
    set(config({ version: 'v5', name: 'Monatsbericht (geändert)' }))
    await w.find('form').trigger('submit')
    await flushPromises()
    const body = client.put.mock.calls[0][1] as ReportConfigBody
    expect(body.recipients).toMatchObject({ users: [501], groups: [601], subject: 'Bericht November' })
    expect(w.find('.reg-conflict').exists()).toBe(true)
    expect(w.find('.rep-edit-save').attributes('disabled')).toBeDefined()
    /* "Weiter bearbeiten": own subject kept, the name of the new version taken over */
    await w.find('.reg-conflict-keep').trigger('click')
    expect((w.find('.rep-mail-subject').element as HTMLInputElement).value).toBe('Bericht November')
    expect((w.find('#rep-edit-24001-name').element as HTMLInputElement).value).toBe('Monatsbericht (geändert)')
    await w.find('form').trigger('submit')
    await flushPromises()
    expect((client.put.mock.calls[1][1] as ReportConfigBody).version).toBe('v5')
    w.unmount()
  })

  it('discards changes with "Verwerfen"', async () => {
    const { client } = api()
    const { wrapper: w } = await mountView(client)
    await w.find('.rep-row-optional').setValue(true)
    expect(w.find('.rep-edit-discard').attributes('disabled')).toBeUndefined()
    await w.find('.rep-edit-discard').trigger('click')
    expect((w.find('.rep-row-optional').element as HTMLInputElement).checked).toBe(false)
    expect(w.find('.reg-edit-state').text()).toBe('Keine Änderungen')
    w.unmount()
  })

  it('uploads an own XLSX template and shows the check result', async () => {
    const { client } = api()
    const { wrapper: w } = await mountView(client)
    await w.find('.rep-tpl-own').setValue(true)
    const input = w.find('.rep-tpl-xlsx')
    expect(input.exists()).toBe(true)
    const file = new File(['x'], 'Eigene.xlsx')
    Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
    await input.trigger('change')
    await flushPromises()
    expect(client.postForm).toHaveBeenCalledTimes(1)
    const [path, form] = client.postForm.mock.calls[0] as unknown as [string, FormData]
    expect(path).toBe('/web/reports/24001/template')
    expect(form.get('kind')).toBe('xlsx')
    expect((form.get('file') as File).name).toBe('Eigene.xlsx')
    expect(w.find('.rep-tpl-unknown').text()).toContain('r9.sum')
    expect(w.find('.rep-tpl-unused').text()).toContain('r2')
    expect(w.find('.rep-tpl-info').text()).toBe('„Eigene.xlsx“ wurde hochgeladen.')
    /* back to the standard template only after the question */
    await w.find('.rep-tpl-standard').setValue(true)
    const dialog = document.body.querySelector('.edit-dialog')
    expect(dialog?.textContent).toContain('durch die Standardvorlage ersetzt')
    ;(document.body.querySelector('.edit-dialog .edit-submit') as HTMLButtonElement).click()
    await flushPromises()
    expect(client.post).toHaveBeenCalledWith('/web/reports/24001/template/standard')
    w.unmount()
  })

  it('refuses a template of the wrong type and downloads the template', async () => {
    const { client } = api()
    const { wrapper: w } = await mountView(client)
    const input = w.find('.rep-tpl-docx')
    Object.defineProperty(input.element, 'files', { value: [new File(['x'], 'Vorlage.pdf')], configurable: true })
    await input.trigger('change')
    expect(client.postForm).not.toHaveBeenCalled()
    expect(w.find('.rep-tpl-error').text()).toBe('Bitte eine DOCX-Datei wählen.')
    await w.find('.rep-tpl-download[data-kind="xlsx"]').trigger('click')
    await flushPromises()
    expect(client.getBlob).toHaveBeenCalledWith('/web/reports/24001/template?kind=xlsx')
    expect(saveBlob.mock.calls[0][1]).toBe('Vorlage.xlsx')
    w.unmount()
  })

  it('deletes the report after the question and returns to the list', async () => {
    const { client } = api()
    const { wrapper: w, router } = await mountView(client)
    await w.find('.rep-edit-delete').trigger('click')
    ;(document.body.querySelector('.edit-dialog .edit-submit') as HTMLButtonElement).click()
    await flushPromises()
    expect(client.delete).toHaveBeenCalledWith('/web/reports/24001?version=v1')
    expect(router.currentRoute.value.name).toBe('reports')
    w.unmount()
  })

  it('is read only without write right', async () => {
    const { client } = api(config({ canWrite: false, canDelete: false }))
    const { wrapper: w } = await mountView(client)
    expect(w.text()).toContain('Sie dürfen diesen Bericht nicht bearbeiten')
    expect(w.find('.rep-edit-save').exists()).toBe(false)
    expect(w.find('.rep-edit-delete').exists()).toBe(false)
    expect(w.find('.rep-add-rows').exists()).toBe(false)
    expect(w.find('#rep-edit-24001-name').attributes('disabled')).toBeDefined()
    w.unmount()
  })

  it('shows "not found" for a report that cannot be read', async () => {
    const { client } = api()
    client.get.mockRejectedValueOnce(new HttpError(404, ''))
    const { wrapper: w } = await mountView(client)
    expect(w.find('.alert-error').text()).toContain('Diesen Bericht gibt es nicht')
    w.unmount()
  })
})
