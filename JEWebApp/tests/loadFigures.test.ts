/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { loadFigureMetersPath, loadFigureYearPath, type LoadFigureMeter, type LoadFigures, type LoadFigureYear } from '../src/api/loadFigures'
import { HttpError } from '../src/api/http'
import { i18n } from '../src/i18n'
import {
  costExtremes,
  extremeText,
  FIGURE_COLUMNS,
  figureCsv,
  figureFileName,
  figureGrid,
  figureText,
  filterMeters,
  incomplete,
  meterOf,
  monthName,
  offersLoadFigures,
  peakTime,
  periodMinutes,
  visibleColumns,
  yearOf,
} from '../src/loadFigures/loadFigures'
import { REGISTER_KINDS, registerKind } from '../src/registers/meterRegisters'
import { useAuthStore } from '../src/stores/auth'
import LoadFiguresView from '../src/views/LoadFiguresView.vue'

/* R15 "Lastgang-Kennzahlen": neutral demo data only */

const saveBlob = vi.hoisted(() => vi.fn())
vi.mock('../src/iso/download', async (importOriginal) => ({ ...(await importOriginal<typeof import('../src/iso/download')>()), saveBlob }))

const Stub = defineComponent({ render: () => h('div') })
const ZONE = 'Europe/Berlin'
const t = (key: string, values?: Record<string, unknown>) => key + (values ? JSON.stringify(values) : '')

const METERS: LoadFigureMeter[] = [
  {
    id: 101,
    name: 'Stromzähler Bezug',
    site: { id: 1, name: 'Musterwerk' },
    marketLocation: '99999999990',
    balancingMethod: 'RLM',
    active: { id: 201, name: 'Strom - Bezug', unit: 'kWh', period: 'PT15M' },
    reactive: { id: 202, name: 'Strom - Blindarbeit', unit: 'kvarh' },
  },
  {
    id: 102,
    name: 'Stromzähler Halle 2',
    site: { id: 2, name: 'Außenlager' },
    marketLocation: null,
    balancingMethod: null,
    active: { id: 203, name: 'Strom Halle 2', unit: 'kW', period: 'PT15M' },
    reactive: null,
  },
]

function figures(month: number, over: Partial<LoadFigures> = {}): LoadFigures {
  return {
    month,
    from: `2026-${String(month).padStart(2, '0')}-01T00:00:00+01:00`,
    running: false,
    active: 1000,
    activeHT: 700,
    activeNT: 300,
    reactive: 600,
    reactiveHT: 400,
    reactiveNT: 200,
    peak: { value: 40, at: '2026-01-14T11:00:00+01:00' },
    peakHT: { value: 40, at: '2026-01-14T11:00:00+01:00' },
    peakNT: { value: 24, at: '2026-01-04T02:45:00+01:00' },
    peakHLZF: { value: 38.5, at: '2026-01-15T11:30:00+01:00' },
    cosPhi: 0.857,
    fullLoadHours: 25,
    freeShare: 50,
    reactiveFree: 500,
    reactiveExcess: 100,
    price: 1.2,
    reactiveCost: 120,
    intervals: 2976,
    expectedIntervals: 2976,
    ...over,
  }
}

function year(over: Partial<LoadFigureYear> = {}): LoadFigureYear {
  return {
    meter: METERS[0],
    year: 2026,
    zone: ZONE,
    units: { energy: 'kWh', power: 'kW', reactiveEnergy: 'kvarh', reactivePower: 'kvar' },
    settings: { source: 'configuration', configuration: { id: 23950, name: 'Strom Musterwerk' }, htTimes: 'Mo-Fr 06:00-22:00', hlzf: 'Dez-Feb: Mo-Fr 11:00-13:00', freeShare: 50, price: 1.2, priceUnit: 'ct/kvarh', costUnit: '€' },
    months: [figures(1), figures(2, { running: true, intervals: 1392, expectedIntervals: 1392 })],
    total: figures(0, { active: 2000, running: true }),
    warnings: [],
    ...over,
  }
}

describe('load figures logic', () => {
  it('builds the paths of the API', () => {
    expect(loadFigureMetersPath(7)).toBe('/web/load-figures/meters?site=7')
    expect(loadFigureMetersPath('all')).toBe('/web/load-figures/meters')
    expect(loadFigureYearPath(101, 2026, 'de')).toBe('/web/load-figures/meters/101?year=2026&lang=de')
  })

  it('shows reactive columns only with a reactive row, HLZF only with windows, cost only with a price', () => {
    const all = visibleColumns(year()).map((c) => c.key)
    expect(all).toEqual(FIGURE_COLUMNS.map((c) => c.key))
    const noReactive = visibleColumns(year({ meter: METERS[1], settings: { ...year().settings, hlzf: null } })).map((c) => c.key)
    expect(noReactive).toEqual(['activeHT', 'activeNT', 'active', 'peak', 'peakHT', 'peakNT', 'fullLoadHours'])
    expect(visibleColumns(year({ settings: { ...year().settings, price: null } })).map((c) => c.key)).not.toContain('reactiveCost')
    expect(visibleColumns(null)).toEqual([])
  })

  it('formats values, peaks in the zone of the site and incomplete months', () => {
    const col = (k: string) => FIGURE_COLUMNS.find((c) => c.key === k)!
    const f = figures(1, { active: 1234.56, cosPhi: 0.85714, reactiveCost: 1.2 })
    expect(figureText(f, col('active'), 'de')).toBe('1.234,6')
    expect(figureText(f, col('cosPhi'), 'de')).toBe('0,857')
    expect(figureText(f, col('reactiveCost'), 'de')).toBe('1,20')
    expect(figureText(f, col('peakHLZF'), 'de')).toBe('38,5')
    expect(figureText(figures(1, { reactive: null }), col('reactive'), 'de')).toBe('')
    expect(peakTime('2026-01-14T10:00:00Z', 'de', ZONE)).toBe('14.01.2026, 11:00')
    expect(peakTime(null, 'de', ZONE)).toBe('')
    expect(incomplete({ intervals: 2976, expectedIntervals: 2976 })).toBe(false)
    expect(incomplete({ intervals: 2900, expectedIntervals: 2976 })).toBe(true)
    expect(incomplete({ intervals: 10, expectedIntervals: 10, running: true })).toBe(true)
    expect(monthName(3, 'de')).toBe('März')
  })

  it('searches meters, reads year and meter from the query', () => {
    expect(filterMeters(METERS, 'halle', 'de').map((m) => m.id)).toEqual([102])
    expect(filterMeters(METERS, '99999', 'de').map((m) => m.id)).toEqual([101])
    expect(filterMeters(METERS, '', 'de')).toHaveLength(2)
    expect(yearOf('2025')).toBe(2025)
    expect(yearOf('x', new Date(2026, 5, 1))).toBe(2026)
    expect(meterOf(['101'])).toBe(101)
    expect(meterOf('-1')).toBeNull()
  })

  it('exports the months and the year with peak times as own columns', () => {
    const grid = figureGrid(year(), 'de', t)
    expect(grid.header[0]).toBe('loadFigures.col.month')
    expect(grid.header).toContain('loadFigures.col.peakHT [kW]')
    expect(grid.header).toContain('loadFigures.col.peakHT – loadFigures.col.at')
    expect(grid.header).toContain('loadFigures.col.reactiveCost [€]')
    expect(grid.rows).toHaveLength(3)
    expect(grid.rows[0][0]).toBe('Januar')
    expect(grid.rows[2][0]).toBe('loadFigures.year{"year":2026}')
    const peakAt = grid.header.indexOf('loadFigures.col.peakNT – loadFigures.col.at')
    expect(grid.rows[0][peakAt]).toBe('04.01.2026, 02:45')
    expect(grid.rows[0].slice(-2)).toEqual([2976, 2976])
    const csv = figureCsv(grid, 'de')
    expect(csv.startsWith('\uFEFFloadFigures.col.month;')).toBe(true)
    expect(csv).toContain('Januar;700;300;1000;')
    expect(figureFileName('Lastgang-Kennzahlen', 'Stromzähler Bezug', 2026)).toBe('Lastgang-Kennzahlen_Stromzahler_Bezug_2026')
  })

  it('reads the extremes of a cost result as map or list', () => {
    expect(costExtremes({ Spitze_HT: { value: 152.4, at: '2026-11-12T09:15:00Z' } })).toEqual([{ variable: 'Spitze_HT', value: 152.4, at: '2026-11-12T09:15:00Z' }])
    expect(costExtremes([{ variable: 'Spitze', value: 3, at: null }, { variable: 'x', value: 'y' }])).toEqual([{ variable: 'Spitze', value: 3, at: null }])
    expect(costExtremes(null)).toEqual([])
    i18n.global.locale.value = 'de'
    const text = extremeText({ variable: 'Spitze_HT', value: 152.4, at: '2026-11-12T09:15:00Z' }, 'de', (k, v) => i18n.global.t(k, v ?? {}), ZONE)
    expect(text).toBe('Spitze_HT: 152,4 am 12.11.2026, 10:15')
  })

  it('offers the page for electricity meters with at most hourly values', () => {
    expect(periodMinutes('PT15M')).toBe(15)
    expect(periodMinutes('PT1H')).toBe(60)
    expect(periodMinutes('P1D')).toBe(1440)
    expect(periodMinutes('P1M')).toBeNull()
    expect(offersLoadFigures({ medium: 'ELECTRICITY', last: { period: 'PT15M' } })).toBe(true)
    expect(offersLoadFigures({ medium: 'ELECTRICITY', period: 'P1D' })).toBe(false)
    expect(offersLoadFigures({ medium: 'ELECTRICITY' })).toBe(true)
    expect(offersLoadFigures({ medium: 'GAS', last: { period: 'PT15M' } })).toBe(false)
  })

  it('knows the register kind REACTIVE after VOLUME', () => {
    expect(REGISTER_KINDS.indexOf('REACTIVE')).toBe(REGISTER_KINDS.indexOf('VOLUME') + 1)
    expect(registerKind('reactive')).toBe('REACTIVE')
    i18n.global.locale.value = 'de'
    expect(i18n.global.t('meterRegisters.kind.REACTIVE')).toBe('Blindenergie')
  })
})

describe('load figures view (mocked API)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    i18n.global.locale.value = 'de'
    saveBlob.mockClear()
  })
  afterEach(() => vi.unstubAllGlobals())

  function api(answers: { meters?: LoadFigureMeter[]; years?: Record<number, LoadFigureYear | Error> } = {}) {
    const get = vi.fn(async (path: string) => {
      if (path === '/web/load-figures/meters') return answers.meters ?? METERS
      const m = /^\/web\/load-figures\/meters\/(\d+)\?year=(\d+)&lang=\w+$/.exec(path)
      if (m) {
        const a = (answers.years ?? { 101: year() })[Number(m[1])]
        if (!a) throw new HttpError(404, '')
        if (a instanceof Error) throw a
        return { ...a, year: Number(m[2]) }
      }
      throw new Error('unexpected ' + path)
    })
    return { get }
  }

  async function mountView(client: ReturnType<typeof api>, query: Record<string, string> = {}) {
    const auth = useAuthStore()
    Object.assign(auth.http, client)
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/load-figures', name: 'loadFigures', component: Stub },
        { path: '/costs', name: 'costs', component: Stub },
      ],
    })
    await router.push({ path: '/load-figures', query })
    const wrapper = mount(LoadFiguresView, { global: { plugins: [router, i18n] }, attachTo: document.body })
    await flushPromises()
    return { wrapper, router }
  }

  it('lists the meters, selects one and shows the months, the year row and the settings', async () => {
    const client = api()
    const { wrapper: w, router } = await mountView(client)
    expect(w.findAll('.lf-item .rep-item-name').map((i) => i.text())).toEqual(['Stromzähler Bezug', 'Stromzähler Halle 2'])
    /* list and detail: the first meter is selected on open */
    expect(router.currentRoute.value.query).toEqual({ meter: '101' })
    await w.find('#lf-search').setValue('halle')
    expect(w.findAll('.lf-item')).toHaveLength(1)
    await w.find('#lf-search').setValue('')

    await w.findAll('.lf-item')[0].trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query).toEqual({ meter: '101' })
    expect(client.get).toHaveBeenCalledWith(expect.stringMatching(/^\/web\/load-figures\/meters\/101\?year=\d{4}&lang=de$/))
    const head = w.findAll('.lf-table thead th').map((th) => th.text())
    expect(head[0]).toBe('Monat')
    expect(head).toContain('Spitze HLZF kW')
    expect(head).toContain('Blindarbeit Kosten €')
    const rows = w.findAll('.lf-table tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0].find('th').text()).toBe('Januar')
    expect(rows[0].classes()).not.toContain('is-incomplete')
    expect(rows[0].text()).toContain('14.01.2026, 11:00')
    expect(rows[1].classes()).toContain('is-incomplete')
    expect(rows[1].find('.lf-complete').text()).toBe('laufend · 1392 von 1392 Werten')
    expect(w.find('.lf-total th').text()).toMatch(/^Jahr \d{4}$/)
    const settings = w.find('.lf-settings').text()
    expect(settings).toContain('Strom Musterwerk')
    expect(settings).toContain('Dez-Feb: Mo-Fr 11:00-13:00')
    expect(settings).toContain('50 %')
    expect(w.find('.lf-settings a').attributes('href')).toBe('/costs?id=23950')

    await w.find('[data-export="csv"]').trigger('click')
    expect(saveBlob).toHaveBeenCalledWith(expect.any(Blob), expect.stringMatching(/^Lastgang-Kennzahlen_Stromzahler_Bezug_\d{4}\.csv$/))
    w.unmount()
  })

  it('reads meter and year from the query; the year selector reloads', async () => {
    const client = api()
    const { wrapper: w, router } = await mountView(client, { meter: '101', year: '2025' })
    expect(client.get).toHaveBeenCalledWith('/web/load-figures/meters/101?year=2025&lang=de')
    await w.find('#lf-year').setValue(String(new Date().getFullYear()))
    await flushPromises()
    expect(router.currentRoute.value.query.year).toBe(String(new Date().getFullYear()))
    expect(client.get).toHaveBeenCalledWith(`/web/load-figures/meters/101?year=${new Date().getFullYear()}&lang=de`)
    w.unmount()
  })

  it('without a reactive row: no reactive columns and a hint; 403 and 404 are explained', async () => {
    const client = api({
      years: {
        102: year({ meter: METERS[1], settings: { source: 'default', configuration: null, htTimes: null, hlzf: null, freeShare: null, price: null, priceUnit: null }, warnings: [{ type: 'UNIT_UNKNOWN', text: 'Einheit unbekannt' }] }),
        101: new HttpError(403, ''),
      },
    })
    const { wrapper: w, router } = await mountView(client, { meter: '102' })
    const head = w.findAll('.lf-table thead th').map((th) => th.text())
    expect(head.some((h) => h.startsWith('Blindarbeit'))).toBe(false)
    expect(head.some((h) => h.startsWith('Spitze HLZF'))).toBe(false)
    expect(w.find('.lf-settings').text()).toContain('Kein Zählwerk „Blindenergie“ am Zähler')
    expect(w.find('.lf-settings').text()).toContain('Standardwerte')
    expect(w.find('.lf-warning').text()).toBe('Einheit unbekannt')

    await router.replace({ query: { meter: '101' } })
    await flushPromises()
    expect(w.find('.alert-error').text()).toContain('nicht lesen')
    await router.replace({ query: { meter: '999' } })
    await flushPromises()
    expect(w.find('.alert-error').text()).toContain('nicht gefunden')
    w.unmount()
  })
})
