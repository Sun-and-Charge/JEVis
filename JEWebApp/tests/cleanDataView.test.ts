/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AttributeField, ObjectDetail, TreeNode } from '../src/api/objects'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import ObjectForm from '../src/components/objects/ObjectForm.vue'
import ObjectPickerDialog from '../src/components/objects/ObjectPickerDialog.vue'

/* E10.3 clean data form, calculation output, recalculation, bulk changes, history with dependents; neutral data. */

type Fn = ReturnType<typeof vi.fn>
const mounted: VueWrapper[] = []

function node(id: number, over: Partial<TreeNode> = {}): TreeNode {
  return { id, name: 'Objekt ' + id, jevisClass: 'Clean Data', classLabel: 'Bereinigte Daten', isDirectory: false, hasChildren: false, canWrite: true, canCreate: true, canDelete: true, ...over }
}

const GAP = [
  { name: 'Stufe 1', type: 'INTERPOLATION', boundary: '3600000', custom: 'bleibt' },
  { name: 'Stufe 2', type: 'AVERAGE', boundary: '2592000000', referenceperiod: 'MONTH', referenceperiodcount: '1', bindtospecific: 'WEEKDAY' },
]

function cleanFields(): AttributeField[] {
  return [
    { name: 'Value', label: 'Wert', editor: 'number', value: 1, displayUnit: 'kWh', version: 'f-v' },
    { name: 'Enabled', label: 'Aktiv', editor: 'boolean', value: true, version: 'f-e' },
    { name: 'Period', label: 'Periode', editor: 'period', value: 'PT15M', validity: 'AT_DATE' },
    { name: 'Limits Enabled', label: 'Grenzwerte aktiv', editor: 'boolean', value: false },
    { name: 'Limits Configuration', label: 'Grenzwerte', editor: 'json', schema: 'limits', value: JSON.stringify([{ name: 'Stufe 1', min: '0', max: '100' }]) },
    { name: 'GapFilling Enabled', label: 'Lückenfüllung aktiv', editor: 'boolean', value: true },
    { name: 'Gap Filling Config', label: 'Lückenfüllung', editor: 'json', schema: 'gapFilling', value: JSON.stringify(GAP, null, 2), version: 'f-gap' },
    { name: 'Alarm Enabled', label: 'Alarm aktiv', editor: 'boolean', value: false },
  ]
}

function cleanDetail(over: Partial<ObjectDetail> = {}): ObjectDetail {
  return {
    object: { ...node(20, { name: 'Zähler 1 bereinigt' }), parent: { id: 10, name: 'Zähler 1' } },
    attributes: cleanFields(),
    version: 'v1',
    canWrite: true,
    canDelete: true,
    canCreate: true,
    progress: { last: '2026-11-30T23:45:00Z', raw: '2026-12-01T00:00:00Z' },
    ...over,
  }
}

function mountForm(objectId: number, http: Partial<Record<'get' | 'post' | 'put' | 'delete', Fn>>) {
  const auth = useAuthStore()
  auth.user = { id: 7, name: 'admin' }
  Object.assign(auth.http, http)
  const w = mount(ObjectForm, { props: { objectId }, global: { plugins: [i18n] }, attachTo: document.body })
  mounted.push(w)
  return w
}

const dialog = () => document.body.querySelector<HTMLElement>('[role="dialog"]')
const click = async (el: Element | null | undefined) => {
  ;(el as HTMLElement).click()
  await flushPromises()
}
const buttonByText = (root: ParentNode, text: string) => Array.from(root.querySelectorAll('button')).find((b) => b.textContent!.trim() === text)

beforeEach(() => {
  setActivePinia(createPinia())
  i18n.global.locale.value = 'de'
})
afterEach(() => {
  while (mounted.length) mounted.pop()!.unmount()
  document.body.innerHTML = ''
})

describe('clean data form', () => {
  it('groups the fields in sections and shows the progress', async () => {
    const get = vi.fn(async () => cleanDetail())
    const w = mountForm(20, { get })
    await flushPromises()
    expect(w.findAll('fieldset.obj-section > legend').map((l) => l.text())).toEqual(['Allgemein', 'Grenzwerte', 'Lückenfüllung', 'Alarm', 'Weitere Eigenschaften'])
    expect(w.findAll('[data-section="general"] [data-attribute]').map((f) => f.attributes('data-attribute'))).toEqual(['Enabled', 'Period'])
    expect(w.find('[data-section="more"] [data-attribute="Value"]').exists()).toBe(true)
    const facts = w.find('.obj-facts').text()
    expect(facts).toContain('Letzter Wert')
    expect(facts).toContain('Rohdaten bis')
    expect(w.find('[data-action="recalc"]').text()).toBe('Neu berechnen …')
    expect(w.find('[data-action="bulk"]').exists()).toBe(false)
  })

  it('edits the gap filling as a form and writes the stored format', async () => {
    const get = vi.fn(async () => cleanDetail())
    const put = vi.fn(async () => ({}))
    const w = mountForm(20, { get, put })
    await flushPromises()
    const gap = w.find('[data-attribute="Gap Filling Config"]')
    const boundary = gap.findAll('input').find((i) => i.attributes('inputmode') === 'decimal')!
    expect((boundary.element as HTMLInputElement).value).toBe('3600')
    await boundary.setValue('1,5')
    expect(gap.findAll('fieldset.obj-gap-entry')).toHaveLength(2)
    await w.find('form.obj-attrs').trigger('submit')
    await flushPromises()
    expect(put).toHaveBeenCalledTimes(1)
    const [path, body] = put.mock.calls[0] as unknown as [string, { value: string; version: string }]
    expect(path).toBe('/web/admin/objects/20/attributes/Gap%20Filling%20Config')
    expect(body.version).toBe('f-gap')
    expect(JSON.parse(body.value)).toEqual([{ ...GAP[0], boundary: '1500' }, GAP[1]])
  })

  it('limits the gap filling to six entries and does not offer REGRESSION', async () => {
    const w = mountForm(20, { get: vi.fn(async () => cleanDetail()) })
    await flushPromises()
    const gap = w.find('[data-attribute="Gap Filling Config"]')
    const add = gap.findAll('button').find((b) => b.text() === 'Eintrag hinzufügen')!
    for (let i = 0; i < 5; i++) await add.trigger('click')
    expect(gap.findAll('fieldset.obj-gap-entry')).toHaveLength(6)
    expect(add.attributes('disabled')).toBeDefined()
    const types = gap.find('select').findAll('option').map((o) => o.attributes('value'))
    expect(types).not.toContain('REGRESSION')
  })

  it('switches to the raw JSON and back', async () => {
    const w = mountForm(20, { get: vi.fn(async () => cleanDetail()) })
    await flushPromises()
    const limits = w.find('[data-attribute="Limits Configuration"]')
    expect(limits.find('textarea').exists()).toBe(false)
    const toggle = limits.findAll('button').find((b) => b.text() === 'JSON')!
    expect(toggle.attributes('aria-pressed')).toBe('false')
    await toggle.trigger('click')
    expect(limits.find('textarea').exists()).toBe(true)
    expect(toggle.attributes('aria-pressed')).toBe('true')
    await toggle.trigger('click')
    expect(limits.find('textarea').exists()).toBe(false)
  })

  it('shows a refused gap filling at the field', async () => {
    const put = vi.fn(async () => ({}))
    const w = mountForm(20, { get: vi.fn(async () => cleanDetail()), put })
    await flushPromises()
    const gap = w.find('[data-attribute="Gap Filling Config"]')
    await gap.findAll('button').find((b) => b.text() === 'JSON')!.trigger('click')
    await gap.find('textarea').setValue('[{"type":"REGRESSION","boundary":"1"}]')
    await w.find('form.obj-attrs').trigger('submit')
    await flushPromises()
    expect(put).not.toHaveBeenCalled()
    expect(gap.find('.iso-field-error').text()).toContain('„REGRESSION“ wird nicht unterstützt')
  })

  it('opens the alarm settings of the row', async () => {
    const get = vi.fn(async (p: string) => {
      if (p.startsWith('/web/rows/')) return new Promise(() => undefined)
      return cleanDetail()
    })
    const w = mountForm(20, { get })
    await flushPromises()
    await w.find('[data-action="alarm"]').trigger('click')
    await flushPromises()
    expect(get.mock.calls.map((c) => c[0])).toContain('/web/rows/20/alarm-settings?lang=de')
  })
})

describe('recalculation', () => {
  it('previews the rows with the skipped ones and executes', async () => {
    const post = vi.fn(async (p: string) => {
      if (p.endsWith('/recalculate/preview'))
        return {
          from: null,
          rows: [
            { id: 20, name: 'Zähler 1 bereinigt', path: ['Musterwerk', 'Zähler 1'], className: 'Clean Data', role: 'CLEAN', samples: 1200, first: '2026-01-01T00:00:00Z', last: '2026-11-30T23:45:00Z', allowed: true, reason: null },
            { id: 30, name: 'Summe', className: 'Data', role: 'CALC_OUTPUT', samples: 50, first: null, last: null, allowed: false, reason: 'NO_RIGHT' },
          ],
          calculations: [{ id: 40, name: 'Summenberechnung', enabled: false }],
        }
      if (p.endsWith('/recalculate')) return { rows: 1, samples: 1200, failed: [] }
      throw new Error('unexpected POST ' + p)
    })
    const w = mountForm(20, { get: vi.fn(async () => cleanDetail()), post })
    await flushPromises()
    await w.find('[data-action="recalc"]').trigger('click')
    await flushPromises()
    const d = dialog()!
    expect(d.querySelector('h2, [id$="-title"]')!.textContent).toContain('„Zähler 1 bereinigt“ neu berechnen')
    const execute = buttonByText(d, 'Ausführen')!
    expect(execute.disabled).toBe(true)
    /* "Ab" without a date is refused */
    await click(buttonByText(d, 'Vorschau anzeigen'))
    expect(d.querySelector('.iso-field-error')!.textContent).toContain('„Ab“')
    expect(post).not.toHaveBeenCalled()
    const radios = d.querySelectorAll<HTMLInputElement>('input[type="radio"]')
    radios[1].click()
    await flushPromises()
    await click(buttonByText(d, 'Vorschau anzeigen'))
    expect(post).toHaveBeenCalledWith('/web/admin/objects/20/recalculate/preview', { from: null })
    const rows = Array.from(d.querySelectorAll('.obj-recalc-table tbody tr'))
    expect(rows).toHaveLength(2)
    expect(rows[0].textContent).toContain('Bereinigte Daten')
    expect(rows[0].textContent).toContain('Musterwerk › Zähler 1')
    expect(rows[1].textContent).toContain('Übersprungen: kein Schreibrecht')
    expect(d.textContent).toContain('Summenberechnung')
    expect(d.textContent).toContain('deaktiviert')
    await click(buttonByText(d, 'Ausführen'))
    expect(post).toHaveBeenLastCalledWith('/web/admin/objects/20/recalculate', { from: null })
    expect(d.querySelector('.obj-recalc-result')!.textContent).toContain('1 Datenreihen zurückgesetzt, 1.200 Werte gelöscht.')
  })

  it('is offered for data rows only with the write right', async () => {
    const w = mountForm(20, { get: vi.fn(async () => cleanDetail({ canWrite: false, attributes: cleanFields().map((f) => ({ ...f, readOnly: true })) })) })
    await flushPromises()
    expect(w.find('[data-action="recalc"]').exists()).toBe(false)
  })

  it('is offered with "Konfiguration" (edit) when only the settings are writable', async () => {
    const fields = cleanFields().map((f) => ({ ...f, readOnly: f.name === 'Value' }))
    const w = mountForm(20, { get: vi.fn(async () => cleanDetail({ canWrite: false, attributes: fields })) })
    await flushPromises()
    expect(w.find('[data-action="recalc"]').exists()).toBe(true)
  })
})

describe('bulk changes', () => {
  const folder = (): ObjectDetail => ({
    object: { ...node(5, { name: 'Zähler', jevisClass: 'Data Directory', isDirectory: true, hasChildren: true }), parent: null },
    attributes: [],
    version: 'v1',
    canWrite: true,
    canDelete: true,
    canCreate: true,
  })

  it('previews before → after with skipped objects and applies', async () => {
    const post = vi.fn(async (p: string) => {
      if (p.endsWith('/bulk/preview'))
        return {
          action: 'enabled',
          objects: [
            { id: 20, name: 'Zähler 1 bereinigt', path: ['Zähler'], className: 'Clean Data', before: true, after: false, allowed: true },
            { id: 21, name: 'Zähler 2 bereinigt', className: 'Clean Data', before: true, after: false, allowed: false, reason: 'NO_RIGHT' },
          ],
          count: 2,
          allowedCount: 1,
        }
      if (p.endsWith('/bulk')) return { changed: 1, failed: [] }
      throw new Error('unexpected POST ' + p)
    })
    const w = mountForm(5, { get: vi.fn(async () => folder()), post })
    await flushPromises()
    expect(w.find('[data-action="recalc"]').exists()).toBe(false)
    await w.find('[data-action="bulk"]').trigger('click')
    await flushPromises()
    const d = dialog()!
    const choice = d.querySelector<HTMLSelectElement>('select')!
    choice.value = 'enabled'
    choice.dispatchEvent(new Event('change'))
    await flushPromises()
    d.querySelectorAll<HTMLInputElement>('input[type="radio"]')[1].click()
    await flushPromises()
    await click(buttonByText(d, 'Vorschau anzeigen'))
    expect(post).toHaveBeenCalledWith('/web/admin/objects/5/bulk/preview', { action: 'enabled', options: { enabled: false } })
    const rows = Array.from(d.querySelectorAll('.obj-bulk-table tbody tr'))
    expect(rows[0].textContent).toContain('Ja')
    expect(rows[0].textContent).toContain('Nein')
    expect(rows[1].textContent).toContain('Übersprungen: kein Schreibrecht')
    expect(d.textContent).toContain('1 von 2 Objekten werden geändert.')
    await click(buttonByText(d, 'Übernehmen'))
    expect(post).toHaveBeenLastCalledWith('/web/admin/objects/5/bulk', { action: 'enabled', options: { enabled: false } })
    expect(d.querySelector('.obj-bulk-result')!.textContent).toContain('Ein Objekt geändert.')
  })

  it('needs a new preview after the form changed', async () => {
    const post = vi.fn(async () => ({ action: 'limits', objects: [{ id: 20, name: 'A', before: null, after: null, allowed: true }], count: 1, allowedCount: 1 }))
    const w = mountForm(5, { get: vi.fn(async () => folder()), post })
    await flushPromises()
    await w.find('[data-action="bulk"]').trigger('click')
    await flushPromises()
    const d = dialog()!
    const min = d.querySelector<HTMLInputElement>('input[inputmode="decimal"]')!
    min.value = '1,5'
    min.dispatchEvent(new Event('input'))
    await flushPromises()
    await click(buttonByText(d, 'Vorschau anzeigen'))
    expect(post).toHaveBeenCalledWith('/web/admin/objects/5/bulk/preview', { action: 'limits', options: { mode: 'manual', step1Min: 1.5 } })
    expect(buttonByText(d, 'Übernehmen')!.disabled).toBe(false)
    min.value = '2'
    min.dispatchEvent(new Event('input'))
    await flushPromises()
    expect(d.querySelector('.obj-bulk-table')).toBeNull()
    expect(buttonByText(d, 'Übernehmen')!.disabled).toBe(true)
  })
})

describe('calculation output', () => {
  const calcDetail = (): ObjectDetail => ({
    object: { ...node(40, { name: 'Summenberechnung', jevisClass: 'Calculation', classLabel: 'Berechnung' }), parent: { id: 1, name: 'Berechnungen' } },
    attributes: [
      { name: 'Static Value', editor: 'number', value: 0 },
      { name: 'Enabled', editor: 'boolean', value: true },
    ],
    version: 'v3',
    canWrite: true,
    canDelete: true,
    canCreate: true,
    calculation: { output: { id: 30, attribute: 'Value', name: 'Summe', path: ['Musterwerk', 'Summen'], className: 'Data' }, outputs: 2, canWrite: true },
    progress: { last: null },
  })

  it('shows the output with its path, the hint for more outputs and sets a new target', async () => {
    const put = vi.fn(async () => ({ ...calcDetail(), calculation: { output: { id: 31, attribute: 'Value', name: 'Summe neu', path: ['Musterwerk'] }, outputs: 2, canWrite: true } }))
    const get = vi.fn(async (p: string) => (p.startsWith('/web/admin/tree') ? [] : calcDetail()))
    const w = mountForm(40, { get, put })
    await flushPromises()
    const sections = w.findAll('.obj-section').map((s) => s.attributes('data-section'))
    expect(sections).toEqual(['calcMain', 'calcOutput', 'calcRest'])
    const out = w.find('[data-section="calcOutput"]')
    expect(out.find('legend').text()).toBe('Ausgabe')
    expect(out.text()).toContain('Summe')
    expect(out.text()).toContain('Musterwerk › Summen')
    expect(out.text()).toContain('2 Ausgaben')
    expect(w.find('.obj-facts').text()).toContain('Keine Werte')
    await out.find('[data-action="output"]').trigger('click')
    await flushPromises()
    w.findComponent(ObjectPickerDialog).vm.$emit('pick', { id: 31, name: 'Summe neu', parentName: null, attribute: 'Value' })
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/objects/40/calculation/output', { target: '31:Value', version: 'v3' })
    expect(w.find('[data-section="calcOutput"]').text()).toContain('Summe neu')
    expect(w.find('[data-section="calcOutput"]').text()).toContain('Die Ausgabe wurde gesetzt.')
  })

  it('creates a new data row in a chosen folder', async () => {
    const put = vi.fn(async () => calcDetail())
    const get = vi.fn(async (p: string) => (p.startsWith('/web/admin/tree') ? [] : calcDetail()))
    const w = mountForm(40, { get, put })
    await flushPromises()
    await w.find('[data-action="output-new"]').trigger('click')
    await flushPromises()
    w.findComponent(ObjectPickerDialog).vm.$emit('pick', { id: 7, name: 'Ordner', parentName: null, attribute: null })
    await flushPromises()
    expect(put).toHaveBeenCalledWith('/web/admin/objects/40/calculation/output', { createIn: 7, version: 'v3' })
  })
})

describe('history with dependents', () => {
  it('deletes a range of "Value" and recalculates the dependents by default', async () => {
    const get = vi.fn(async (p: string) => (p.includes('/samples') ? { samples: [{ ts: '2026-11-01T00:00:00Z', value: 1 }] } : cleanDetail()))
    const del = vi.fn(async () => ({ name: 'Value', editor: 'number', value: 1, dependents: { rows: 2, samples: 300 } }))
    const w = mountForm(20, { get, delete: del })
    await flushPromises()
    await w.find('[data-attribute="Value"] .obj-field-tools button').trigger('click')
    await flushPromises()
    const d = dialog()!
    const box = d.querySelector<HTMLInputElement>('.obj-dependents input')!
    expect(box.checked).toBe(true)
    expect(d.querySelector('.obj-dependents')!.textContent).toContain('Abhängige Datenreihen neu berechnen')
    const [from, until] = Array.from(d.querySelectorAll<HTMLInputElement>('.obj-range input[type="datetime-local"]'))
    from.value = '2026-11-01T00:00'
    from.dispatchEvent(new Event('input'))
    until.value = '2026-11-02T00:00'
    until.dispatchEvent(new Event('input'))
    await flushPromises()
    await click(buttonByText(d, 'Zeitraum löschen …'))
    const confirm = Array.from(document.body.querySelectorAll('[role="dialog"]')).pop()!
    /* R11: deleting values needs a reason */
    expect(buttonByText(confirm, 'Löschen')!.hasAttribute('disabled')).toBe(true)
    const reason = confirm.querySelector<HTMLTextAreaElement>('.corr-reason textarea')!
    reason.value = 'Fehlmessung'
    reason.dispatchEvent(new Event('input'))
    await flushPromises()
    await click(buttonByText(confirm, 'Löschen'))
    const path = (del.mock.calls[0] as unknown as [string])[0]
    expect(path).toMatch(/^\/web\/admin\/objects\/20\/attributes\/Value\/samples\?from=.+&until=.+&dependents=true&reason=Fehlmessung/)
    expect(d.textContent).toContain('2 abhängige Datenreihen (300 Werte) werden neu berechnet.')
  })

  it('offers no dependents for other attributes', async () => {
    const get = vi.fn(async (p: string) => (p.includes('/samples') ? { samples: [] } : cleanDetail()))
    const w = mountForm(20, { get })
    await flushPromises()
    await w.find('[data-attribute="Enabled"] .obj-field-tools button').trigger('click')
    await flushPromises()
    expect(dialog()!.querySelector('.obj-dependents')).toBeNull()
  })
})
