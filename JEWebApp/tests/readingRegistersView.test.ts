/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type DOMWrapper, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ReadingList, ReadingMeter, ReadingRegister, ReadingRow, ReviewItem, ReviewList } from '../src/api/readings'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import ReadingsView from '../src/views/ReadingsView.vue'
import { httpError } from './fixtures/edit'

/* R05 reading page with registers (HT / NT and a temperature), neutral data ("Musterwerk", "Hauptzähler"). */

const Stub = defineComponent({ render: () => h('div') })
const App = defineComponent({ render: () => h(RouterView) })
const sp = (s: string) => s.replace(/\s+/g, ' ').trim()
type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []
const NOW = Date.parse('2026-11-13T10:00:00+01:00')

function row(id: number, name: string, overrides: Partial<ReadingRow> = {}): ReadingRow {
  return { id, name, unit: 'kWh', counter: true, period: 'P1M', mode: 'DAY', timeZone: 'Europe/Berlin', limits: null, canEnter: true, canDelete: true, decimals: 1, ...overrides }
}

const readings = (a: number, b: number) => [
  { timestamp: '2026-10-01T00:00:00.000+02:00', value: a, note: null, manual: true, photo: false },
  { timestamp: '2026-09-01T00:00:00.000+02:00', value: b, note: null, manual: true, photo: false },
]

function register(name: string, overrides: Partial<ReadingRegister>): ReadingRegister {
  return { id: null, name, code: null, kind: 'OTHER', main: false, read: true, row: null, due: 'DUE', suggestedTimestamp: '2026-11-01T00:00:00.000+01:00', expected: null, readings: [], problem: null, ...overrides }
}

function meter(id: number, name: string, overrides: Partial<ReadingMeter> = {}): ReadingMeter {
  return {
    id,
    name,
    className: 'Electricity Measurement Instrument',
    classLabel: 'Stromzähler',
    medium: 'ELECTRICITY',
    path: 'Musterwerk',
    serialNumber: 'A-' + id,
    meterPoint: null,
    location: 'Keller',
    canPhoto: true,
    canExchange: true,
    row: row(id + 1000, name + ' - HT'),
    due: 'OVERDUE',
    suggestedTimestamp: '2026-11-01T00:00:00.000+01:00',
    expected: null,
    readings: readings(1100, 1000),
    problem: null,
    ...overrides,
  }
}

const HT = register('HT', { id: 7001, kind: 'HT', code: '1-0:1.8.1', main: true, row: row(6101, 'Hauptzähler - HT'), readings: readings(1100, 1000), due: 'DUE' })
const NT = register('NT', { id: 7002, kind: 'NT', code: '1-0:1.8.2', row: row(6102, 'Hauptzähler - NT'), readings: readings(550, 500), due: 'OVERDUE' })
const TEMP = register('Vorlauf', {
  id: 7003,
  kind: 'TEMPERATURE',
  read: false,
  due: 'NONE',
  row: row(6103, 'Hauptzähler - Vorlauf', { unit: '°C', counter: false, period: null }),
  readings: [{ timestamp: '2026-11-12T08:00:00.000+01:00', value: 55.5, note: null, manual: false, photo: false }],
})

function list(): ReadingList {
  return {
    today: '2026-11-13',
    groups: [
      {
        key: '5001',
        name: 'Musterwerk',
        site: { id: 1001, name: 'Musterwerk' },
        meters: [
          meter(5101, 'Hauptzähler', { row: HT.row, registers: [HT, NT, TEMP] }),
          meter(5102, 'Unterzähler Halle 2', { due: 'DUE' }),
        ],
      },
    ],
  }
}

function review(): ReviewList {
  const item = (overrides: Partial<ReviewItem>): ReviewItem => ({
    meterId: 5101,
    meterName: 'Hauptzähler',
    site: { id: 1001, name: 'Musterwerk' },
    row: { id: 6101, name: 'Hauptzähler - HT', unit: 'kWh', counter: true, canEnter: true, canDelete: true, canNote: true },
    timestamp: '2026-10-01T00:00:00.000+02:00',
    value: 1100,
    note: null,
    manual: true,
    previous: null,
    expected: null,
    issues: ['COUNTER_DECREASE'],
    canExchange: true,
    ...overrides,
  })
  return {
    items: [
      item({ row: { id: 6102, name: 'Hauptzähler - NT', unit: 'kWh', counter: true, canEnter: true, canDelete: true, canNote: true }, value: 550, register: { id: 7002, name: 'NT', code: '1-0:1.8.2', kind: 'NT' } }),
      item({}),
    ],
    count: 2,
    truncated: false,
  }
}

async function mountView(path: string, post: Fn = vi.fn(async (_p: string, body: { timestamp: string; value: number }) => ({ timestamp: '2026-11-01T00:00:00.000+01:00', value: body.value, warnings: [] }))) {
  const get = vi.fn(async (p: string) => {
    if (p === '/web/navigation') return { sites: [], other: { analyses: [], dashboards: [] } }
    if (p === '/web/readings?lang=de') return list()
    if (p === '/web/readings/review?lang=de&days=365') return review()
    throw new Error('GET ' + p)
  })
  const postForm = vi.fn(async () => ({ timestamp: '2026-11-01T00:00:00.000+01:00', file: 'Ablesung.jpg' }))
  Object.assign(useAuthStore().http, { get, post, postForm, getBlob: vi.fn(async () => new Blob(['x'])) })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: Stub },
      { path: '/readings', component: ReadingsView },
    ],
  })
  await router.push(path)
  const wrapper = mount(App, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return { wrapper, get, post, postForm }
}

const dialog = (w: VueWrapper) => w.find('[role="dialog"]')
const button = (w: VueWrapper | DOMWrapper<Element>, text: string) => w.findAll('button').find((b) => sp(b.text()) === text)
const openMeter = async (w: VueWrapper, name: string) => {
  await w.findAll('.rd-row .rd-name').find((b) => sp(b.text()) === name)!.trigger('click')
  await flushPromises()
}
const regInput = (w: VueWrapper, label: string) => {
  const l = dialog(w)
    .findAll('.rd-register label')
    .find((x) => sp(x.text()).startsWith(label))
  if (!l) throw new Error('no register ' + label)
  return dialog(w).find<HTMLInputElement>('#' + l.attributes('for'))
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: vi.fn() }))
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('reading page with registers', () => {
  it('the list shows the meter due state and the number of read registers', async () => {
    const { wrapper: w } = await mountView('/readings')
    const first = w.findAll('.rd-row')[0]
    expect(first.find('.rd-register-count').text()).toBe('2 Zählwerke')
    expect(first.text()).toContain('Überfällig')
    expect(w.findAll('.rd-row')[1].find('.rd-register-count').exists()).toBe(false)
  })

  it('a meter without registers keeps the single input', async () => {
    const { wrapper: w } = await mountView('/readings')
    await openMeter(w, 'Unterzähler Halle 2')
    expect(dialog(w).find('.rd-registers').exists()).toBe(false)
    expect(dialog(w).findAll('input.rd-value')).toHaveLength(1)
    expect(dialog(w).find('.rd-other-registers').exists()).toBe(false)
  })

  it('one input per read register with expected value and last reading; others listed', async () => {
    const { wrapper: w } = await mountView('/readings')
    await openMeter(w, 'Hauptzähler')
    const regs = dialog(w).findAll('.rd-register')
    expect(regs).toHaveLength(2)
    expect(sp(regs[0].find('label').text())).toBe('HT (1-0:1.8.1) [kWh]')
    expect(sp(regs[1].find('label').text())).toBe('NT (1-0:1.8.2) [kWh]')
    expect(regs[1].find('.rd-register-last').text()).toBe('Letzter Stand: 550,0 kWh am 01.10.2026')
    expect(regs[1].find('.rd-expected').text()).toContain('Erwartet:')
    const nt = regInput(w, 'NT')
    expect(nt.attributes('aria-describedby')).toContain('-expected')
    expect(document.activeElement).toBe(regInput(w, 'HT').element)
    await nt.setValue('400')
    expect(regs[1].find('.rd-expected').classes()).toContain('is-outside')
    expect(regs[1].text()).toContain('kleiner als der letzte Stand')

    const others = dialog(w).find('.rd-other-registers')
    expect(others.find('h3').text()).toBe('Weitere Zählwerke (nur Anzeige)')
    expect(sp(others.find('tbody tr').text())).toContain('Vorlauf')
    expect(sp(others.find('tbody tr').text())).toContain('55,5 °C')
  })

  it('saves each filled register with its row; warnings are confirmed together', async () => {
    const post = vi.fn(async (_p: string, body: { timestamp: string; value: number; row?: number; confirm: boolean }) => {
      if (body.row === 6102 && !body.confirm) throw httpError(409, { timestamp: body.timestamp, value: body.value, warnings: ['Der Stand liegt über dem Grenzwert.'] })
      return { timestamp: '2026-11-01T00:00:00.000+01:00', value: body.value, warnings: [] }
    })
    const { wrapper: w, get, postForm } = await mountView('/readings', post)
    await openMeter(w, 'Hauptzähler')

    await dialog(w).find('form').trigger('submit')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    expect(dialog(w).text()).toContain('Bitte mindestens einen Zählerstand eingeben.')
    expect(regInput(w, 'HT').attributes('aria-invalid')).toBe('true')

    await regInput(w, 'HT').setValue('1.150,5')
    await regInput(w, 'NT').setValue('575')
    const file = new File(['x'], 'zaehler.jpg', { type: 'image/jpeg' })
    const photo = dialog(w).find<HTMLInputElement>('input[type="file"]')
    Object.defineProperty(photo.element, 'files', { value: [file], configurable: true })
    await photo.trigger('change')
    await dialog(w).find('form').trigger('submit')
    await flushPromises()

    expect(post).toHaveBeenCalledTimes(2)
    expect(post.mock.calls[0][0]).toBe('/web/readings/5101?lang=de')
    expect(post.mock.calls[0][1]).toMatchObject({ value: 1150.5, row: 6101, confirm: false, note: null })
    expect(post.mock.calls[1][1]).toMatchObject({ value: 575, row: 6102, confirm: false })
    const warnings = dialog(w).find('.entry-warnings')
    expect(warnings.attributes('role')).toBe('alert')
    expect(warnings.text()).toContain('NT: Der Stand liegt über dem Grenzwert.')
    expect(dialog(w).find('.rd-register-saved').exists()).toBe(true)
    expect(regInput(w, 'HT').element.disabled).toBe(true)
    expect(postForm).not.toHaveBeenCalled()

    await button(dialog(w), 'Trotzdem speichern')!.trigger('click')
    await flushPromises()
    /* only NT again, now confirmed; HT is not written twice */
    expect(post).toHaveBeenCalledTimes(3)
    expect(post.mock.calls[2][1]).toMatchObject({ value: 575, row: 6102, confirm: true })
    /* the photo once per meter */
    expect(postForm).toHaveBeenCalledTimes(1)
    /* "Speichern & weiter": the next due meter is open */
    expect(dialog(w).find('h2').text()).toBe('Unterzähler Halle 2')
    expect(w.find('.rd-message').text()).toBe('2 Zählerstände von „Hauptzähler“ am 01.11.2026 gespeichert.')
    expect(get.mock.calls.filter((c) => c[0] === '/web/readings?lang=de').length).toBeGreaterThan(1)
  })

  it('a single filled register is saved alone (with its row)', async () => {
    const { wrapper: w, post } = await mountView('/readings')
    await openMeter(w, 'Hauptzähler')
    await regInput(w, 'NT').setValue('575')
    await dialog(w).find('form').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledTimes(1)
    expect(post.mock.calls[0][1]).toMatchObject({ value: 575, row: 6102 })
    expect(w.find('.rd-message').text()).toContain('„Hauptzähler“ gespeichert: 575,0 kWh')
  })

  it('the exchange dialog of the reading page asks for the NT register', async () => {
    const { wrapper: w } = await mountView('/readings')
    await openMeter(w, 'Hauptzähler')
    await dialog(w).find('.rd-exchange').trigger('click')
    await flushPromises()
    const sets = w.findAll('fieldset.reg-xchg-register')
    expect(sets).toHaveLength(1)
    expect(sp(sets[0].find('legend').text())).toBe('Zählwerk „NT“ (1-0:1.8.2)')
  })
})

describe('review with registers', () => {
  it('shows the register next to the meter and names it in the decision', async () => {
    const post = vi.fn(async (_p: string, body: { timestamp: string; action: string }) => ({ timestamp: body.timestamp, action: body.action }))
    const { wrapper: w } = await mountView('/readings?view=review', post)
    const rows = w.findAll('.rd-review-row')
    expect(rows).toHaveLength(2)
    expect(sp(rows[0].find('.rd-review-register').text())).toBe('NT (1-0:1.8.2)')
    expect(rows[1].find('.rd-review-register').exists()).toBe(false)

    await rows[0].find('.rd-review-confirm').trigger('click')
    const confirm = w.findAll('[role="dialog"]').at(-1)!
    expect(confirm.text()).toContain('„Hauptzähler · NT“')
    await button(confirm, 'Bestätigen')!.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/readings/review/5101?lang=de', { timestamp: '2026-10-01T00:00:00.000+02:00', action: 'CONFIRM', comment: null, value: 550, row: 6102 })
  })

  it('corrects a register sample in its row', async () => {
    const post = vi.fn(async (_p: string, body: { timestamp: string; value: number }) => ({ timestamp: body.timestamp, value: body.value, warnings: [] }))
    const { wrapper: w } = await mountView('/readings?view=review', post)
    await w.findAll('.rd-review-row')[0].find('.rd-review-correct').trigger('click')
    await flushPromises()
    expect(dialog(w).find('.rd-registers').exists()).toBe(false)
    await dialog(w).find<HTMLInputElement>('input.rd-value').setValue('560')
    await dialog(w).find('.corr-reason textarea').setValue('Ablesefehler')
    await dialog(w).find('form').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/readings/5101?lang=de', expect.objectContaining({ timestamp: '2026-10-01T00:00:00.000+02:00', value: 560, confirm: true, row: 6102, reason: 'Ablesefehler' }))
  })
})
