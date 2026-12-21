/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { checkRow, newPatternRule, newRule, rowChanges, rowForm, ruleForm } from '../src/alarms/settings'
import type { AlarmRule, RowAlarmSettings } from '../src/api/alarmSettings'
import RowAlarmSettingsDialog from '../src/components/alarms/RowAlarmSettingsDialog.vue'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import { V1, V2, rowSettings } from './fixtures/alarmSettings'

/* Learned pattern rule "Erwartungswert" (docs/ALARMS-OUTAGE.md "Learned pattern"); neutral placeholder data. */

vi.mock('vue-echarts', () => ({ default: defineComponent({ name: 'VChart', props: ['option'], setup: () => () => h('div', { class: 'vchart' }) }) }))

const patternRule = (pattern: AlarmRule['pattern']): AlarmRule => ({
  id: '3',
  name: 'Erwartungswert',
  kind: 'PATTERN',
  limit: null,
  limitData: null,
  operator: '',
  tolerance: 0,
  silent: null,
  standby: { simple: true, days: ['SUN'], from: '00:00', to: '06:00' },
  valid: null,
  pattern,
  complete: true,
})

const withPattern = (pattern: AlarmRule['pattern'], overrides: Partial<RowAlarmSettings> = {}) => {
  const s = rowSettings(overrides)
  return { ...s, alarms: { enabled: true, rules: [...s.alarms.rules, patternRule(pattern)] } }
}

describe('pattern rule model', () => {
  it('reads the stored settings and sends them back unchanged', () => {
    const settings = withPattern({ weeks: 12, sensitivity: 'HIGH', slots: 0, dailyPercent: 12.5, excludeAcknowledged: true })
    const r = rowForm(settings, 'de').rules[1]
    expect(r.kind).toBe('PATTERN')
    expect([r.patternWeeks, r.patternSensitivity, r.patternCurve, r.patternSlots, r.patternDaily, r.patternPercent, r.patternExcludeAck]).toEqual([
      '12',
      'HIGH',
      false,
      '4',
      true,
      '12,5',
      true,
    ])
    const initial = rowForm(settings, 'de')
    const form = rowForm(settings, 'de')
    expect(rowChanges(initial, form)).toEqual({ limits: false, alarms: false })
    const check = checkRow(form, { limits: false, alarms: true }, 'de')
    expect(check.problems).toEqual({})
    const sent = check.body!.alarms!.rules[1]
    expect(sent).toEqual({
      id: '3',
      name: 'Erwartungswert',
      kind: 'PATTERN',
      limit: null,
      limitData: null,
      tolerance: 0,
      silent: null,
      standby: { simple: true, days: ['SUN'], from: '00:00', to: '06:00' },
      valid: null,
      pattern: {
        weeks: 12,
        sensitivity: 'HIGH',
        slots: 0,
        dailyPercent: 12.5,
        excludeAcknowledged: true,
        learning: 'SEASON',
        temperatureRow: null,
        heatingBase: 15,
        coolingBase: 18,
      },
    })
    expect('operator' in sent).toBe(false)
    expect('average' in sent).toBe(false)
    expect('noData' in sent).toBe(false)
  })

  it('a new pattern rule has the defaults; other rules carry no pattern', () => {
    const r = newPatternRule()
    expect(r.kind).toBe('PATTERN')
    expect([r.patternWeeks, r.patternSensitivity, r.patternCurve, r.patternSlots, r.patternDaily, r.patternPercent, r.patternExcludeAck]).toEqual([
      '4',
      'MEDIUM',
      true,
      '4',
      true,
      '25',
      false,
    ])
    const initial = rowForm(rowSettings(), 'de')
    const form = rowForm(rowSettings(), 'de')
    form.rules.push(r)
    const check = checkRow(form, rowChanges(initial, form), 'de')
    expect(check.problems).toEqual({})
    const rules = check.body!.alarms!.rules
    expect(rules[1].pattern).toEqual({
      weeks: 4,
      sensitivity: 'MEDIUM',
      slots: 4,
      dailyPercent: 25,
      excludeAcknowledged: false,
      learning: 'SEASON',
      temperatureRow: null,
      heatingBase: 15,
      coolingBase: 18,
    })
    expect([r.patternLearning, r.patternTemperature, r.patternHeating, r.patternCooling]).toEqual(['SEASON', null, '15', '18'])
    expect(rules[0].pattern).toBeUndefined()
    expect(ruleForm({ ...patternRule(null), kind: 'PATTERN' }, 'de').patternWeeks).toBe('4')
  })

  it('checks the fields like the server; not both checks off', () => {
    const initial = rowForm(rowSettings(), 'de')
    const form = rowForm(rowSettings(), 'de')
    const a = { ...newPatternRule(), patternWeeks: '53', patternSlots: '97', patternPercent: '0' }
    const b = { ...newPatternRule(), patternWeeks: '2,5', patternCurve: false, patternDaily: false }
    const c = { ...newPatternRule(), patternCurve: false, patternSlots: 'x', patternPercent: '1000,5' }
    form.rules.push(a, b, c)
    const check = checkRow(form, rowChanges(initial, form), 'de')
    expect(check.body).toBeNull()
    const key = (uid: string, field: string) => check.problems[`${uid}.${field}`]?.key
    expect(key(a.uid, 'patternWeeks')).toBe('alarmSettings.problem.patternWeeks')
    expect(key(a.uid, 'patternSlots')).toBe('alarmSettings.problem.patternSlots')
    expect(key(a.uid, 'patternPercent')).toBe('alarmSettings.problem.patternPercent')
    expect(key(b.uid, 'patternWeeks')).toBe('alarmSettings.problem.patternWeeks')
    expect(key(b.uid, 'patternChecks')).toBe('alarmSettings.problem.patternChecks')
    /* a switched-off check is not validated */
    expect(key(c.uid, 'patternSlots')).toBeUndefined()
    expect(key(c.uid, 'patternPercent')).toBe('alarmSettings.problem.patternPercent')
  })

  it('reads and sends back seasons and the temperature row', () => {
    const settings = withPattern({
      weeks: 6,
      sensitivity: 'MEDIUM',
      slots: 4,
      dailyPercent: 25,
      excludeAcknowledged: false,
      learning: 'WEEKS',
      temperatureRow: { id: 9200, name: 'Außentemperatur', readable: true },
      heatingBase: 12.5,
      coolingBase: 20,
    })
    const r = rowForm(settings, 'de').rules[1]
    expect([r.patternLearning, r.patternTemperature, r.patternHeating, r.patternCooling]).toEqual([
      'WEEKS',
      { id: 9200, name: 'Außentemperatur', readable: true },
      '12,5',
      '20',
    ])
    const initial = rowForm(settings, 'de')
    const form = rowForm(settings, 'de')
    expect(rowChanges(initial, form)).toEqual({ limits: false, alarms: false })
    const check = checkRow(form, { limits: false, alarms: true }, 'de')
    expect(check.problems).toEqual({})
    expect(check.body!.alarms!.rules[1].pattern).toMatchObject({ learning: 'WEEKS', temperatureRow: { id: 9200 }, heatingBase: 12.5, coolingBase: 20 })
    /* only the id of the temperature row is sent */
    expect(check.body!.alarms!.rules[1].pattern!.temperatureRow).toEqual({ id: 9200 })
    /* removing the row sends null; the stored bases stay */
    form.rules[1] = { ...form.rules[1], patternTemperature: null }
    expect(rowChanges(initial, form).alarms).toBe(true)
    const removed = checkRow(form, rowChanges(initial, form), 'de')
    expect(removed.body!.alarms!.rules[1].pattern).toMatchObject({ temperatureRow: null, heatingBase: 12.5, coolingBase: 20 })
  })

  it('falls back to the defaults for unknown or missing season settings', () => {
    const r = rowForm(
      withPattern({ weeks: 4, sensitivity: 'MEDIUM', slots: 4, dailyPercent: 25, excludeAcknowledged: false, learning: 'YEARS', heatingBase: 55, coolingBase: null }),
      'en',
    ).rules[1]
    expect([r.patternLearning, r.patternTemperature, r.patternHeating, r.patternCooling]).toEqual(['SEASON', null, '15', '18'])
    const neg = rowForm(withPattern({ weeks: 4, sensitivity: 'MEDIUM', slots: 4, dailyPercent: 25, excludeAcknowledged: false, heatingBase: -2.5 }), 'de').rules[1]
    expect(neg.patternHeating).toBe('-2,5')
  })

  it('checks heating and cooling base like the server, only with a temperature row', () => {
    const initial = rowForm(rowSettings(), 'de')
    const form = rowForm(rowSettings(), 'de')
    const temp = { id: 9200, name: 'Außentemperatur', readable: true }
    const a = { ...newPatternRule(), patternTemperature: temp, patternHeating: '41', patternCooling: '-31' }
    const b = { ...newPatternRule(), patternTemperature: temp, patternHeating: '20', patternCooling: '18' }
    const c = { ...newPatternRule(), patternTemperature: temp, patternHeating: 'x', patternCooling: '' }
    form.rules.push(a, b, c)
    const check = checkRow(form, rowChanges(initial, form), 'de')
    expect(check.body).toBeNull()
    const problem = (uid: string, field: string) => check.problems[`${uid}.${field}`]
    expect(problem(a.uid, 'patternHeating')).toEqual({ key: 'alarmSettings.problem.patternBase', params: { min: -30, max: 40 } })
    expect(problem(a.uid, 'patternCooling')?.key).toBe('alarmSettings.problem.patternBase')
    expect(problem(b.uid, 'patternHeating')).toBeUndefined()
    expect(problem(b.uid, 'patternCooling')?.key).toBe('alarmSettings.problem.patternBaseOrder')
    expect(problem(c.uid, 'patternHeating')?.key).toBe('alarmSettings.problem.patternBase')
    expect(problem(c.uid, 'patternCooling')?.key).toBe('alarmSettings.problem.patternBase')
    expect(i18n.global.t('alarmSettings.problem.patternBase', { min: -30, max: 40 })).toBe('Bitte eine Temperatur von -30 bis 40 °C eingeben.')

    /* equal bases are fine; without a temperature row the hidden bases are not checked (defaults are sent) */
    const ok = rowForm(rowSettings(), 'de')
    const d = { ...newPatternRule(), patternTemperature: temp, patternHeating: '16,5', patternCooling: '16,5' }
    const e = { ...newPatternRule(), patternHeating: '99', patternCooling: '18' }
    ok.rules.push(d, e)
    const okCheck = checkRow(ok, rowChanges(initial, ok), 'de')
    expect(okCheck.problems).toEqual({})
    expect(okCheck.body!.alarms!.rules[1].pattern).toMatchObject({ temperatureRow: { id: 9200 }, heatingBase: 16.5, coolingBase: 16.5 })
    expect(okCheck.body!.alarms!.rules[2].pattern).toMatchObject({ temperatureRow: null, heatingBase: 15, coolingBase: 18 })
  })

  it('switching a rule to another kind drops the pattern', () => {
    const settings = withPattern({ weeks: 8, sensitivity: 'MEDIUM', slots: 4, dailyPercent: 25, excludeAcknowledged: false })
    const initial = rowForm(settings, 'de')
    const form = rowForm(settings, 'de')
    form.rules[1] = { ...form.rules[1], kind: 'STATIC', operator: 'BIGGER', limit: '10' }
    const check = checkRow(form, rowChanges(initial, form), 'de')
    expect(check.problems).toEqual({})
    expect(check.body!.alarms!.rules[1]).toMatchObject({ kind: 'STATIC', limit: 10, operator: 'BIGGER' })
    expect(check.body!.alarms!.rules[1].pattern).toBeUndefined()
    expect(newRule().kind).toBe('STATIC')
  })
})

/* ------------------------------------------------------------------ dialog */

const mounted: VueWrapper[] = []
const Stub = defineComponent({ render: () => h('div') })

async function mountRow(settings: RowAlarmSettings, put = vi.fn()) {
  const get = vi.fn(async (path: string) => {
    if (path.startsWith('/web/rows/8100/alarm-settings?')) return settings
    if (path.startsWith('/web/rows/tree')) return []
    throw new Error('unexpected ' + path)
  })
  Object.assign(useAuthStore().http, { get, put })
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: Stub }] })
  await router.push('/')
  const w = mount(RowAlarmSettingsDialog, { props: { rowId: 8100 }, global: { plugins: [router, i18n] }, attachTo: document.body })
  mounted.push(w)
  await flushPromises()
  return { w, put, panel: document.body.querySelector<HTMLElement>('.alm-row-backdrop [role="dialog"]')! }
}

function fieldIn(root: HTMLElement, label: string): HTMLInputElement {
  const l = Array.from(root.querySelectorAll('label')).find((x) => x.textContent?.replace(/\s*\*$/, '').trim() === label)
  if (!l) throw new Error('no field ' + label)
  return document.getElementById(l.getAttribute('for')!) as HTMLInputElement
}

async function type(el: HTMLInputElement, value: string) {
  el.value = value
  el.dispatchEvent(new Event('input'))
  await flushPromises()
}

async function check(el: HTMLInputElement, on: boolean) {
  el.checked = on
  el.dispatchEvent(new Event('change'))
  await flushPromises()
}

async function submit(root: HTMLElement) {
  root.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }))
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

describe('pattern rule in the row alarm settings', () => {
  it('shows the pattern fields and hides limit, operator, row and mean', async () => {
    const { panel } = await mountRow(withPattern({ weeks: 6, sensitivity: 'LOW', slots: 8, dailyPercent: 0, excludeAcknowledged: false }))
    const rule = panel.querySelectorAll<HTMLElement>('.alm-rule')[1]
    expect(rule.querySelector<HTMLInputElement>('input[value="PATTERN"]')!.checked).toBe(true)
    expect(rule.textContent).toContain('Werktag, Samstag, Sonn-/Feiertag')
    expect(fieldIn(rule, 'Lernzeitraum (Wochen)').value).toBe('6')
    expect((fieldIn(rule, 'Empfindlichkeit') as unknown as HTMLSelectElement).selectedOptions[0].textContent).toBe('niedrig')
    expect(rule.querySelector<HTMLInputElement>('.alm-pattern-curve')!.checked).toBe(true)
    expect(fieldIn(rule, 'Werte in Folge').value).toBe('8')
    expect(rule.querySelector<HTMLInputElement>('.alm-pattern-daily')!.checked).toBe(false)
    expect(fieldIn(rule, 'Abweichung ± %').disabled).toBe(true)
    expect(rule.querySelector('select[id$="-op"]')).toBeNull()
    expect(rule.querySelector('input[id$="-limit"]')).toBeNull()
    expect(rule.querySelector('input[id$="-avg"]')).toBeNull()
    expect(rule.querySelector('input[id$="-tol"]')).toBeNull()
    /* validity, silent and standby times stay */
    expect(rule.textContent).toContain('Gilt nur zu bestimmten Zeiten')
    expect(rule.textContent).toContain('Ruhezeit')
    expect(rule.textContent).toContain('Bereitschaft')
  })

  it('switches a rule to "Erwartungswert" and saves the pattern', async () => {
    const put = vi.fn(async () => rowSettings({ version: V2 }))
    const { panel } = await mountRow(rowSettings(), put)
    const rule = () => panel.querySelectorAll<HTMLElement>('.alm-rule')[0]
    await check(rule().querySelector<HTMLInputElement>('input[value="PATTERN"]')!, true)
    await type(fieldIn(rule(), 'Lernzeitraum (Wochen)'), '10')
    await check(rule().querySelector<HTMLInputElement>('.alm-pattern-ack')!, true)
    await submit(panel)
    expect(put).toHaveBeenCalledTimes(1)
    const [, body] = put.mock.calls[0] as unknown as [string, { version: string; alarms: { rules: Record<string, unknown>[] } }]
    expect(body.version).toBe(V1)
    expect(body.alarms.rules[0]).toMatchObject({
      id: '1',
      kind: 'PATTERN',
      limit: null,
      limitData: null,
      pattern: { weeks: 10, sensitivity: 'MEDIUM', slots: 4, dailyPercent: 25, excludeAcknowledged: true, learning: 'SEASON', temperatureRow: null },
    })
    expect('operator' in body.alarms.rules[0]).toBe(false)
  })

  it('offers seasons or weeks and the temperature row with heating and cooling base', async () => {
    const put = vi.fn(async () => rowSettings({ version: V2 }))
    const settings = withPattern({
      weeks: 4,
      sensitivity: 'MEDIUM',
      slots: 4,
      dailyPercent: 25,
      excludeAcknowledged: false,
      learning: 'SEASON',
      temperatureRow: { id: 9200, name: 'Außentemperatur', readable: true },
      heatingBase: 15,
      coolingBase: 18,
    })
    const { panel } = await mountRow(settings, put)
    const rule = () => panel.querySelectorAll<HTMLElement>('.alm-rule')[1]
    const learning = fieldIn(rule(), 'Lernen aus') as unknown as HTMLSelectElement
    expect(Array.from(learning.options).map((o) => o.textContent)).toEqual(['Gleiche Jahreszeit (bis 3 Jahre)', 'Letzte Wochen'])
    expect(learning.value).toBe('SEASON')
    expect(rule().textContent).toContain('Winter (Dez–Feb), Übergangszeit (Mär–Mai, Sep–Nov), Sommer (Jun–Aug)')
    expect(rule().textContent).toContain('solange die Jahreszeit noch zu wenig Verlauf hat')
    expect(rule().querySelector('.alm-pattern-temp')!.textContent).toContain('Außentemperatur')
    expect(fieldIn(rule(), 'Heizgrenze (°C)').value).toBe('15')
    await type(fieldIn(rule(), 'Heizgrenze (°C)'), '20')
    await submit(panel)
    expect(put).not.toHaveBeenCalled()
    expect(panel.textContent).toContain('Die Kühlgrenze darf nicht unter der Heizgrenze liegen.')

    learning.value = 'WEEKS'
    learning.dispatchEvent(new Event('change'))
    await flushPromises()
    expect(rule().textContent).not.toContain('Übergangszeit')
    /* removing the temperature row hides the bases and sends null */
    rule().querySelector<HTMLButtonElement>('.alm-remove-temperature')!.click()
    await flushPromises()
    expect(rule().querySelector('input[id$="-pheat"]')).toBeNull()
    expect(rule().querySelector('.alm-pattern-temp')!.textContent).toContain('Keine gewählt')
    await submit(panel)
    expect(put).toHaveBeenCalledTimes(1)
    const [, body] = put.mock.calls[0] as unknown as [string, { alarms: { rules: Record<string, unknown>[] } }]
    expect(body.alarms.rules[1].pattern).toMatchObject({ learning: 'WEEKS', temperatureRow: null, heatingBase: 15, coolingBase: 18 })
  })

  it('does not send with both checks off', async () => {
    const put = vi.fn()
    const { panel } = await mountRow(withPattern({ weeks: 8, sensitivity: 'MEDIUM', slots: 4, dailyPercent: 25, excludeAcknowledged: false }), put)
    const rule = panel.querySelectorAll<HTMLElement>('.alm-rule')[1]
    await check(rule.querySelector<HTMLInputElement>('.alm-pattern-curve')!, false)
    await check(rule.querySelector<HTMLInputElement>('.alm-pattern-daily')!, false)
    await submit(panel)
    expect(put).not.toHaveBeenCalled()
    expect(panel.textContent).toContain('Bitte „Verlauf prüfen“ oder „Tagessumme prüfen“ einschalten.')
  })
})
