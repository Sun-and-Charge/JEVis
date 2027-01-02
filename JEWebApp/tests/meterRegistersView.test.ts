/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type DOMWrapper, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { MeterRegister, RegisterList, RegisterRow } from '../src/api/registers'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import RegisterView from '../src/views/RegisterView.vue'
import { httpError } from './fixtures/edit'
import { group, meter, registerList } from './fixtures/registers'

/* R05: section "Zählwerke" on the meters page, its dialogs and the meter exchange with registers (neutral data). */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []
const V1 = '2026-11-01T10:00:00.000+01:00'
const V2 = '2026-11-20T10:00:00.000+01:00'

function reg(id: number | null, name: string, kind: string, overrides: Partial<MeterRegister> = {}): MeterRegister {
  return {
    id,
    name,
    code: null,
    kind,
    main: false,
    read: true,
    countsToConsumption: false,
    decimals: null,
    remarks: null,
    version: V1,
    row: { id: (id ?? 1) + 100, name: 'Musterwerk ' + name, unit: 'kWh' },
    last: { value: 1234.5, timestamp: '2026-11-10T23:45:00.000+01:00' },
    ...overrides,
  }
}

const HT = reg(7001, 'HT', 'HT', { main: true, code: '1-0:1.8.1', countsToConsumption: true })
const NT = reg(7002, 'NT', 'NT', { code: '1-0:1.8.2', countsToConsumption: true })
const TOTAL = reg(7003, 'Gesamt', 'TOTAL', { code: '1-0:1.8.0', countsToConsumption: true })
const FLOW = reg(7004, 'Vorlauf', 'TEMPERATURE', { read: false, row: { id: 7104, name: 'Musterwerk Vorlauf', unit: '°C' } })

function meterRow(overrides: Partial<RegisterRow> = {}): RegisterRow {
  return meter(5101, { name: 'Hauptzähler', canEnter: true, canWrite: true, canDelete: true, meterRegisters: [HT, NT, FLOW], canEditRegisters: true, ...overrides })
}

const list = (row: RegisterRow = meterRow()): RegisterList => registerList('meters', [group('5001', [row], { name: 'Musterwerk' })])

function api(rows: () => RegisterList, extra: Record<string, unknown> = {}) {
  return vi.fn(async (path: string) => {
    for (const [prefix, answer] of Object.entries(extra)) if (path.startsWith(prefix)) return typeof answer === 'function' ? (answer as () => unknown)() : answer
    if (path.startsWith('/web/registers/objects/')) return { unit: 'kWh', samples: [] }
    if (path.startsWith('/web/registers/meters?')) return rows()
    throw new Error('unexpected ' + path)
  })
}

async function mountView(http: Partial<Record<'get' | 'post' | 'put' | 'delete', Fn>>) {
  Object.assign(useAuthStore().http, { getBlob: vi.fn(async () => new Blob(['x'])), ...http })
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: Stub }] })
  await router.push('/')
  const wrapper = mount(RegisterView, { props: { kind: 'meters' }, global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  await wrapper.find('tbody tr.mod-row button.mod-toggle').trigger('click')
  await flushPromises()
  return wrapper
}

const dialogs = () => Array.from(document.body.querySelectorAll<HTMLElement>('[role="dialog"]'))
const dialog = (w: VueWrapper) => w.find('[role="dialog"]')
const sp = (s: string) => s.replace(/\s+/g, ' ').trim()
function control(w: VueWrapper, label: string): DOMWrapper<HTMLInputElement> {
  const l = dialog(w)
    .findAll('label')
    .find((x) => sp(x.text()).replace(/\s*\[.*\]$/, '') === label)
  if (!l) throw new Error('no field ' + label)
  return dialog(w).find<HTMLInputElement>('#' + l.attributes('for'))
}
const submit = async (w: VueWrapper) => {
  await dialog(w).find('form').trigger('submit')
  await flushPromises()
}

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
  window.localStorage.clear()
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
})

describe('section "Zählwerke"', () => {
  it('lists the registers with kind, counts, row and last value', async () => {
    const w = await mountView({ get: api(() => list()) })
    const section = w.find('.mreg-section')
    expect(section.find('h3').text()).toBe('Zählwerke')
    const rows = section.findAll('tr.mreg-row')
    expect(rows.map((r) => sp(r.find('td').text()))).toEqual(['HT Hauptzählwerk', 'NT', 'Vorlauf wird nicht abgelesen'])
    expect(sp(rows[0].text())).toContain('1-0:1.8.1')
    expect(sp(rows[0].text())).toContain('HT (Hochtarif)')
    expect(sp(rows[0].text())).toContain('zählt zum Verbrauch')
    expect(sp(rows[0].text())).toContain('Musterwerk HT')
    expect(sp(rows[0].text())).toContain('1.234,5 kWh')
    expect(sp(rows[2].text())).toContain('Temperatur')
    expect(sp(rows[2].text())).toContain('zählt nicht')
    /* the main register without own object cannot be edited, the others can */
    expect(section.findAll('.mreg-edit')).toHaveLength(3)
    expect(section.find('.mreg-add').exists()).toBe(true)
    expect(section.find('.mreg-take').text()).toBe('Aus Datenquelle übernehmen')
    expect(section.find('.mreg-double').exists()).toBe(false)
  })

  it('warns when HT/NT and the total register count', async () => {
    const w = await mountView({ get: api(() => list(meterRow({ meterRegisters: [HT, NT, TOTAL] }))) })
    const hint = w.find('.mreg-double')
    expect(hint.attributes('role')).toBe('status')
    expect(hint.text()).toContain('Gesamt')
    expect(hint.text()).toContain('doppelt gezählt')
  })

  it('read-only without canEditRegisters; no section for a meter without registers and right', async () => {
    let w = await mountView({ get: api(() => list(meterRow({ canEditRegisters: false }))) })
    expect(w.find('.mreg-section').exists()).toBe(true)
    expect(w.find('.mreg-edit').exists()).toBe(false)
    expect(w.find('.mreg-add').exists()).toBe(false)
    w.unmount()
    mounted.pop()
    w = await mountView({ get: api(() => list(meterRow({ meterRegisters: undefined, canEditRegisters: undefined }))) })
    expect(w.find('.mreg-section').exists()).toBe(false)
  })

  it('adds a register: kind sets the default of "zählt zum Verbrauch", row from the row picker', async () => {
    const tree = [{ id: 3002, name: 'Musterwerk Strom NT', class: 'Data', hasChildren: false, selectable: true, unit: 'kWh', attributes: ['Value'] }]
    const get = api(() => list(meterRow({ meterRegisters: [HT] })), { '/web/rows/tree': tree })
    const post = vi.fn(async (_p: string, body: { name: string }) => reg(7010, body.name, 'NT'))
    const w = await mountView({ get, post })
    await w.find('.mreg-add').trigger('click')
    await flushPromises()
    expect(dialog(w).find('h2').text()).toBe('Zählwerk hinzufügen')

    await submit(w)
    expect(post).not.toHaveBeenCalled()
    expect(control(w, 'Name').attributes('aria-invalid')).toBe('true')
    expect(document.activeElement).toBe(control(w, 'Name').element)

    await control(w, 'Name').setValue('NT')
    await control(w, 'Kennung').setValue('1-0:1.8.2')
    const kind = dialog(w).find<HTMLSelectElement>('select')
    expect(kind.findAll('option').map((o) => o.text())).toContain('NT (Niedertarif)')
    const counts = dialog(w).find<HTMLInputElement>('.mreg-counts input')
    expect(counts.element.checked).toBe(false)
    await kind.setValue('NT')
    expect(counts.element.checked).toBe(true)
    await kind.setValue('TOTAL')
    /* TOTAL with an HT register on the meter: not counted */
    expect(counts.element.checked).toBe(false)
    await kind.setValue('NT')

    await dialog(w).find('.mreg-row-pick').trigger('click')
    await flushPromises()
    const picker = dialogs()[1]
    const radio = picker.querySelector<HTMLInputElement>('input[type="radio"]')!
    radio.checked = true
    radio.dispatchEvent(new Event('change'))
    await flushPromises()
    picker.querySelector<HTMLButtonElement>('.rp-submit')!.click()
    await flushPromises()
    expect(dialog(w).find('.mreg-row-value').text()).toBe('Musterwerk Strom NT [kWh]')

    await control(w, 'Nachkommastellen').setValue('12')
    await submit(w)
    expect(post).not.toHaveBeenCalled()
    expect(dialog(w).text()).toContain('ganze Zahl von 0 bis 10')
    await control(w, 'Nachkommastellen').setValue('2')
    await submit(w)
    expect(post).toHaveBeenCalledWith('/web/registers/meters/5101/meter-registers?lang=de', {
      name: 'NT',
      code: '1-0:1.8.2',
      kind: 'NT',
      rowId: 3002,
      countsToConsumption: true,
      decimals: 2,
      remarks: null,
    })
    expect(dialog(w).exists()).toBe(false)
    expect(w.find('.mreg-message').text()).toBe('Zählwerk „NT“ angelegt.')
    expect(get.mock.calls.filter((c) => c[0] === '/web/registers/meters?lang=de')).toHaveLength(2)
  })

  it('edits with the version; 409 offers "Neu laden"', async () => {
    const current = { ...NT, name: 'NT neu', version: V2 }
    const put = vi.fn().mockRejectedValueOnce(httpError(409, current)).mockResolvedValueOnce(current)
    const w = await mountView({ get: api(() => list()), put })
    await w.findAll('.mreg-edit')[1].trigger('click')
    await flushPromises()
    expect(dialog(w).find('h2').text()).toBe('Zählwerk „NT“ bearbeiten')
    await submit(w)
    expect(put).not.toHaveBeenCalled()
    expect(dialog(w).text()).toContain('Keine Änderungen')

    await control(w, 'Bemerkungen').setValue('Wärmepumpe')
    await submit(w)
    expect(put).toHaveBeenCalledWith('/web/registers/meters/5101/meter-registers/7002?lang=de', expect.objectContaining({ remarks: 'Wärmepumpe', version: V1, name: 'NT' }))
    expect(dialog(w).find('.reg-conflict').exists()).toBe(true)
    await dialog(w).find('.reg-conflict-reload').trigger('click')
    expect(control(w, 'Name').element.value).toBe('NT neu')
    await control(w, 'Bemerkungen').setValue('Wärmepumpe')
    await submit(w)
    expect(put).toHaveBeenLastCalledWith('/web/registers/meters/5101/meter-registers/7002?lang=de', expect.objectContaining({ name: 'NT neu', version: V2 }))
    expect(w.find('.mreg-message').text()).toBe('Zählwerk „NT neu“ gespeichert.')
  })

  it('deletes after confirming, with the version', async () => {
    const del = vi.fn(async () => undefined)
    const w = await mountView({ get: api(() => list()), delete: del })
    await w.findAll('.mreg-delete')[1].trigger('click')
    await flushPromises()
    expect(dialog(w).text()).toContain('Das Zählwerk „NT“ wird in den Papierkorb verschoben.')
    expect(del).not.toHaveBeenCalled()
    await w.findAll('[role="dialog"] button').find((b) => b.text() === 'Löschen')!.trigger('click')
    await flushPromises()
    expect(del).toHaveBeenCalledWith(`/web/registers/meters/5101/meter-registers/7002?version=${encodeURIComponent(V1)}`)
    expect(w.find('.mreg-message').text()).toContain('in den Papierkorb verschoben')
  })

  it('takes over registers from the data source: DEVICE preselected, SOURCE not', async () => {
    const candidates = {
      canCreate: true,
      candidates: [
        { channel: { id: 9101, name: '1.8.2', className: 'MSCONS Data Point' }, row: { id: 2002, name: 'Strom NT', unit: 'kWh' }, code: '1-1:1.8.2', kind: 'NT', name: 'NT', countsToConsumption: true, match: 'DEVICE', main: false },
        { channel: { id: 9102, name: '1.8.0', className: 'MSCONS Data Point' }, row: { id: 2003, name: 'Strom Nachbar', unit: 'kWh' }, code: '1-1:1.8.0', kind: 'TOTAL', name: 'Strom Nachbar', countsToConsumption: false, match: 'SOURCE', main: false },
      ],
    }
    const get = api(() => list(meterRow({ meterRegisters: [HT] })), { '/web/registers/meters/5101/meter-registers/candidates': candidates })
    const post = vi.fn(async (_p: string, body: { name: string }) => reg(7020, body.name, 'NT'))
    const w = await mountView({ get, post })
    await w.find('.mreg-take').trigger('click')
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/web/registers/meters/5101/meter-registers/candidates?lang=de')
    const boxes = dialog(w).findAll<HTMLInputElement>('input[type="checkbox"]')
    expect(boxes.map((b) => b.element.checked)).toEqual([true, false])
    expect(dialog(w).text()).toContain('Gleiches Gerät')
    expect(dialog(w).text()).toContain('Gleiche Datenquelle')
    expect(dialog(w).find('.mreg-candidates-take').text()).toBe('Übernehmen (1)')
    await dialog(w).find('.mreg-candidates-take').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledTimes(1)
    expect(post).toHaveBeenCalledWith('/web/registers/meters/5101/meter-registers?lang=de', {
      name: 'NT',
      code: '1-1:1.8.2',
      kind: 'NT',
      rowId: 2002,
      countsToConsumption: true,
      decimals: null,
      remarks: null,
    })
    expect(dialog(w).exists()).toBe(false)
    expect(w.find('.mreg-message').text()).toBe('Ein Zählwerk übernommen.')
  })

  it('meter exchange asks old and new reading per further register', async () => {
    const post = vi.fn(async () => ({ samples: [] }))
    const row = meterRow({
      exchangeRegisters: [
        { row: 14101, name: 'HT', unit: 'kWh', main: true },
        { row: 7102, name: 'NT', code: '1-0:1.8.2', unit: 'kWh', last: { value: 800.5, timestamp: null } },
      ],
    })
    const w = await mountView({ get: api(() => list(row)), post })
    await w.find('.reg-exchange-btn').trigger('click')
    await flushPromises()
    const sets = dialog(w).findAll('fieldset.reg-xchg-register')
    expect(sets).toHaveLength(1)
    expect(sp(sets[0].find('legend').text())).toBe('Zählwerk „NT“ (1-0:1.8.2)')
    expect(sets[0].text()).toContain('Letzter Stand: 800,5 kWh')

    const fields = (i: number) => dialog(w).findAll<HTMLInputElement>('input[type="text"]')[i]
    await dialog(w).find<HTMLInputElement>('input[type="datetime-local"]').setValue('2026-11-10T08:15')
    await fields(0).setValue('1000')
    await fields(1).setValue('0')
    await submit(w)
    expect(post).not.toHaveBeenCalled()
    expect(fields(2).attributes('aria-invalid')).toBe('true')
    expect(document.activeElement).toBe(fields(2).element)
    await fields(2).setValue('800,5')
    await fields(3).setValue('0')
    await submit(w)
    expect(post).toHaveBeenCalledWith(
      '/web/registers/meters/5101/exchange?lang=de',
      expect.objectContaining({ oldReading: 1000, newReading: 0, confirm: false, registers: [{ row: 7102, oldReading: 800.5, newReading: 0 }] }),
    )
  })
})
