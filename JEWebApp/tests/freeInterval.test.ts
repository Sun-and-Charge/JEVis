/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { i18n } from '../src/i18n'
import { freeIntervalFrom, freeIntervalText, isFreeInterval, parseFreeInterval } from '../src/analysis/interval'
import { AGGREGATIONS, dataRequest, defaultSettings, settingsFromQuery } from '../src/analysis/settings'
import AggregationSelect from '../src/components/analysis/AggregationSelect.vue'

describe('free aggregation interval (item 04 B)', () => {
  it('parses and writes ISO durations with one unit', () => {
    expect(parseFreeInterval('PT17M')).toEqual({ amount: 17, unit: 'MINUTES' })
    expect(parseFreeInterval('pt3h')).toEqual({ amount: 3, unit: 'HOURS' })
    expect(parseFreeInterval('P10D')).toEqual({ amount: 10, unit: 'DAYS' })
    expect(parseFreeInterval('P2W')).toEqual({ amount: 2, unit: 'WEEKS' })
    expect(parseFreeInterval('P2M')).toEqual({ amount: 2, unit: 'MONTHS' })
    for (const bad of ['DAILY', 'PT0M', 'P1DT2H', 'PT30S', 'P1Y', '', null, undefined]) expect(isFreeInterval(bad)).toBe(false)
    expect(freeIntervalText({ amount: 17, unit: 'MINUTES' })).toBe('PT17M')
    expect(freeIntervalText({ amount: 2.4, unit: 'MONTHS' })).toBe('P2M')
    expect(freeIntervalText({ amount: 0, unit: 'DAYS' })).toBe('P1D')
    expect(freeIntervalFrom('QUARTER_HOURLY')).toEqual({ amount: 15, unit: 'MINUTES' })
    expect(freeIntervalFrom('PT3H')).toEqual({ amount: 3, unit: 'HOURS' })
  })

  it('takes a free interval from the URL and sends it as aggregation', () => {
    const settings = settingsFromQuery({ tf: 'LAST_7_DAYS', agg: 'PT17M' }, null)
    expect(settings.aggregation).toBe('PT17M')
    expect(dataRequest(settings, 'Europe/Berlin').aggregation).toBe('PT17M')
    expect(settingsFromQuery({ agg: 'P1DT2H' }, null).aggregation).toBe(defaultSettings(null).aggregation)
  })

  it('offers "Eigenes Intervall" and edits amount and unit', async () => {
    const wrapper = mount(AggregationSelect, {
      props: { id: 'agg', value: 'QUARTER_HOURLY', options: AGGREGATIONS, optionLabel: (v: string) => v },
      global: { plugins: [i18n] },
    })
    const select = wrapper.get('select#agg')
    expect(select.findAll('option').map((o) => o.text())).toContain(i18n.global.t('analysis.freeInterval.option'))
    expect(wrapper.find('input[type=number]').exists()).toBe(false)

    await select.setValue('__free')
    expect(wrapper.emitted('update')![0]).toEqual(['PT15M'])

    await wrapper.setProps({ value: 'PT15M' })
    expect((select.element as HTMLSelectElement).value).toBe('__free')
    const amount = wrapper.get('input[type=number]')
    expect((amount.element as HTMLInputElement).value).toBe('15')
    await amount.setValue('17')
    await amount.trigger('change')
    expect(wrapper.emitted('update')!.at(-1)).toEqual(['PT17M'])

    await wrapper.setProps({ value: 'PT17M' })
    await wrapper.get('select#agg-unit').setValue('HOURS')
    expect(wrapper.emitted('update')!.at(-1)).toEqual(['PT17H'])

    await select.setValue('DAILY')
    expect(wrapper.emitted('update')!.at(-1)).toEqual(['DAILY'])
  })

  it('keeps a stored step that is not in the list', () => {
    const wrapper = mount(AggregationSelect, {
      props: { id: 'agg', value: 'MINUTELY', options: AGGREGATIONS, optionLabel: (v: string) => v },
      global: { plugins: [i18n] },
    })
    expect(wrapper.get('select#agg').findAll('option')[0].text()).toBe('MINUTELY')
    expect((wrapper.get('select#agg').element as HTMLSelectElement).value).toBe('MINUTELY')
  })
})
