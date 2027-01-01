/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter, type Router } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { HttpError } from '../src/api/http'
import type { AttributeField, ObjectDetail } from '../src/api/objects'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { useNavigationStore } from '../src/stores/navigation'
import AdminCo2View from '../src/views/AdminCo2View.vue'
import CompareView from '../src/views/CompareView.vue'
import ObjectForm from '../src/components/objects/ObjectForm.vue'

vi.mock('vue-echarts', () => ({ default: defineComponent({ name: 'VChart', props: ['option'], setup: () => () => h('div', { class: 'vchart' }) }) }))

/* R17 pages "CO₂-Faktoren" and "Zielvergleich", the targets editor and the action plan media with a mocked API; neutral data. */

const Stub = defineComponent({ render: () => h('div') })
type Fn = ReturnType<typeof vi.fn>
type Http = Partial<Record<'get' | 'post' | 'put', Fn>>
const mounted: VueWrapper[] = []

const SCOPE = { sysAdmin: false, sites: [{ id: 1, name: 'Musterwerk', className: 'Organization', groupDirectory: null, userDirectory: null, canManage: true }] }

const SITE = {
  site: { id: 1, name: 'Musterwerk' },
  factors: [
    { id: 10, name: 'Strommix', medium: 'ELECTRICITY', source: 'UBA Strommix 2025', unit: 'g/kWh', values: [{ validFrom: '2025-01-01', value: 380 }, { validFrom: '2026-01-01', value: 363 }], conflict: false },
    { id: 11, name: 'Erdgas', medium: 'GAS', source: 'Lieferantenangabe', unit: 'g/kWh', values: [{ validFrom: '2025-01-01', value: 201 }], conflict: true },
  ],
  rows: [
    { id: 20, dataId: 19, name: 'Gas - Werkstatt', path: ['Musterwerk', 'Halle 1'], medium: 'GAS', unit: 'kWh', kwhFactor: 1, countsToTotal: true, factorId: 11, factorReason: 'SITE_TABLE', co2RowId: null, co2CalcId: null, status: 'MISSING' },
    { id: 21, dataId: 18, name: 'Strom - Halle 1', path: 'Musterwerk › Halle 1', medium: 'ELECTRICITY', unit: 'MWh', kwhFactor: 1000, countsToTotal: false, factorId: 12, factorReason: 'OVERRIDE', co2RowId: 30, co2CalcId: 31, status: 'OK' },
    { id: 22, dataId: 17, name: 'Wasser', path: null, medium: 'WATER', unit: 'm³', kwhFactor: null, countsToTotal: false, factorId: null, factorReason: 'NO_FACTOR', co2RowId: null, co2CalcId: null, status: 'NO_ENERGY_UNIT' },
    { id: 24, dataId: 16, name: 'Strom - Gesamt', path: null, medium: 'ELECTRICITY', unit: 'kWh', kwhFactor: 1, countsToTotal: true, factorId: 10, factorReason: 'SITE_TABLE', co2RowId: 32, co2CalcId: 33, status: 'OK', nested: true, canWrite: false },
  ],
  planSuggestions: [{ planId: 4, planName: 'Aktionsplan Musterwerk', mediumId: 'Wärme', mediumName: 'Wärme', dataMedium: 'HEAT', co2: 0.2 }],
}

/* every request carries the app's language (`lang`); the mocks get the path without it */
const stripLang = (p: string) => p.replace(/([?&])lang=[^&]*(&?)/, (_m, sep: string, amp: string) => (amp ? sep : '')).replace(/\?$/, '')

function install(http: Http) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'admin' }
  const wrapped: Record<string, unknown> = {}
  for (const [k, fn] of Object.entries(http)) wrapped[k] = (p: string, ...rest: unknown[]) => (fn as unknown as (...a: unknown[]) => unknown)(stripLang(p), ...rest)
  Object.assign(auth.http, wrapped)
}

function getMock(extra: Record<string, unknown> = {}) {
  return vi.fn(async (p: string) => {
    if (p in extra) {
      const answer = extra[p]
      if (answer instanceof Error) throw answer
      return typeof answer === 'function' ? (answer as () => unknown)() : answer
    }
    if (p === '/web/admin/scope') return SCOPE
    throw new Error('unexpected GET ' + p)
  })
}

function makeRouter(): Router {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: Stub },
      { path: '/admin/objects/:id(\\d+)?', name: 'adminObjects', component: Stub },
      { path: '/admin/co2', name: 'adminCo2', component: Stub },
      { path: '/compare', name: 'compare', component: Stub },
    ],
  })
}

async function mountView<C>(component: C, path: string, http: Http, before?: () => void) {
  install(http)
  before?.()
  const router = makeRouter()
  await router.push(path)
  const wrapper = mount(component as never, { global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(wrapper)
  await flushPromises()
  return { wrapper, router }
}

const dialog = () => document.body.querySelector<HTMLElement>('[role="dialog"]')
const buttonByText = (root: ParentNode, text: string) => Array.from(root.querySelectorAll('button')).find((b) => b.textContent!.trim() === text)
const click = async (el: Element | null | undefined) => {
  ;(el as HTMLElement).click()
  await flushPromises()
}
const typeInto = async (el: Element | null | undefined, value: string, event = 'input') => {
  const input = el as HTMLInputElement | HTMLSelectElement
  input.value = value
  input.dispatchEvent(new Event(event))
  await flushPromises()
}

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

/* ------------------------------------------------------------------ CO₂-Faktoren */

describe('page "CO₂-Faktoren"', () => {
  const sitesAnswer = [{ id: 1, name: 'Musterwerk', factors: 2, co2Rows: 1 }]

  it('shows factors, rows, statuses and suggestions of the site', async () => {
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': SITE })
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get })
    expect(wrapper.find('#co2-site').text()).toContain('Musterwerk (2 Faktoren, 1 CO₂-Zeilen)')
    const factors = wrapper.findAll('tr.co2-factor')
    expect(factors).toHaveLength(2)
    expect(factors[0].text()).toContain('Strom')
    expect(factors[0].text()).toContain('UBA Strommix 2025')
    expect(factors[0].text()).toContain('ab 01.01.2025: 380 g/kWh')
    expect(factors[1].find('.co2-conflict').text()).toBe('Konflikt')
    const rows = wrapper.findAll('tr.co2-row')
    expect(rows).toHaveLength(4)
    expect(rows[0].text()).toContain('Musterwerk › Halle 1')
    expect(rows[0].find('.co2-status').text()).toBe('fehlt')
    expect(rows[0].find('.co2-factor-text').text()).toBe('Tabelle: Erdgas')
    expect(rows[0].find<HTMLInputElement>('input.co2-counts').element.checked).toBe(true)
    expect(rows[1].find('.co2-factor-text').text()).toBe('Eigener Faktor: 12')
    expect(rows[1].find('.co2-status').text()).toBe('aktuell')
    expect(rows[1].find('input.co2-select').exists()).toBe(false)
    expect(rows[2].find('.co2-status').text()).toBe('keine Energieeinheit')
    expect(rows[0].find('a.co2-override').attributes('href')).toBe('/admin/objects/19')
    expect(rows[3].find('.co2-nested').text()).toBe('doppelt gezählt?')
    expect(rows[3].find<HTMLInputElement>('input.co2-counts').element.disabled).toBe(true)
    expect(rows[1].find('.co2-nested').exists()).toBe(false)
    expect(wrapper.find('.co2-suggestions').text()).toContain('Aktionsplan Musterwerk: Wärme → Wärme, 200 g/kWh')
  })

  it('switches "Zählt zur Summe" and shows a refusal', async () => {
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': SITE })
    const put = vi.fn(async () => ({}))
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get, put })
    const sw = wrapper.findAll('tr.co2-row')[1].find<HTMLInputElement>('input.co2-counts')
    sw.element.checked = true
    await sw.trigger('change')
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/rows/21/counts-to-total', { value: true })
    expect(wrapper.find('.co2-message').text()).toContain('„Strom - Halle 1“: „Zählt zur Summe“ gespeichert.')

    put.mockRejectedValueOnce(new HttpError(400, JSON.stringify({ messages: ['Keine Schreibberechtigung auf „Wasser“.'] })))
    const sw2 = wrapper.findAll('tr.co2-row')[2].find<HTMLInputElement>('input.co2-counts')
    sw2.element.checked = true
    await sw2.trigger('change')
    await flushPromises()
    expect(wrapper.find('.co2-message').text()).toBe('Keine Schreibberechtigung auf „Wasser“.')
    expect(sw2.element.checked).toBe(false)
  })

  it('changes the medium of a row in its select', async () => {
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': SITE })
    const put = vi.fn(async () => ({}))
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get, put })
    const rows = wrapper.findAll('tr.co2-row')
    expect(rows[3].find('select.co2-medium').exists()).toBe(false)
    expect(rows[3].text()).toContain('Strom')
    const select = rows[0].find<HTMLSelectElement>('select.co2-medium')
    expect(select.element.value).toBe('GAS')
    await typeInto(select.element, 'HEAT', 'change')
    expect(put).toHaveBeenCalledWith('/web/rows/20/medium', { medium: 'HEAT' })
    expect(wrapper.find('.co2-message').text()).toContain('„Gas - Werkstatt“: Medium Wärme gespeichert.')
    expect(get.mock.calls.filter((c) => c[0] === '/web/co2/sites/1')).toHaveLength(2)

    put.mockRejectedValueOnce(new HttpError(403, JSON.stringify({ messages: ['Keine Schreibberechtigung auf „Gas - Werkstatt“.'] })))
    const again = wrapper.findAll('tr.co2-row')[0].find<HTMLSelectElement>('select.co2-medium')
    await typeInto(again.element, 'STEAM', 'change')
    expect(wrapper.find('.co2-message').text()).toBe('Dafür fehlt Ihnen die Berechtigung.')
    expect(again.element.value).toBe('GAS')
  })

  it('lists rows without a medium and takes the ticked suggestions over', async () => {
    const without = {
      ...SITE,
      planSuggestions: [],
      rows: [
        ...SITE.rows,
        { id: 40, dataId: 41, name: 'Stromzähler Lager', path: null, medium: null, suggestedMedium: 'ELECTRICITY', unit: 'kWh', countsToTotal: false, factorReason: 'NO_MEDIUM', status: 'NO_MEDIUM' },
        { id: 42, dataId: 43, name: 'Halle 3', path: ['Musterwerk', 'Gas'], medium: null, suggestedMedium: 'GAS', unit: 'kWh', countsToTotal: false, factorReason: 'NO_MEDIUM', status: 'NO_MEDIUM' },
        { id: 44, dataId: 45, name: 'Außentemperatur', path: null, medium: null, suggestedMedium: null, unit: '°C', countsToTotal: false, factorReason: 'NO_MEDIUM', status: 'NO_MEDIUM' },
        { id: 46, dataId: 47, name: 'Wasser Kantine', path: null, medium: null, suggestedMedium: 'WATER', unit: 'm³', countsToTotal: false, factorReason: 'NO_MEDIUM', status: 'NO_MEDIUM', canWrite: false },
      ],
    }
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': without })
    const put = vi.fn(async () => ({ changed: 1 }))
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get, put })
    const section = wrapper.find('.co2-media')
    expect(section.find('.co2-media-summary').text()).toBe('4 Zeilen ohne Medium, für 3 gibt es einen Vorschlag.')
    const items = section.findAll('.co2-media-item')
    expect(items).toHaveLength(2)
    expect(items[0].text()).toContain('Stromzähler Lager')
    expect(items[0].find('strong').text()).toBe('Strom')
    expect(items[1].text()).toContain('Musterwerk › Gas')
    /* the row table shows the suggestion and an empty select */
    const row = wrapper.findAll('tr.co2-row').find((r) => r.attributes('data-id') === '40')!
    expect(row.find<HTMLSelectElement>('select.co2-medium').element.value).toBe('')
    expect(row.find('.co2-suggested').text()).toBe('Vorschlag: Strom')

    await items[1].find('input.co2-media-take').setValue(false)
    expect(section.find('button.co2-media-apply').text()).toBe('Ausgewählte übernehmen (1)')
    await section.find('button.co2-media-apply').trigger('click')
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/co2/sites/1/medium', [{ rowId: 40, medium: 'ELECTRICITY' }])
    expect(wrapper.find('.co2-message').text()).toBe('Medium für 1 Zeilen gespeichert.')
  })

  it('creates CO₂ rows: preview, then run', async () => {
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': SITE })
    const post = vi.fn(async (p: string) => {
      if (p === '/web/co2/sites/1/setup/preview')
        return [
          { rowId: 20, action: 'CREATE', reason: null, calcName: 'CO₂ - Gas - Werkstatt', outputName: 'CO₂ - Gas - Werkstatt', expression: '#{verbrauch} * #{faktor} * 1 / 1000' },
          { rowId: 22, name: 'Wasser', action: 'SKIP', reason: 'NO_ENERGY_UNIT', calcName: null, outputName: null, expression: null },
        ]
      if (p === '/web/co2/sites/1/setup') return { created: 1, updated: 0, skipped: 0, failed: [] }
      throw new Error('unexpected POST ' + p)
    })
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get, post })
    await click(wrapper.find('button.co2-setup').element)
    expect(post).toHaveBeenCalledWith('/web/co2/sites/1/setup/preview', { rowIds: [] })
    const d = dialog()!
    expect(d.querySelector('.co2-setup-item')!.textContent).toContain('Gas - Werkstatt')
    expect(d.querySelector('.co2-setup-item')!.textContent).toContain('anlegen')
    expect(d.querySelector('code')!.textContent).toBe('#{verbrauch} * #{faktor} * 1 / 1000')
    expect(d.querySelectorAll('.co2-setup-item')[1].textContent).toContain('keine Energieeinheit')
    expect(d.querySelectorAll('.co2-setup-item')[1].textContent).not.toContain('NO_ENERGY_UNIT')
    await click(d.querySelector('.co2-setup-apply'))
    expect(post).toHaveBeenLastCalledWith('/web/co2/sites/1/setup', { rowIds: [] })
    expect(dialog()).toBeNull()
    expect(wrapper.find('.co2-message').text()).toContain('1 angelegt, 0 aktualisiert, 0 übersprungen.')
  })

  it('sends the selected rows to the wizard', async () => {
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': SITE })
    const post = vi.fn(async () => [])
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get, post })
    const box = wrapper.findAll('tr.co2-row')[0].find<HTMLInputElement>('input.co2-select')
    box.element.checked = true
    await box.trigger('change')
    expect(wrapper.find('button.co2-setup').text()).toBe('CO₂-Zeilen anlegen (1) …')
    await click(wrapper.find('button.co2-setup').element)
    expect(post).toHaveBeenCalledWith('/web/co2/sites/1/setup/preview', { rowIds: [20] })
    expect(dialog()!.textContent).toContain('Nichts zu tun')
    expect((dialog()!.querySelector('.co2-setup-apply') as HTMLButtonElement).disabled).toBe(true)
  })

  it('edits a factor: changed and new values, server messages', async () => {
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': SITE })
    const put = vi.fn(async () => ({}))
    put.mockRejectedValueOnce(new HttpError(400, JSON.stringify({ messages: ['Wert zu groß.'] })))
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get, put })
    await click(wrapper.findAll('button[data-action="edit-factor"]')[0].element)
    const d = dialog()!
    expect(d.querySelector('h2, [id$="-title"]')!.textContent).toContain('CO₂-Faktor „Strommix“')
    const valueInputs = () => d.querySelectorAll<HTMLInputElement>('.co2-value input[inputmode="decimal"]')
    expect(valueInputs()[1].value).toBe('363')
    await typeInto(valueInputs()[1], '350,5')
    await click(d.querySelector('[data-action="add-value"]'))
    await typeInto(d.querySelectorAll<HTMLInputElement>('.co2-value input[type="date"]')[2], '2027-01-01')
    await typeInto(valueInputs()[2], '340')
    await click(buttonByText(d, 'Speichern'))
    expect(put).toHaveBeenCalledWith('/web/co2/sites/1/factors', [
      { id: 10, medium: 'ELECTRICITY', name: 'Strommix', source: 'UBA Strommix 2025', values: [{ validFrom: '2026-01-01', value: 350.5 }, { validFrom: '2027-01-01', value: 340 }] },
    ])
    expect(d.querySelector('[role="alert"]')!.textContent).toBe('Wert zu groß.')
    await click(buttonByText(d, 'Speichern'))
    expect(dialog()).toBeNull()
    expect(wrapper.find('.co2-message').text()).toBe('Der Faktor „Strommix“ wurde gespeichert.')
  })

  it('checks a new factor before writing', async () => {
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': SITE })
    const put = vi.fn(async () => ({}))
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get, put })
    await click(wrapper.find('button.co2-new-factor').element)
    const d = dialog()!
    await click(buttonByText(d, 'Speichern'))
    expect(put).not.toHaveBeenCalled()
    expect(d.querySelector('.co2-problems')!.textContent).toContain('Bitte ein Medium wählen.')
  })

  it('takes the factors of the action plans', async () => {
    const get = getMock({ '/web/co2/sites': sitesAnswer, '/web/co2/sites/1': SITE })
    const put = vi.fn(async () => ({}))
    const { wrapper } = await mountView(AdminCo2View, '/admin/co2', { get, put })
    await click(wrapper.find('button.co2-take').element)
    const year = new Date().getFullYear()
    expect(put).toHaveBeenCalledWith('/web/co2/sites/1/factors', [{ medium: 'HEAT', name: 'Wärme', source: 'Aktionsplan Aktionsplan Musterwerk', values: [{ validFrom: `${year}-01-01`, value: 200 }] }])
    expect(wrapper.find('.co2-message').text()).toBe('Faktoren übernommen: 1')
  })
})

/* ------------------------------------------------------------------ Zielvergleich */

const NAV = {
  user: { id: 7, name: 'admin', sysAdmin: false },
  sites: [
    { id: 1, name: 'Musterwerk', names: {}, className: 'Organization', parentId: null, analyses: [], dashboards: [] },
    { id: 2, name: 'Halle 1', names: {}, className: 'Building', parentId: 1, analyses: [], dashboards: [] },
  ],
  other: { analyses: [], dashboards: [] },
}

function compareAnswer(year = new Date().getFullYear()) {
  const empty = { actual: null, previousYear: null, target: null, deltaPrevious: null, deltaPreviousPct: null, deltaTarget: null, deltaTargetPct: null, est: null }
  return {
    unit: 'kWh',
    rows: [
      { id: 20, name: 'Gas - Werkstatt' },
      { id: 23, name: 'Gas - Halle 2' },
    ],
    months: [
      { month: `${year}-01`, actual: 1200, previousYear: 1000, target: 1100, deltaPrevious: 200, deltaPreviousPct: 20, deltaTarget: 100, deltaTargetPct: 9.09, est: null },
      { month: `${year}-02`, actual: 800, previousYear: 0, target: 900, deltaPrevious: 800, deltaPreviousPct: null, deltaTarget: -100, deltaTargetPct: -11.11, est: 0.25 },
      { month: `${year}-03`, ...empty },
    ],
    year: { actual: 2000, previousYear: 1000, target: 2000, deltaPrevious: 1000, deltaPreviousPct: 100, deltaTarget: 0, deltaTargetPct: 0, est: 0.1 },
    notes: ['Für „Gas - Halle 2“ gibt es kein Ziel für 2026.'],
  }
}

describe('page "Zielvergleich"', () => {
  /* single-site pages of this file remember their site in the navigation settings; the compare page starts without one */
  beforeEach(() => localStorage.clear())
  async function mountCompare(http: Http, path = '/compare') {
    return mountView(CompareView, path, http, () => {
      useNavigationStore().data = NAV as never
    })
  }

  it('needs an object and, for a site\'s consumption, a medium', async () => {
    const post = vi.fn(async () => compareAnswer())
    const { wrapper } = await mountCompare({ post })
    await wrapper.find('form.compare-form').trigger('submit')
    expect(wrapper.find('.compare-problem').text()).toBe('Wählen Sie einen Standort oder eine Datenreihe.')
    await wrapper.find('#compare-site').setValue('2')
    expect(wrapper.find('#compare-medium').exists()).toBe(true)
    await wrapper.find('form.compare-form').trigger('submit')
    expect(wrapper.find('.compare-problem').text()).toBe('Wählen Sie ein Medium.')
    expect(post).not.toHaveBeenCalled()
    /* CO₂ of a site needs no medium */
    await wrapper.find('input[value="CO2"]').setValue(true)
    expect(wrapper.find('#compare-medium').exists()).toBe(false)
  })

  it('shows chart, months, "–" for missing percentages and the year row', async () => {
    const year = new Date().getFullYear()
    const post = vi.fn(async () => compareAnswer(year - 1))
    const { wrapper } = await mountCompare({ post })
    await wrapper.find('#compare-site').setValue('1')
    await wrapper.find('#compare-medium').setValue('GAS')
    await wrapper.find('#compare-year').setValue(String(year - 1))
    await wrapper.find('form.compare-form').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/targets/compare', { objectId: 1, kind: 'CONSUMPTION', year: year - 1, medium: 'GAS' })
    expect(wrapper.find('.vchart').exists()).toBe(true)
    expect(wrapper.find('.compare-notes').text()).toContain('Für „Gas - Halle 2“ gibt es kein Ziel für 2026.')
    expect(wrapper.find('.compare-rows').text()).toContain('Gas - Werkstatt')
    const months = wrapper.findAll('tr.compare-month')
    expect(months).toHaveLength(12)
    const cells = (i: number) => months[i].findAll('td').map((c) => c.text())
    expect(cells(0)).toEqual(['1.200', '1.000', '+200', '+20,0 %', '1.100', '+100', '+9,1 %'])
    expect(cells(1)[0]).toContain('800')
    expect(months[1].find('.est-tag').text()).toBe('geschätzt 25 %')
    expect(cells(1).slice(1)).toEqual(['0', '+800', '–', '900', '−100', '−11,1 %'])
    expect(cells(2)).toEqual(['', '', '', '', '', '', ''])
    const yearRow = wrapper.find('tr.compare-year-row')
    expect(yearRow.find('th').text()).toBe(`Jahr ${year - 1} (bis einschließlich Februar)`)
    expect(yearRow.findAll('td').map((c) => c.text())[5]).toBe('0')
    expect(wrapper.find('.compare-dash-hint').exists()).toBe(true)
  })

  it('marks a running and an incomplete month: values without deviations, the year without them', async () => {
    const year = new Date().getFullYear()
    const answer = compareAnswer(year)
    answer.months[1] = { ...answer.months[1], deltaPrevious: null, deltaPreviousPct: null, deltaTarget: null, deltaTargetPct: null, status: 'INCOMPLETE', rowsWithValue: 1, rowCount: 2 } as never
    answer.months[2] = { month: `${year}-03`, actual: 300, previousYear: 1000, target: null, deltaPrevious: null, deltaPreviousPct: null, deltaTarget: null, deltaTargetPct: null, est: null, status: 'RUNNING' } as never
    ;(answer.year as Record<string, unknown>).lastMonth = `${year}-01`
    const post = vi.fn(async () => answer)
    const { wrapper } = await mountCompare({ post }, '/compare?row=20&name=Gas%20-%20Werkstatt')
    await flushPromises()
    const months = wrapper.findAll('tr.compare-month')
    expect(months[1].find('.compare-status').text()).toBe('unvollständig (1 von 2 Zeilen)')
    expect(months[1].classes()).toContain('is-marked')
    expect(months[1].findAll('td').map((c) => c.text()).slice(1), 'previous year and target shown, no deviations').toEqual(['0', '', '', '900', '', ''])
    expect(months[2].find('.compare-status').text()).toBe('läuft noch')
    expect(months[2].findAll('td').map((c) => c.text())).toEqual(['300', '1.000', '', '', '', '', ''])
    expect(months[0].find('.compare-status').exists()).toBe(false)
    expect(wrapper.find('tr.compare-year-row th').text()).toBe(`Jahr ${year} (bis einschließlich Januar)`)
    expect(wrapper.find('.compare-status-hint').exists()).toBe(true)
  })

  it('compares a row from the query with a normalised row', async () => {
    const post = vi.fn(async () => compareAnswer())
    const { wrapper } = await mountCompare({ post }, '/compare?row=20&name=Gas%20-%20Werkstatt')
    expect(post).toHaveBeenCalledWith('/web/targets/compare', { objectId: 20, kind: 'CONSUMPTION', year: new Date().getFullYear() })
    expect(wrapper.find('.compare-row-name').text()).toBe('Datenreihe: Gas - Werkstatt')
    expect(wrapper.find('#compare-medium').exists()).toBe(false)
    expect(wrapper.find('.compare-normalised').exists()).toBe(true)
  })

  it('shows the server\'s messages (e.g. mixed units)', async () => {
    const post = vi.fn(async () => {
      throw new HttpError(400, JSON.stringify({ messages: ['Die Zeilen haben verschiedene Einheiten: kWh, m³.'] }))
    })
    const { wrapper } = await mountCompare({ post })
    await wrapper.find('#compare-site').setValue('1')
    await wrapper.find('#compare-medium').setValue('GAS')
    await wrapper.find('form.compare-form').trigger('submit')
    await flushPromises()
    expect(wrapper.find('.compare-error').text()).toBe('Die Zeilen haben verschiedene Einheiten: kWh, m³.')
  })

  it('exports the table as CSV', async () => {
    const post = vi.fn(async () => compareAnswer())
    const created: Blob[] = []
    const urls = { createObjectURL: vi.fn((b: Blob) => (created.push(b), 'blob:x')), revokeObjectURL: vi.fn() }
    Object.assign(URL, urls)
    const { wrapper } = await mountCompare({ post }, '/compare?row=20&name=Gas%20-%20Werkstatt')
    await wrapper.find('button.compare-csv').trigger('click')
    expect(created).toHaveLength(1)
    const text = await created[0].text()
    expect(text).toContain('Monat;Ist [kWh];Vorjahr [kWh]')
    expect(text).toContain('Februar ' + new Date().getFullYear() + ';800;0;800;;900;-100;-11,1;25')
    await wrapper.find('button.compare-xlsx').trigger('click')
    expect(created).toHaveLength(2)
    expect(created[1].type).toBe('application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
  })
})

/* ------------------------------------------------------------------ object form */

function detail(id: number, jevisClass: string, attributes: AttributeField[]): ObjectDetail {
  return {
    object: { id, name: 'Objekt ' + id, jevisClass, classLabel: jevisClass, hasChildren: false, canWrite: true, canCreate: true, canDelete: true, isDirectory: false, parent: { id: 1, name: 'Musterwerk' } },
    attributes,
    version: 'v' + id,
    canWrite: true,
    canDelete: true,
    canCreate: true,
  } as ObjectDetail
}

async function mountForm(objectId: number, http: Http) {
  install(http)
  const router = makeRouter()
  await router.push('/')
  const w = mount(ObjectForm, { props: { objectId }, global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(w)
  await flushPromises()
  return w
}

describe('targets in the object form', () => {
  const fields: AttributeField[] = [
    { name: 'Value', label: 'Wert', editor: 'number', value: 1, displayUnit: 'kWh' },
    { name: 'Targets', label: 'Ziele', editor: 'text', value: '{"targets":[]}', version: 'f-t' },
  ]

  it('edits the yearly targets with their own save', async () => {
    const get = getMock({
      '/web/admin/objects/19': detail(19, 'Data', fields),
      '/web/targets/rows/19': { targets: [{ year: 2026, mode: 'REDUCTION', baseYear: 2024, percent: 10, note: 'bleibt' }], unit: 'kWh' },
    })
    const put = vi.fn(async () => ({}))
    const w = await mountForm(19, { get, put })
    const box = w.find('.obj-targets')
    expect(box.exists()).toBe(true)
    expect(w.findAll('.obj-field, [data-field]').some((f) => f.attributes('data-field') === 'Targets')).toBe(true)
    expect(box.find<HTMLInputElement>('input.target-percent').element.value).toBe('10')
    expect(box.find('a').attributes('href')).toBe('/compare?row=19&name=Objekt+19')
    await click(box.find('button.target-add').element)
    const lines = box.findAll('tr.target-line')
    expect(lines).toHaveLength(2)
    expect(lines[1].find<HTMLInputElement>('input.target-year').element.value).toBe('2027')
    await lines[1].find('select.target-mode').setValue('ABSOLUTE')
    await lines[1].find('input.target-base').setValue('')
    await lines[1].find('input.target-value').setValue('120000')
    await click(box.find('button.target-save').element)
    expect(put).toHaveBeenCalledWith('/web/targets/rows/19', {
      targets: [
        { year: 2026, mode: 'REDUCTION', baseYear: 2024, percent: 10, note: 'bleibt' },
        { year: 2027, mode: 'ABSOLUTE', value: 120000 },
      ],
    })
    expect(box.find('[role="status"]').text()).toBe('Die Ziele wurden gespeichert.')
    /* the generic "Speichern" of the form has nothing to do */
    expect(w.find('.obj-form-foot button[type="submit"]').attributes('disabled')).toBeDefined()
  })

  it('checks the lines before writing', async () => {
    const get = getMock({ '/web/admin/objects/19': detail(19, 'Data', fields), '/web/targets/rows/19': { targets: [], unit: 'kWh' } })
    const put = vi.fn(async () => ({}))
    const w = await mountForm(19, { get, put })
    expect(w.find('.targets-empty').exists()).toBe(true)
    await click(w.find('button.target-add').element)
    await w.find('input.target-percent').setValue('150')
    await click(w.find('button.target-save').element)
    expect(put).not.toHaveBeenCalled()
    expect(w.find('.targets-problems').text()).toContain('Zeile 1: Bitte Prozent zwischen −100 und 100 eingeben.')
  })

  it('is read-only without write right on the row', async () => {
    const get = getMock({ '/web/admin/objects/19': detail(19, 'Data', fields), '/web/targets/rows/19': { targets: [{ year: 2026, mode: 'ABSOLUTE', value: 5 }], unit: 'kWh', canWrite: false } })
    const w = await mountForm(19, { get })
    expect(w.find<HTMLInputElement>('input.target-value').element.disabled).toBe(true)
    expect(w.find('button.target-save').exists()).toBe(false)
    expect(w.find('button.target-add').exists()).toBe(false)
  })

  it('keeps the generic editor for other classes', async () => {
    const get = getMock({ '/web/admin/objects/40': detail(40, 'Emission Factor', fields) })
    const w = await mountForm(40, { get })
    expect(w.find('.obj-targets').exists()).toBe(false)
  })
})

describe('action plan media in the object form', () => {
  const media = [
    { id: 'Strom', name: 'Strom', co2: 0.366, extra: 'bleibt' },
    { id: 'Wärme', name: 'Wärme', co2: 0.2 },
  ]
  const fields: AttributeField[] = [{ name: 'Custom Medium', label: 'Medien', editor: 'text', value: JSON.stringify(media), version: 'f-m' }]
  const plans = {
    today: '2026-12-11',
    plans: [
      {
        id: 50,
        name: 'Aktionsplan Musterwerk',
        media: [
          { id: 'Strom', name: 'Strom', co2: 0.363, co2Source: { kind: 'TABLE', factorId: 10, validFrom: '2026-01-01', name: 'Strommix' } },
          { id: 'Wärme', name: 'Wärme', co2: 0.2, co2Source: { kind: 'PLAN' } },
        ],
        actions: [],
      },
    ],
  }

  it('shows the table factor read-only and edits data medium and own factor', async () => {
    const get = getMock({ '/web/admin/objects/50': detail(50, 'Action Plan v2', fields), '/web/actionplans': plans })
    const put = vi.fn(async () => ({}))
    const w = await mountForm(50, { get, put })
    const rows = w.findAll('tr.plan-medium')
    expect(rows).toHaveLength(2)
    expect(rows[0].find('.plan-co2-table').text()).toBe('0,363 kg/kWh aus der Faktortabelle')
    expect(rows[0].find('.plan-co2-source').text()).toBe('„Strommix“, gültig ab 01.01.2026')
    expect(rows[0].find('input.plan-co2').exists()).toBe(false)
    expect(rows[0].find('select.plan-data-medium option').text()).toBe('automatisch (Strom)')
    expect(rows[1].find<HTMLInputElement>('input.plan-co2').element.value).toBe('0,2')
    await rows[1].find('select.plan-data-medium').setValue('HEAT')
    await rows[1].find('input.plan-co2').setValue('0,25')
    await w.find('.obj-form-foot button[type="submit"]').trigger('click')
    await w.find('form.obj-attrs').trigger('submit')
    await flushPromises()
    expect(put).toHaveBeenCalledTimes(1)
    const [path, body] = put.mock.calls[0] as unknown as [string, { value: string; version: string }]
    expect(path).toBe('/web/admin/objects/50/attributes/Custom%20Medium')
    expect(JSON.parse(body.value)).toEqual([
      { id: 'Strom', name: 'Strom', co2: 0.366, extra: 'bleibt' },
      { id: 'Wärme', name: 'Wärme', co2: 0.25, dataMedium: 'HEAT' },
    ])
    expect(body.version).toBe('f-m')
  })

  it('falls back to the text editor for old lists', async () => {
    const old: AttributeField[] = [{ name: 'Custom Medium', label: 'Medien', editor: 'text', value: ';Strom;Gas', version: 'f-m' }]
    const get = getMock({ '/web/admin/objects/50': detail(50, 'Action Plan v2', old), '/web/actionplans': plans })
    const w = await mountForm(50, { get })
    expect(w.find('.obj-plan-media').exists()).toBe(false)
  })
})
