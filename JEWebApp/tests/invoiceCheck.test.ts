/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { checkOptions, checkStatus, defaultInvoiceFilter, filterInvoices } from '../src/accounting/invoices'
import type { InvoiceCheckResult } from '../src/api/invoices'
import InvoiceCheckPanel from '../src/components/accounting/InvoiceCheckPanel.vue'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { invoice } from './fixtures/accounting'
import { httpError } from './fixtures/edit'

/* Result of the automatic invoice check (R03) in the register; neutral placeholder data. */

const deviation: InvoiceCheckResult = {
  status: 'DEVIATION',
  checkedAt: '2026-11-04T08:00:00.000+01:00',
  contract: { id: 30, name: 'Strom Halle 3' },
  quantity: { expected: 41000, invoiced: 41250, difference: 250, deviationPercent: 0.61, tolerancePercent: 2, ok: true, unit: 'kWh' },
  amount: { expected: 11000, invoiced: 11550, difference: 550, deviationPercent: 5, tolerancePercent: 1, ok: false },
}

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})

describe('invoice check in the register', () => {
  it('status, chips and filter', () => {
    const list = [
      invoice(1, { check: deviation }),
      invoice(2, { check: { status: 'OK' } }),
      invoice(3, { check: { status: 'NOT_CHECKABLE', reason: 'noContract' } }),
      invoice(4),
      invoice(5, { check: { status: 'DEVIATION' } }),
    ]
    expect(list.map(checkStatus)).toEqual(['DEVIATION', 'OK', 'NOT_CHECKABLE', 'NONE', 'DEVIATION'])
    expect(checkOptions(list)).toEqual([
      { id: 'DEVIATION', count: 2 },
      { id: 'NOT_CHECKABLE', count: 1 },
      { id: 'OK', count: 1 },
      { id: 'NONE', count: 1 },
    ])
    const filter = { ...defaultInvoiceFilter(), check: 'DEVIATION' as const }
    expect(filterInvoices(list, filter, 'de').map((i) => i.id)).toEqual([1, 5])
    expect(filterInvoices(list, defaultInvoiceFilter(), 'de')).toHaveLength(5)
  })

  it('panel shows the comparisons and checks again', async () => {
    const post = vi.fn(async () => ({ status: 'OK' }))
    Object.assign(useAuthStore().http, { post })
    const w = mount(InvoiceCheckPanel, { props: { invoice: invoice(1, { check: deviation, canCheck: true }), editable: true }, global: { plugins: [i18n] } })
    const text = w.text()
    expect(text).toContain('Abweichung')
    expect(text).toContain('Strom Halle 3')
    expect(w.find('.inv-check-quantity').text()).toContain('41.250 kWh')
    expect(w.find('.inv-check-quantity').text()).toContain('In Ordnung')
    expect(w.find('.inv-check-amount').text()).toContain('550 € (5 %)')
    expect(w.find('.inv-check-amount').text()).toContain('± 1 %')
    await w.find('.inv-recheck').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/web/invoices/1/check')
    expect(w.emitted('checked')).toHaveLength(1)
  })

  it('panel lists the gas factors taken over from the invoice', () => {
    const check: InvoiceCheckResult = {
      ...deviation,
      factors: [
        { kind: 'CALORIFIC_VALUE', value: 11.234, from: '2026-11-01', object: 100, objectName: 'Gas - Brennwert', attribute: 'Value', status: 'written', previous: 11.1 },
        { kind: 'STATE_NUMBER', value: 0.9612, from: '2026-11-01', object: 200, objectName: 'Versorger Gas', attribute: 'State Number', status: 'kept', previous: 0.95 },
        { kind: 'CALORIFIC_VALUE', value: 3.5, from: '2026-11-01', status: 'implausible', min: 8, max: 13 },
      ],
    }
    const w = mount(InvoiceCheckPanel, { props: { invoice: invoice(1, { check }) }, global: { plugins: [i18n] } })
    const rows = w.findAll('.inv-check-factors tbody tr')
    expect(rows).toHaveLength(3)
    expect(rows[0].text()).toContain('Brennwert (kWh/m³)')
    expect(rows[0].text()).toContain('11,234')
    expect(rows[0].text()).toContain('01.11.2026')
    expect(rows[0].text()).toContain('Gas - Brennwert')
    expect(rows[0].text()).toContain('Übernommen')
    expect(rows[0].text()).toContain('bisher 11,1')
    expect(rows[1].text()).toContain('Abweichender Wert bleibt stehen')
    expect(rows[1].find('.mod-badge').classes()).toContain('is-overdue')
    expect(rows[2].text()).toContain('Nicht plausibel (erwartet 8–13)')
  })

  it('panel lists the price periods of the billing period (R06)', () => {
    const check: InvoiceCheckResult = {
      ...deviation,
      segments: [
        { from: '2026-10-01T00:00:00.000+02:00', to: '2026-10-14T23:59:59.999+02:00', days: 14, measured: 19000, expected: 5000 },
        { from: '2026-10-15T00:00:00.000+02:00', to: '2026-10-31T23:59:59.999+01:00', days: 17, measured: 22000, expected: 6000 },
      ],
    }
    const w = mount(InvoiceCheckPanel, { props: { invoice: invoice(1, { check }) }, global: { plugins: [i18n] } })
    const rows = w.findAll('.inv-check-segments tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0].text()).toContain('01.10.2026 – 14.10.2026')
    expect(rows[1].text()).toContain('22.000 kWh')
    expect(rows[1].text()).toContain('6.000 €')
    expect(w.find('.inv-check-segments-hint').exists()).toBe(true)
    const plain = mount(InvoiceCheckPanel, { props: { invoice: invoice(1, { check: deviation }) }, global: { plugins: [i18n] } })
    expect(plain.find('.inv-check-segments').exists()).toBe(false)
  })

  it('not checkable with reason; without write right no button; errors shown', async () => {
    const w = mount(InvoiceCheckPanel, {
      props: { invoice: invoice(2, { check: { status: 'NOT_CHECKABLE', reason: 'noContract' }, canCheck: false }), editable: true },
      global: { plugins: [i18n] },
    })
    expect(w.text()).toContain('Nicht prüfbar')
    expect(w.text()).toContain('Kein Vertrag')
    expect(w.find('.inv-recheck').exists()).toBe(false)

    const post = vi.fn(async () => {
      throw httpError(403)
    })
    Object.assign(useAuthStore().http, { post })
    const u = mount(InvoiceCheckPanel, { props: { invoice: invoice(3, { canCheck: true }), editable: true }, global: { plugins: [i18n] } })
    expect(u.text()).toContain('noch nicht geprüft')
    await u.find('.inv-recheck').trigger('click')
    await flushPromises()
    expect(u.find('[role="alert"]').exists()).toBe(true)
    expect(u.emitted('checked')).toBeUndefined()
  })
})
