/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import { changeText, documentText, fieldLabel, nothingToDo, splitRecords } from '../src/admin/masterData'
import type { MasterDataRecord } from '../src/api/datasources'
import { i18n } from '../src/i18n'

/* R08: UTILMD master data texts; neutral ids. */
const t = (key: string, values?: Record<string, unknown>, plural?: number) =>
  plural == null ? i18n.global.t(key, values ?? {}) : i18n.global.t(key, values ?? {}, plural)

const record = (over: Partial<MasterDataRecord>): MasterDataRecord => ({
  parser: 1, ts: '2026-12-15T08:00:00.000+01:00', status: 'open', meteringLocations: [], meters: [], registers: [], skipped: [],
  meter: { id: 5, name: 'Zähler' }, changes: [], ...over,
})

describe('UTILMD master data texts (R08)', () => {
  it('describes each kind of change', () => {
    i18n.global.locale.value = 'de'
    expect(changeText({ id: 'field:Device Number', kind: 'FIELD', field: 'Device Number', current: 'A1', proposed: 'B2' }, t)).toBe('Gerätenummer: A1 → B2')
    expect(changeText({ id: 'field:Market Location', kind: 'FIELD', field: 'Market Location', current: null, proposed: '99999999990' }, t)).toBe('Marktlokation: leer → 99999999990')
    expect(changeText({ id: 'register:1-1:2.29.0', kind: 'REGISTER', obis: '1-1:2.29.0' }, t)).toBe('Zählwerk 1-1:2.29.0 anlegen')
    expect(changeText({ id: 'register:1-1:1.8.1', kind: 'REGISTER', obis: '1-1:1.8.1', name: 'HT' }, t)).toBe('Zählwerk 1-1:1.8.1 (HT) anlegen')
    expect(changeText({ id: 'mapping:1-1:1.29.0', kind: 'MAPPING', obis: '1-1:1.29.0', proposed: 'DE00|1-1:1.29.0' }, t)).toContain('MSCONS-Datenpunkt DE00|1-1:1.29.0 anlegen')
    expect(fieldLabel('Unknown', t)).toBe('Unknown')
  })

  it('names document codes and splits open from done records', () => {
    i18n.global.locale.value = 'de'
    expect(documentText('E03', t)).toBe('Änderung')
    expect(documentText('Z99', t)).toBe('Z99')
    expect(documentText(null, t)).toBe('–')
    const s = splitRecords([record({ status: 'open' }), record({ status: 'accepted' }), record({ status: 'dismissed' })])
    expect(s.open.length).toBe(1)
    expect(s.done.length).toBe(2)
    expect(nothingToDo(record({}))).toBe(true)
    expect(nothingToDo(record({ meter: null }))).toBe(false)
  })
})
