/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ReportConfig } from '../../src/api/reports'

/** A monthly report of the demo site (neutral names only). */
export function config(overrides: Partial<ReportConfig> = {}): ReportConfig {
  return {
    id: 24001,
    name: 'Monatsbericht Musterwerk',
    version: 'v1',
    canWrite: true,
    canDelete: true,
    general: {
      enabled: true,
      schedule: 'MONTHLY',
      startRecord: '2026-12-01T00:00:00+01:00',
      timeZone: 'Europe/Berlin',
      pdf: true,
      customSchedule: null,
    },
    rows: [
      {
        linkId: 24010,
        object: { id: 9001, name: 'Strom - Gesamt' },
        attribute: 'Value',
        title: 'Strom - Gesamt',
        variable: 'r1',
        aggregation: 'DAILY',
        manipulation: 'NONE',
        period: 'CURRENT',
        optional: false,
        previousYear: true,
      },
      {
        linkId: 24020,
        object: 9002,
        objectName: 'Gas - Gesamt',
        attribute: 'Value',
        title: 'Gas',
        variable: 'r2',
        aggregation: 'MONTHLY',
        manipulation: 'MAX',
        period: 'FIXED/YEAR',
        optional: true,
        previousYear: false,
      },
    ],
    recipients: {
      enabled: true,
      addresses: ['energie@example.org'],
      cc: [],
      bcc: [],
      users: [{ id: 501, name: 'Demo Nutzer' }],
      groups: [{ id: 601, name: 'Energieteam' }],
      subject: 'Monatsbericht',
      message: 'Anbei der Bericht.',
    },
    template: { standard: true, xlsx: { ts: '2026-12-01T06:00:00+01:00', name: 'Vorlage.xlsx' }, docx: null, check: { unknown: [], unused: [] } },
    status: { status: 'OK', periodStart: '2026-11-01T00:00:00+01:00', periodEnd: '2026-12-01T00:00:00+01:00', at: '2026-12-01T06:00:00+01:00', kind: 'SCHEDULED' },
    lastReport: { ts: '2026-12-01T06:00:00+01:00' },
    people: [
      { id: 501, name: 'Demo Nutzer', kind: 'USER', email: true },
      { id: 601, name: 'Energieteam', kind: 'GROUP', email: false },
      { id: 502, name: 'Zweiter Nutzer', kind: 'USER', email: true },
    ],
    ...overrides,
  }
}
