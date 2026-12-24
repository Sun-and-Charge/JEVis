/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { MasterDataChange, MasterDataRecord } from '../api/datasources'

/* R08: texts for UTILMD master data suggestions on the data source page (pure, tested). */

type T = (key: string, values?: Record<string, unknown>, plural?: number) => string

/** meter attribute -> i18n key below datasources.masterData.field */
const FIELD_KEYS: Record<string, string> = {
  'Meter Point': 'meterPoint',
  'Market Location': 'marketLocation',
  'Device Number': 'deviceNumber',
  'Balancing Method': 'balancingMethod',
  'Conversion Factor': 'conversionFactor',
}

export function fieldLabel(field: string | null | undefined, t: T): string {
  const key = field ? FIELD_KEYS[field] : undefined
  return key ? t(`datasources.masterData.field.${key}`) : (field ?? '')
}

/** one line per change: "Gerätenummer: 1EMH… → 1EMH…", "Zählwerk 1-1:2.29.0 anlegen", "MSCONS-Datenpunkt … anlegen" */
export function changeText(c: MasterDataChange, t: T): string {
  if (c.kind === 'FIELD') {
    return t('datasources.masterData.changeField', { field: fieldLabel(c.field, t), current: c.current || t('datasources.masterData.empty'), proposed: c.proposed ?? '' })
  }
  if (c.kind === 'REGISTER') {
    return c.name ? t('datasources.masterData.changeRegisterNamed', { obis: c.obis, name: c.name }) : t('datasources.masterData.changeRegister', { obis: c.obis })
  }
  return t('datasources.masterData.changeMapping', { key: c.proposed })
}

const DOCUMENTS = ['E01', 'E02', 'E03', 'Z14', 'E35', 'E44']

/** BGM document code as text ("Änderung", "Anmeldung" …), the code itself when unknown */
export function documentText(code: string | null | undefined, t: T): string {
  if (!code) return '–'
  return DOCUMENTS.includes(code) ? t(`datasources.masterData.document.${code}`) : code
}

/** open records first (as the server sorts), then the done ones */
export function splitRecords(records: MasterDataRecord[]): { open: MasterDataRecord[]; done: MasterDataRecord[] } {
  return { open: records.filter((r) => r.status === 'open'), done: records.filter((r) => r.status !== 'open') }
}

/** a record without differences to its meter: nothing to accept, only to close */
export function nothingToDo(r: MasterDataRecord): boolean {
  return r.meter != null && r.changes.length === 0
}
