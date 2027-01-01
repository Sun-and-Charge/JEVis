/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h, type Component } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { buildChartViews } from '../src/analysis/model'
import DataTable from '../src/components/analysis/DataTable.vue'
import EntryDialog from '../src/components/edit/EntryDialog.vue'
import RegisterDetails from '../src/components/registers/RegisterDetails.vue'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import CorrectionsView from '../src/views/CorrectionsView.vue'
import { entryInfo, httpError } from './fixtures/edit'
import { baseData } from './fixtures/registers'

/* R11 traceable corrections in the views (neutral names, no real data) */

type Fn = ReturnType<typeof vi.fn>
const Stub = defineComponent({ render: () => h('div') })
const mounted: VueWrapper[] = []
const dialogs = (w: VueWrapper) => w.findAll('[role="dialog"]')
const last = (w: VueWrapper) => dialogs(w).at(-1)!

async function mountWith(component: Component, http: Partial<Record<'get' | 'post' | 'put' | 'delete' | 'getBlob', Fn>>, props: Record<string, unknown> = {}) {
  const auth = useAuthStore()
  Object.assign(auth.http, http)
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', name: 'home', component: Stub }] })
  await router.push('/')
  const wrapper = mount(component, { props, global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

const correction = (over: Record<string, unknown> = {}) => ({
  id: 1,
  timestamp: '2026-11-01T00:00:00.000+01:00',
  kind: 'UPDATE',
  oldValue: '45',
  newValue: '46',
  changedAt: '2026-11-12T09:00:00.000+01:00',
  user: 'Max Muster',
  reason: 'Tippfehler',
  source: 'web:entry',
  ...over,
})

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  vi.useRealTimers()
})

describe('Korrekturen page', () => {
  const answer = (total = 60) => ({
    total,
    corrections: [{ ...correction(), rowId: 5, rowName: 'Strom', path: ['Musterwerk', 'Halle 1'], unit: 'kWh' }, { ...correction({ id: 2, kind: 'DELETE', newValue: null, source: 'cc', reason: 'Fehlmessung' }), rowId: 6, rowName: 'Gas' }],
  })

  it('lists the changes with the default period, pages and filters', async () => {
    const get = vi.fn(async (_p: string) => answer())
    const w = await mountWith(CorrectionsView, { get })
    const q = new URLSearchParams(String(get.mock.calls[0][0]).split('?')[1])
    expect(String(get.mock.calls[0][0]).startsWith('/web/corrections?')).toBe(true)
    expect(q.get('offset')).toBe('0')
    expect(q.get('limit')).toBe('50')
    expect(q.has('from') && q.has('until')).toBe(true)
    expect(w.find('h1').text()).toBe('Korrekturen')
    const rows = w.findAll('.corr-table tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0].text()).toContain('Strom')
    expect(rows[0].find('.corr-path').text()).toBe('Musterwerk › Halle 1')
    expect(rows[0].text()).toContain('Korrigiert')
    expect(rows[0].text()).toContain('Tippfehler')
    expect(rows[0].text()).toContain('Web: Werterfassung')
    expect(rows[1].text()).toContain('Gelöscht')
    expect(rows[1].text()).toContain('Control Center')
    expect(w.find('.mod-count').text()).toBe('1–2 von 60 Korrekturen')

    await w.find('[data-page="next"]').trigger('click')
    await flushPromises()
    expect(new URLSearchParams(String(get.mock.calls.at(-1)![0]).split('?')[1]).get('offset')).toBe('50')

    await w.find('#corr-kind').setValue('DELETE')
    await flushPromises()
    const after = new URLSearchParams(String(get.mock.calls.at(-1)![0]).split('?')[1])
    expect(after.get('kind')).toBe('DELETE')
    expect(after.get('offset')).toBe('0')

    await w.find('#corr-until').setValue('2000-01-01')
    await flushPromises()
    expect(w.find('.corr-range-msg').text()).toBe('Das Ende des Zeitraums liegt vor dem Anfang.')
    expect(w.find('[data-export="csv"]').attributes('disabled')).toBeDefined()
  })

  it('exports CSV and Excel with the filters and the token', async () => {
    const getBlob = vi.fn(async (_p: string) => new Blob(['x']))
    const create = vi.fn(() => 'blob:x')
    Object.assign(URL, { createObjectURL: create, revokeObjectURL: vi.fn() })
    const w = await mountWith(CorrectionsView, { get: vi.fn(async () => answer(2)), getBlob })
    await w.find('#corr-source').setValue('web:import')
    await flushPromises()
    await w.find('[data-export="xlsx"]').trigger('click')
    await flushPromises()
    const path = String(getBlob.mock.calls[0][0])
    expect(path.startsWith('/web/corrections/export?')).toBe(true)
    const q = new URLSearchParams(path.split('?')[1])
    expect(q.get('format')).toBe('xlsx')
    expect(q.get('source')).toBe('web:import')
    expect(q.get('lang')).toBe('de')
    expect(create).toHaveBeenCalled()
    await w.find('[data-export="csv"]').trigger('click')
    await flushPromises()
    expect(new URLSearchParams(String(getBlob.mock.calls[1][0]).split('?')[1]).get('format')).toBe('csv')
  })

  it('shows an empty list and a load error', async () => {
    const w = await mountWith(CorrectionsView, { get: vi.fn(async () => ({ total: 0, corrections: [] })) })
    expect(w.find('.corr-empty .empty-state-text').text()).toBe('Im gewählten Zeitraum gibt es keine Korrekturen.')
    const failed = await mountWith(CorrectionsView, { get: vi.fn(async () => Promise.reject(httpError(500))) })
    expect(failed.find('[role="alert"]').text()).toContain('Die Korrekturen konnten nicht geladen werden.')
  })
})

describe('reason when overwriting a value', () => {
  it('asks for "Grund der Korrektur" after the overwrite warning and sends it', async () => {
    let call = 0
    const post = vi.fn(async (_p: string, _body: unknown) => {
      call++
      if (call === 1) throw httpError(409, { warnings: ['Zu diesem Zeitpunkt gibt es bereits einen Wert.'], reasonRequired: true })
      return { timestamp: new Date(2026, 10, 12).toISOString(), value: 12, warnings: [] }
    })
    const w = await mountWith(EntryDialog, { get: vi.fn(async () => entryInfo()), post }, { rowId: 8100 })
    expect(w.find('.corr-reason').exists()).toBe(false)
    await w.find('input.entry-value').setValue('12')
    await w.find('form').trigger('submit')
    await flushPromises()
    expect(w.find('.entry-warnings').text()).toContain('bereits einen Wert')
    expect(w.find('.corr-reason label').text()).toContain('Grund der Korrektur')
    expect(w.find('.entry-force').attributes('disabled')).toBeDefined()
    await w.find('.corr-reason textarea').setValue('Tippfehler')
    expect(w.find('.entry-force').attributes('disabled')).toBeUndefined()
    await w.find('.entry-force').trigger('click')
    await flushPromises()
    expect(post.mock.calls[1][1]).toMatchObject({ value: 12, confirm: true, reason: 'Tippfehler' })
    expect(w.emitted('saved')).toHaveLength(1)
  })

  it('a 400 reasonRequired shows the field too', async () => {
    const post = vi.fn(async () => {
      throw httpError(400, { error: 'reasonRequired' })
    })
    const w = await mountWith(EntryDialog, { get: vi.fn(async () => entryInfo()), post }, { rowId: 8100 })
    await w.find('input.entry-value').setValue('12')
    await w.find('form').trigger('submit')
    await flushPromises()
    expect(w.find('.corr-reason').exists()).toBe(true)
    expect(w.find('.edit-error').text()).toBe('Bitte einen Grund der Korrektur angeben.')
    expect(w.find('.entry-force').attributes('disabled')).toBeDefined()
  })
})

describe('marker "korrigiert"', () => {
  it('marks corrected history values; a click shows old → new, user, reason and source', async () => {
    const history = {
      unit: 'm²',
      rowId: 5100,
      samples: [
        { timestamp: '2026-11-01T00:00:00.000+01:00', value: 46, note: null, corrected: 2 },
        { timestamp: '2026-10-01T00:00:00.000+02:00', value: 42, note: null },
      ],
    }
    const get = vi.fn(async (path: string) => {
      if (path.startsWith('/web/registers/objects/')) return history
      if (path.startsWith('/web/rows/5100/corrections')) {
        return {
          rowId: 5100,
          name: 'Fläche',
          unit: 'm²',
          corrections: [correction(), correction({ id: 2, oldValue: '44', newValue: '45', changedAt: '2026-11-10T09:00:00.000+01:00', reason: 'Nachmessung', source: 'cc' })],
        }
      }
      throw new Error('unexpected ' + path)
    })
    const w = await mountWith(RegisterDetails, { get }, { kind: 'basedata', row: baseData(5100, { name: 'Musterwerk - Fläche' }), columns: [], today: '2026-11-12' })
    const markers = w.findAll('.corr-marker')
    expect(markers).toHaveLength(1)
    expect(markers[0].text()).toBe('korrigiert')
    await markers[0].trigger('click')
    await flushPromises()
    const call = String(get.mock.calls.find((c) => String(c[0]).includes('/corrections'))![0])
    expect(call).toBe('/web/rows/5100/corrections?from=2026-11-01T00%3A00%3A00.000%2B01%3A00&until=2026-11-01T00%3A00%3A00.000%2B01%3A00&lang=de')
    const items = last(w).findAll('.corr-detail-item')
    expect(items).toHaveLength(2)
    expect(items[0].find('.corr-old').text()).toBe('45')
    expect(items[0].find('.corr-new').text()).toBe('46')
    expect(items[0].text()).toContain('Max Muster')
    expect(items[0].text()).toContain('Tippfehler')
    expect(items[0].text()).toContain('Web: Werterfassung')
    expect(items[1].text()).toContain('Nachmessung')
    expect(items[1].text()).toContain('Control Center')
  })

  it('the delete of a manual value needs a reason', async () => {
    const history = { unit: 'm²', rowId: 5100, samples: [{ timestamp: '2026-11-01T00:00:00.000+01:00', value: 45, note: 'Manuelle Dateneingabe', manual: true, canDelete: true }] }
    const del = vi.fn(async () => undefined)
    const w = await mountWith(RegisterDetails, { get: vi.fn(async () => history), delete: del }, { kind: 'basedata', row: baseData(5100, { canEnter: true }), columns: [], today: '2026-11-12' })
    await w.find('.reg-value-delete').trigger('click')
    expect(last(w).find('.edit-submit').attributes('disabled')).toBeDefined()
    await last(w).find('.edit-submit').trigger('click')
    expect(del).not.toHaveBeenCalled()
    await last(w).find('.corr-reason textarea').setValue('Doppelt erfasst')
    await last(w).find('.edit-submit').trigger('click')
    await flushPromises()
    expect(del).toHaveBeenCalledWith('/web/rows/5100/values?timestamp=2026-11-01T00%3A00%3A00.000%2B01%3A00&reason=Doppelt%20erfasst')
  })

  it('marks corrected cells of the analysis table and opens their changes', async () => {
    const t1 = new Date(2026, 10, 1).getTime()
    const t2 = new Date(2026, 10, 2).getTime()
    const config = { id: 1, name: 'A', charts: [{ id: 0, name: 'Tabelle', type: 'TABLE', rows: [{ key: 'a', objectId: 8100, name: 'Strom' }] }] }
    const data = { from: '2026-11-01T00:00:00Z', to: '2026-11-03T00:00:00Z', charts: [{ id: 0, rows: [{ key: 'a', status: 'OK', unit: 'kWh', samples: [[t1, 5, null], [t2, 6, null]], corrected: [t2] }] }] }
    const [chart] = buildChartViews(config as never, data as never, '–')
    const get = vi.fn(async (_p: string) => ({ rowId: 8100, name: 'Strom', unit: 'kWh', corrections: [correction({ timestamp: new Date(t2).toISOString(), oldValue: '9', newValue: '6' })] }))
    const ctx = { locale: 'de', labels: { noData: '', noPermission: '', error: '', count: '' } }
    const w = await mountWith(DataTable, { get }, { chart, ctx })
    const dots = w.findAll('.corr-dot-btn')
    expect(dots).toHaveLength(1)
    await dots[0].trigger('click')
    await flushPromises()
    const q = new URLSearchParams(String(get.mock.calls[0][0]).split('?')[1])
    expect(q.get('from')).toBe(new Date(t2).toISOString())
    expect(last(w).find('.corr-new').text()).toBe('6')
  })
})
