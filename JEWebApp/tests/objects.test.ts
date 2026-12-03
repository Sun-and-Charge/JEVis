/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import type { AttributeField, EditorKind, TreeNode } from '../src/api/objects'
import { attributeFilePath, samplesPath, treePath } from '../src/api/objects'
import {
  descriptionHtml,
  draftValue,
  expressionVariables,
  formatTargets,
  hitPath,
  initialDraft,
  isDraftDirty,
  isPeriod,
  jobFinished,
  jobProgress,
  needsValidFrom,
  normalizeClasses,
  numberDisplay,
  numberedNames,
  objectErrorText,
  objectsOf,
  parseTargets,
  pathIds,
  samplesOf,
  targetLabel,
  templateLabel,
  templateName,
  unitOptionOf,
  unitText,
  validCount,
  valueText,
  visibleRows,
  type ExpressionDraft,
} from '../src/admin/objects'
import { httpError } from './fixtures/edit'

/* E10.2 helpers of "Verwaltung → Objekte"; neutral placeholder data. */

const node = (id: number, over: Partial<TreeNode> = {}): TreeNode => ({
  id,
  name: 'Objekt ' + id,
  jevisClass: 'Folder',
  hasChildren: false,
  canWrite: true,
  canCreate: true,
  canDelete: true,
  ...over,
})

const field = (editor: EditorKind, value: unknown, over: Partial<AttributeField> = {}): AttributeField => ({ name: 'A', editor, value, ...over })
const t = (key: string, values?: Record<string, unknown>) => (values ? `${key} ${JSON.stringify(values)}` : key)

describe('tree helpers', () => {
  it('lists roots and the children of expanded nodes depth first', () => {
    const roots = [node(1, { hasChildren: true }), node(2)]
    const children = new Map([
      [1, [node(10, { hasChildren: true }), node(11)]],
      [10, [node(100)]],
    ])
    expect(visibleRows(roots, children, new Set()).map((r) => r.node.id)).toEqual([1, 2])
    const rows = visibleRows(roots, children, new Set([1, 10]))
    expect(rows.map((r) => [r.node.id, r.level, r.parent])).toEqual([
      [1, 1, null],
      [10, 2, 1],
      [100, 3, 10],
      [11, 2, 1],
      [2, 1, null],
    ])
    expect(rows[1]).toMatchObject({ posinset: 1, setsize: 2 })
  })

  it('reads the path answer in its shapes', () => {
    expect(pathIds([1, 5, 9])).toEqual([1, 5, 9])
    expect(pathIds([{ id: 1 }, { id: 5 }])).toEqual([1, 5])
    expect(pathIds({ path: [3, 4] })).toEqual([3, 4])
    expect(pathIds(null)).toEqual([])
    expect(hitPath({ id: 1, name: 'x', path: ['Musterwerk', 'Zähler'] })).toBe('Musterwerk › Zähler')
  })

  it('builds the request paths', () => {
    expect(treePath()).toBe('/web/admin/tree')
    expect(treePath(5)).toBe('/web/admin/tree?parent=5')
    expect(samplesPath(5, 'Value', { limit: 100 })).toBe('/web/admin/objects/5/attributes/Value/samples?limit=100')
    expect(attributeFilePath(5, 'File Name', '2026-01-01T00:00:00Z')).toBe('/web/admin/objects/5/attributes/File%20Name/file?ts=2026-01-01T00%3A00%3A00Z')
  })
})

describe('answers', () => {
  it('finds the default class', () => {
    expect(normalizeClasses([{ name: 'Folder' }, { name: 'Data', default: true }]).defaultName).toBe('Data')
    expect(normalizeClasses({ classes: [{ name: 'Folder' }, { name: 'Data' }], default: 'Folder' }).defaultName).toBe('Folder')
    expect(normalizeClasses([{ name: 'Folder' }]).defaultName).toBe('Folder')
    expect(normalizeClasses(null)).toEqual({ classes: [], defaultName: null })
    /* as the server sends it: templates {id, label}, classes the caller may not create left out */
    const server = normalizeClasses([
      { name: 'Data', label: 'Daten', default: true, canCreate: true, templates: [{ id: 'electricKwh', label: 'Strom kWh' }] },
      { name: 'Report', label: 'Bericht', canCreate: false, templates: [] },
    ])
    expect(server.classes.map((c) => c.name)).toEqual(['Data'])
    expect(templateName(server.classes[0].templates![0])).toBe('electricKwh')
    expect(templateLabel(server.classes[0].templates![0])).toBe('Strom kWh')
  })

  it('reads created objects and samples', () => {
    expect(objectsOf([{ id: 1, name: 'A' }])).toEqual([{ id: 1, name: 'A', jevisClass: null }])
    expect(objectsOf({ objects: [{ object: { id: 2, name: 'B' } }] })).toEqual([{ id: 2, name: 'B', jevisClass: null }])
    expect(objectsOf({ id: 3, name: 'C' })).toHaveLength(1)
    const s = samplesOf({ samples: [{ ts: '2026-01-01T00:00:00Z', value: 1 }, { ts: '2026-02-01T00:00:00Z', value: 2 }] })
    expect(s.map((x) => x.value)).toEqual([2, 1])
  })

  it('computes copy progress', () => {
    expect(jobProgress({ state: 'running', total: 200, samples: 50, current: 'Zähler 1' })).toBe(25)
    expect(jobProgress({ state: 'running', total: 0, samples: 0, objects: 1, totalObjects: 4 })).toBe(25)
    expect(jobProgress({ state: 'running' })).toBeNull()
    expect(jobProgress({ state: 'done' })).toBe(100)
    expect(jobFinished({ state: 'running' })).toBe(false)
    expect(jobFinished({ state: 'cancelled' })).toBe(true)
  })

  it('numbers names and checks the count', () => {
    expect(numberedNames('Zähler', 1)).toEqual(['Zähler'])
    expect(numberedNames('Zähler ', 3)).toEqual(['Zähler 1', 'Zähler 2', 'Zähler 3'])
    expect(validCount(1)).toBe(true)
    expect(validCount(99)).toBe(true)
    expect(validCount(0)).toBe(false)
    expect(validCount(100)).toBe(false)
    expect(validCount(1.5)).toBe(false)
  })

  it('translates error codes and messages', () => {
    expect(objectErrorText(httpError(400, { code: 'CLASS_NOT_ALLOWED', message: 'x' }), t)).toBe('objects.error.CLASS_NOT_ALLOWED')
    expect(objectErrorText(httpError(400, { code: 'OTHER', message: 'Wert zu groß' }), t)).toBe('edit.error.invalid (Wert zu groß)')
    expect(objectErrorText(httpError(409, {}), t)).toBe('objects.error.conflict')
    expect(objectErrorText(httpError(413), t)).toBe('objects.error.TOO_LARGE')
  })

  it('shows units', () => {
    expect(unitText('kWh')).toBe('kWh')
    expect(unitText({ label: 'm³' })).toBe('m³')
    expect(unitText({ label: 'kWh', formula: 'kW·h', prefix: 'NONE' })).toBe('kWh')
    /* without label the formula, never the name of the prefix; dimensionless shows nothing */
    expect(unitText({ prefix: 'KILO', formula: 'kW' })).toBe('kW')
    expect(unitText({ formula: 'kW·h', prefix: 'NONE' })).toBe('kWh')
    expect(unitText({ label: '', formula: 'one', prefix: 'NONE' })).toBe('')
    expect(unitText({ formula: 'one', prefix: '' })).toBe('')
    expect(unitText('NONEone')).toBe('')
    expect(unitText('one')).toBe('')
    expect(unitText(null)).toBe('')
  })

  it('finds a stored unit in the unit list', () => {
    const list = [
      { group: 'none', label: '', formula: 'one', prefix: 'NONE' },
      { group: 'energy', label: 'kWh', formula: 'kW·h', prefix: 'NONE' },
      { group: 'power', label: 'kW', formula: 'kW', prefix: 'NONE' },
    ]
    expect(unitOptionOf(list, { label: 'kWh', formula: 'one', prefix: '' })?.formula).toBe('kW·h')
    expect(unitOptionOf(list, { label: '', formula: 'one', prefix: 'NONE' })?.group).toBe('none')
    expect(unitOptionOf(list, null)?.group).toBe('none')
    expect(unitOptionOf(list, { label: 'Fass', formula: 'one', prefix: 'NONE' })).toBeNull()
  })

  it('formats numbers with the locale and the decimals of the row', () => {
    expect(numberDisplay(15.994879999999998, 'de')).toBe('15,99488')
    expect(numberDisplay('3.0', 'de')).toBe('3')
    expect(numberDisplay(1234.5, 'en')).toBe('1,234.5')
    expect(numberDisplay(2.5, 'de', 2)).toBe('2,50')
    expect(numberDisplay('abc', 'de')).toBe('abc')
    const t = (k: string) => k
    expect(valueText({ editor: 'number' }, '15.994879999999998', 'de', t)).toBe('15,99488')
    expect(valueText({ editor: 'number' }, 15.994879999999998, 'de', t, 1)).toBe('16,0')
  })

  it('names a target with its parent', () => {
    expect(targetLabel('Bereinigte Daten', 'Strom - Bezug')).toBe('Strom - Bezug › Bereinigte Daten')
    expect(targetLabel('Bereinigte Daten', null)).toBe('Bereinigte Daten')
    expect(targetLabel(null, 'x')).toBe('')
  })

  it('keeps only safe tags of a description', () => {
    expect(descriptionHtml(null)).toBe('')
    expect(descriptionHtml('Erste Zeile\nzweite & 1 < 2')).toBe('Erste Zeile<br>zweite &amp; 1 &lt; 2')
    const html = descriptionHtml('<P class="x" onclick="alert(1)">Typ\n <ul><li>PERIODIC: <b>fest</b></li></ul><script>alert(1)</script><a href="javascript:x">Link</a><img src=x onerror=alert(1)>')
    expect(html).toContain('<p>Typ')
    expect(html).toContain('<ul><li>PERIODIC: <b>fest</b></li></ul>')
    expect(html).toContain('Link')
    expect(html).not.toMatch(/script|onclick|onerror|href|<img|<a|class=/)
  })
})

describe('editor values', () => {
  it('numbers use the decimal comma in German and are validated', () => {
    const f = field('number', 12.5)
    expect(initialDraft(f, 'de')).toBe('12,5')
    /* binary rounding noise is not shown in the field */
    expect(initialDraft(field('number', 11.714559999999999), 'de')).toBe('11,71456')
    expect(initialDraft(field('number', 0.1 + 0.2), 'en')).toBe('0.3')
    expect(initialDraft(field('number', 123456789.123456), 'en')).toBe('123456789.123456')
    expect(draftValue(f, '1.234,5', 'de')).toEqual({ value: 1234.5 })
    expect(draftValue(f, 'abc', 'de')).toEqual({ problem: 'objects.problem.number' })
    expect(draftValue(field('integer', 3), '3,5', 'de')).toEqual({ problem: 'objects.problem.integer' })
    expect(draftValue(field('integer', 3), '42', 'de')).toEqual({ value: 42 })
  })

  it('booleans, dates, times', () => {
    expect(initialDraft(field('boolean', 'true'), 'de')).toBe(true)
    expect(initialDraft(field('boolean', 0), 'de')).toBe(false)
    expect(initialDraft(field('date', '2026-03-04'), 'de')).toBe('2026-03-04')
    expect(draftValue(field('date', null), '2026-03-04', 'de')).toEqual({ value: '2026-03-04' })
    expect(draftValue(field('date', null), '', 'de')).toEqual({ problem: 'objects.problem.date' })
    expect(initialDraft(field('time', '07:30:00'), 'de')).toBe('07:30')
    /* the server sends what the Control Center stores: a full ISO date-time */
    expect(initialDraft(field('date', '2026-03-04T00:00:00.000+01:00'), 'de')).toBe('2026-03-04')
    expect(initialDraft(field('time', '2026-03-04T07:30:00.000+01:00'), 'de')).toBe('07:30')
    expect(isDraftDirty(field('time', '2026-03-04T07:30:00.000+01:00'), '07:30', 'de')).toBe(false)
    expect(draftValue(field('time', null), '25:00', 'de')).toEqual({ problem: 'objects.problem.time' })
    const dt = draftValue(field('datetime', null), '2026-03-04T10:15', 'de') as { value: string }
    expect(dt.value).toMatch(/^2026-03-04T10:15:00[+-]\d{2}:\d{2}$/)
  })

  it('periods are ISO periods and offer "gültig ab"', () => {
    expect(isPeriod('PT15M')).toBe(true)
    expect(isPeriod('P1M')).toBe(true)
    expect(isPeriod('P')).toBe(false)
    expect(isPeriod('15 min')).toBe(false)
    expect(draftValue(field('period', 'PT15M'), 'p1d', 'de')).toEqual({ value: 'P1D' })
    expect(needsValidFrom(field('period', null))).toBe(true)
    expect(needsValidFrom(field('number', null, { validity: 'AT_DATE' }))).toBe(true)
    expect(needsValidFrom(field('number', null, { validity: 'LAST' }))).toBe(false)
  })

  it('multi selection keeps the shape of the server', () => {
    expect(initialDraft(field('multiSelection', 'a;b'), 'de')).toEqual(['a', 'b'])
    expect(draftValue(field('multiSelection', 'a;b'), ['a', 'c'], 'de')).toEqual({ value: 'a;c' })
    expect(draftValue(field('multiSelection', ['a']), ['a', 'c'], 'de')).toEqual({ value: ['a', 'c'] })
  })

  it('calendar is "<country>,<state>"', () => {
    expect(initialDraft(field('calendar', 'DE,NW'), 'de')).toEqual({ country: 'DE', state: 'NW' })
    expect(draftValue(field('calendar', ''), { country: 'de', state: 'BY' }, 'de')).toEqual({ value: 'DE,BY' })
    expect(draftValue(field('calendar', ''), { country: '', state: 'BY' }, 'de')).toEqual({ problem: 'objects.problem.calendar' })
  })

  it('targets are "<id>[:attribute]" separated by ";"', () => {
    expect(parseTargets('12;13:Value')).toEqual([
      { id: 12, attribute: null },
      { id: 13, attribute: 'Value' },
    ])
    expect(formatTargets([{ id: 5, attribute: 'Value' }, { id: 6 }])).toBe('5:Value;6')
    expect(draftValue(field('attributeTarget', ''), ' 5:Value ; 6 ', 'de')).toEqual({ value: '5:Value;6' })
    expect(draftValue(field('objectTarget', ''), 'Zähler', 'de')).toEqual({ problem: 'objects.problem.target' })
    expect(draftValue(field('objectTarget', '5'), '', 'de')).toEqual({ value: '' })
  })

  it('passwords are write-only', () => {
    const f = field('passwordHash', null, { isSet: true })
    expect(initialDraft(f, 'de')).toBe('')
    expect(isDraftDirty(f, '', 'de')).toBe(false)
    expect(isDraftDirty(f, 'geheim', 'de')).toBe(true)
    expect(draftValue(f, 'geheim', 'de')).toEqual({ value: 'geheim' })
    expect(draftValue(f, '', 'de')).toEqual({ problem: 'objects.problem.password' })
  })

  it('gps checks the ranges', () => {
    const f = field('gps', { lat: 51.5, lon: 7.25, ele: 100 })
    expect(initialDraft(f, 'de')).toEqual({ lat: '51,5', lon: '7,25', ele: '100' })
    expect(draftValue(f, { lat: '51,5', lon: '7,25', ele: '' }, 'de')).toEqual({ value: { lat: 51.5, lon: 7.25 } })
    expect(draftValue(f, { lat: '95', lon: '7', ele: '' }, 'de')).toEqual({ problem: 'objects.problem.lat' })
    expect(draftValue(f, { lat: '50', lon: '190', ele: '' }, 'de')).toEqual({ problem: 'objects.problem.lon' })
  })

  it('json is formatted, validated and sent in the shape of the server', () => {
    const asText = field('json', '{"a":1}')
    expect(initialDraft(asText, 'de')).toBe('{\n  "a": 1\n}')
    expect(isDraftDirty(asText, '{\n  "a": 1\n}', 'de')).toBe(false)
    expect(draftValue(asText, '{ "a": 2 }', 'de')).toEqual({ value: '{"a":2}' })
    expect(draftValue(field('json', { a: 1 }), '{ "a": 2 }', 'de')).toEqual({ value: { a: 2 } })
    const bad = draftValue(asText, '{ a: 2 }', 'de')
    expect('problem' in bad && bad.problem).toBe('objects.problem.json')
  })

  it('expression checks variables and inputs', () => {
    expect(expressionVariables('#{a} + #{b} * #{Pi} + #{E}')).toEqual(['a', 'b'])
    const f = field('expression', { expression: '#{a}', inputs: [{ id: 7, identifier: 'a', target: '5:Value', inputType: 'PERIODIC' }] })
    const draft = initialDraft(f, 'de') as ExpressionDraft
    expect(draft.inputs).toHaveLength(1)
    expect(isDraftDirty(f, draft, 'de')).toBe(false)
    const added: ExpressionDraft = { expression: '#{a} + #{b}', inputs: [...draft.inputs, { id: null, identifier: 'b', target: '6:Value', inputType: 'PERIODIC' }] }
    expect(draftValue(f, added, 'de')).toEqual({
      value: {
        expression: '#{a} + #{b}',
        inputs: [
          { id: 7, identifier: 'a', target: '5:Value', inputType: 'PERIODIC' },
          { identifier: 'b', target: '6:Value', inputType: 'PERIODIC' },
        ],
      },
    })
    expect(draftValue(f, { ...added, expression: '#{a} + #{c}' }, 'de')).toEqual({ problem: 'objects.problem.variable', values: { names: 'c' } })
    expect(draftValue(f, { ...added, inputs: [...added.inputs, { identifier: 'a', target: '1', inputType: null }] }, 'de')).toEqual({
      problem: 'objects.problem.identifierTwice',
      values: { name: 'a' },
    })
    expect(draftValue(f, { expression: '1', inputs: [{ identifier: 'x', target: null }] }, 'de')).toEqual({ problem: 'objects.problem.inputTarget' })
  })

  it('files are dirty only with a chosen file', () => {
    const f = field('file', { fileName: 'plan.pdf', size: 1000 })
    expect(isDraftDirty(f, { file: null }, 'de')).toBe(false)
    const file = new File(['x'], 'neu.pdf')
    expect(isDraftDirty(f, { file }, 'de')).toBe(true)
    expect(draftValue(f, { file }, 'de')).toEqual({ value: file })
  })

  it('text keeps the input as is', () => {
    expect(draftValue(field('text', 'a'), ' b ', 'de')).toEqual({ value: ' b ' })
    expect(isDraftDirty(field('text', null), '', 'de')).toBe(false)
  })
})
