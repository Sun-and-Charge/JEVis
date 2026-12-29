/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it, vi } from 'vitest'
import {
  createExport,
  createSchedule,
  deleteExport,
  exportLink,
  loadJobs,
  loadParts,
  loadPurgePreview,
  loadSchedules,
  purgeOrganisation,
  runSchedule,
  updateSchedule,
  type ExportSchedule,
} from '../src/api/exports'
import {
  anyActive,
  canPurge,
  confirmMatches,
  emptyExportForm,
  exportBody,
  exportErrorText,
  exportProblems,
  exportTabs,
  expandParts,
  jobBadge,
  matchingPreset,
  newScheduleForm,
  organisations,
  parseTab,
  partChoices,
  presetAllowed,
  presetSelection,
  progressPercent,
  recipientList,
  scheduleBody,
  scheduleForm,
  scheduleProblems,
  statusOf,
  togglePart,
  withoutLocked,
} from '../src/admin/exports'
import type { HttpClient } from '../src/api/http'
import { httpError } from './fixtures/edit'
import { PARTS, PRESETS } from './fixtures/exports'

/* Tender point 16: export page logic with neutral placeholder data. */

const t = (key: string, values?: Record<string, unknown>) => (values ? `${key} ${JSON.stringify(values)}` : key)

function schedule(over: Partial<ExportSchedule> = {}): ExportSchedule {
  return {
    id: 900,
    name: 'Monatsexport',
    parent: 1,
    enabled: true,
    scope: 1,
    parts: ['data'],
    period: 'LAST_MONTH',
    aggregation: 'DAY',
    xlsx: true,
    language: 'de',
    timeZone: 'Europe/Berlin',
    schedule: 'MONTHLY',
    time: '02:30',
    day: '1',
    target: 'SFTP',
    folder: null,
    sftp: { host: 'sftp.example.org', port: '22', user: 'export', directory: '/in', hostKey: 'SHA256:abc', hasPassword: true, hasKey: false },
    recipients: [],
    runAs: { id: 7, account: 'admin' },
    runAsValid: true,
    lastRun: null,
    lastStatus: null,
    nextRun: null,
    canWrite: true,
    ...over,
  }
}

describe('tabs', () => {
  it('offers schedules to managers and the deletion to Sys Admins only', () => {
    expect(exportTabs(false, false)).toEqual(['exports'])
    expect(exportTabs(true, false)).toEqual(['exports', 'schedules'])
    expect(exportTabs(false, true)).toEqual(['exports', 'schedules', 'purge'])
    expect(parseTab('purge', ['exports', 'schedules'])).toBe('exports')
    expect(parseTab(['schedules'], ['exports', 'schedules'])).toBe('schedules')
  })
})

describe('part selection and presets', () => {
  const reader = partChoices(PARTS, false)
  const manager = partChoices(PARTS, true)

  it('locks the handover parts for readers', () => {
    expect(reader.filter((p) => p.locked).map((p) => p.id)).toEqual(['user-log', 'jex'])
    expect(manager.some((p) => p.locked)).toBe(false)
  })

  it('switches parts in server order and never switches a locked part on', () => {
    expect(togglePart(['metadata'], 'values-raw', true, reader)).toEqual(['values-raw', 'metadata'])
    expect(togglePart(['metadata'], 'jex', true, reader)).toEqual(['metadata'])
    expect(togglePart(['metadata', 'jex'], 'jex', false, reader)).toEqual(['metadata'])
    expect(togglePart([], 'jex', true, manager)).toEqual(['jex'])
  })

  it('"Übergabepaket" selects all parts for managers; it is not allowed for readers', () => {
    expect(presetSelection(PRESETS[0], manager)).toEqual(PARTS.map((p) => p.id))
    expect(presetAllowed(PRESETS[0], false)).toBe(false)
    expect(presetAllowed(PRESETS[0], true)).toBe(true)
    expect(presetSelection(PRESETS[0], reader)).toEqual(['values-raw', 'values-clean', 'metadata'])
    expect(matchingPreset(PARTS.map((p) => p.id), PRESETS)).toBe('handover')
    expect(matchingPreset(['metadata', 'values-raw', 'values-clean'], PRESETS)).toBe('data')
    expect(matchingPreset(['metadata'], PRESETS)).toBeNull()
  })

  it('expands a stored preset id into its parts', () => {
    expect(expandParts(['data', 'metadata', 'jex'], PRESETS)).toEqual(['values-raw', 'values-clean', 'metadata', 'jex'])
  })

  it('drops locked parts when the scope changes', () => {
    expect(withoutLocked(['metadata', 'jex'], reader)).toEqual(['metadata'])
  })
})

describe('export form', () => {
  const today = new Date(2026, 11, 28)

  it('checks scope, parts and the period only if a part uses it', () => {
    const form = emptyExportForm(1, today)
    expect(form.from).toBe('2026-01-01')
    expect(form.until).toBe('2026-12-28')
    expect(exportProblems(form, PARTS)).toEqual(['parts'])
    expect(exportProblems({ ...form, parts: ['metadata'], from: '', until: '' }, PARTS)).toEqual([])
    expect(exportProblems({ ...form, parts: ['values-raw'], from: '', until: '' }, PARTS)).toEqual(['from', 'until'])
    expect(exportProblems({ ...form, parts: ['values-raw'], from: '2026-05-01', until: '2026-04-01' }, PARTS)).toEqual(['order'])
    expect(exportProblems({ ...form, parts: ['values-raw'], from: '2000-01-01' }, PARTS, 20)).toEqual(['years'])
    expect(exportProblems({ ...form, scope: null, subtree: 'x1', parts: ['metadata'] }, PARTS)).toEqual(['scope', 'subtree'])
  })

  it('builds the body: period and aggregation only where used, subtree as scope', () => {
    const form = { ...emptyExportForm(1, today), parts: ['metadata'], aggregation: 'HOUR', name: '  Paket 2026 ' }
    expect(exportBody(form, PARTS, 'Europe/Berlin', 'de')).toEqual({ scope: 1, parts: ['metadata'], timeZone: 'Europe/Berlin', aggregation: 'NONE', xlsx: true, language: 'de', name: 'Paket 2026' })
    const clean = exportBody({ ...form, parts: ['values-clean'], subtree: '4711', name: '' }, PARTS, 'Europe/Berlin', 'en')
    expect(clean).toEqual({ scope: 4711, parts: ['values-clean'], timeZone: 'Europe/Berlin', aggregation: 'HOUR', xlsx: true, language: 'en', from: '2026-01-01', until: '2026-12-28' })
  })

  it('whole period: no dates needed or sent', () => {
    const form = { ...emptyExportForm(1, today), parts: ['values-raw'], from: '', until: '', allTime: true }
    expect(exportProblems(form, PARTS)).toEqual([])
    const body = exportBody(form, PARTS, 'Europe/Berlin', 'de')
    expect(body.allTime).toBe(true)
    expect(body.from).toBeUndefined()
    expect(body.until).toBeUndefined()
  })
})

describe('jobs', () => {
  it('polls only while a job waits or runs', () => {
    expect(anyActive([{ state: 'done' }, { state: 'failed' }])).toBe(false)
    expect(anyActive([{ state: 'done' }, { state: 'queued' }])).toBe(true)
    expect(anyActive([{ state: 'running' }])).toBe(true)
    expect(anyActive(null)).toBe(false)
  })

  it('maps states to badges and progress', () => {
    expect(jobBadge('running')).toEqual({ key: 'running', cls: 'is-inProgress' })
    expect(jobBadge('failed').key).toBe('failed')
    expect(jobBadge('whatever').key).toBe('unknown')
    expect(progressPercent({ progress: { part: 'metadata', done: 1, total: 4 } })).toBe(25)
    expect(progressPercent({ progress: { done: 1, total: 0 } })).toBeNull()
  })

  it('translates the error codes of the contract', () => {
    expect(exportErrorText(httpError(409, { code: 'JOB_RUNNING', message: 'x' }), t)).toBe('exports.error.JOB_RUNNING')
    expect(exportErrorText(httpError(400, { code: 'PERIOD', message: 'until before from' }), t)).toBe('exports.error.PERIOD (until before from)')
    expect(exportErrorText(httpError(410, ''), t)).toBe('exports.error.EXPIRED')
    expect(exportErrorText(new Error('net'), t)).toBe('exports.error.failed')
  })
})

describe('schedules', () => {
  it('never puts a stored secret into the form and keeps it by default', () => {
    const f = scheduleForm(schedule(), 'Europe/Berlin')
    expect(f.hasPassword).toBe(true)
    expect(f.password).toBe('')
    expect(f.passwordMode).toBe('keep')
    expect(f.keyMode).toBe('set')
    const body = scheduleBody(f)
    expect(body.sftp).toEqual({ host: 'sftp.example.org', port: '22', user: 'export', directory: '/in' })
    expect(body.parent).toBeUndefined()
    expect(scheduleProblems(f)).toEqual([])
  })

  it('sends a new password, "" to remove it, and resets the fingerprint on request', () => {
    const f = scheduleForm(schedule(), 'Europe/Berlin')
    expect(scheduleBody({ ...f, passwordMode: 'set', password: 'geheim' }).sftp?.password).toBe('geheim')
    const removed = { ...f, passwordMode: 'remove' as const }
    expect(scheduleBody(removed).sftp?.password).toBe('')
    expect(scheduleProblems(removed)).toEqual(['sftpSecret'])
    expect(scheduleBody({ ...f, resetHostKey: true }).sftp?.hostKey).toBe('')
  })

  it('checks rhythm, folder and recipients', () => {
    const f = { ...newScheduleForm(1, 'de', 'Europe/Berlin'), name: 'Täglich', parts: ['metadata'], recipients: 'a@example.org; b@example.org' }
    expect(scheduleProblems(f)).toEqual([])
    expect(recipientList(f.recipients)).toEqual(['a@example.org', 'b@example.org'])
    expect(scheduleProblems({ ...f, recipients: 'kein-mail' })).toEqual(['recipients'])
    expect(scheduleProblems({ ...f, schedule: 'WEEKLY', day: '8' })).toEqual(['day'])
    expect(scheduleProblems({ ...f, time: '25:00' })).toEqual(['time'])
    expect(scheduleProblems({ ...f, target: 'FOLDER', folder: '../etc' })).toEqual(['folder'])
    expect(scheduleProblems({ ...f, target: 'FOLDER', folder: 'werk/monat' })).toEqual([])
    const body = scheduleBody({ ...f, schedule: 'DAILY' })
    expect(body).toMatchObject({ parent: 1, scope: 1, day: '', target: 'EMAIL', recipients: ['a@example.org', 'b@example.org'] })
    expect(body.sftp).toBeUndefined()
  })

  it('reads the last status as JSON or old plain text', () => {
    expect(statusOf(schedule({ lastStatus: { state: 'done', bytes: 10 } }))?.state).toBe('done')
    expect(statusOf(schedule({ lastStatus: 'Fehler' }))).toEqual({ state: 'failed', error: { message: 'Fehler' } })
    expect(statusOf(schedule())).toBeNull()
  })
})

describe('delete organisation', () => {
  const preview = { organisation: { id: 1, name: 'Musterwerk' }, confirmName: 'Musterwerk', blockers: [] }

  it('needs the exact name, a reason and no blockers', () => {
    expect(confirmMatches('Musterwerk', 'Musterwerk')).toBe(true)
    expect(confirmMatches(' Musterwerk ', 'Musterwerk')).toBe(true)
    expect(confirmMatches('musterwerk', 'Musterwerk')).toBe(false)
    expect(confirmMatches('', '')).toBe(false)
    expect(canPurge(preview, 'Musterwerk', 'Vertragsende')).toBe(true)
    expect(canPurge(preview, 'Musterwerk', ' ')).toBe(false)
    expect(canPurge(preview, 'Muster', 'Vertragsende')).toBe(false)
    expect(canPurge({ ...preview, blockers: [{ code: 'SHARED_USER', name: 'emuster' }] }, 'Musterwerk', 'Vertragsende')).toBe(false)
    expect(canPurge(null, 'Musterwerk', 'x')).toBe(false)
  })

  it('offers organisations only', () => {
    expect(organisations([{ id: 1, name: 'A', className: 'Organization', path: 'A', canManage: true }, { id: 2, name: 'B', className: 'Building', path: 'A / B', canManage: true }]).map((o) => o.id)).toEqual([1])
  })
})

describe('api paths', () => {
  it('calls the endpoints of the contract', async () => {
    const get = vi.fn(async () => ({}))
    const post = vi.fn(async () => ({}))
    const put = vi.fn(async () => ({}))
    const del = vi.fn(async () => undefined)
    const getBlob = vi.fn(async () => new Blob())
    const http = { get, post, put, delete: del, getBlob } as unknown as HttpClient
    await loadParts(http, 'de')
    await loadJobs(http, true)
    await loadSchedules(http, 5)
    await loadPurgePreview(http, 23)
    expect(get.mock.calls.map((c) => (c as unknown[])[0])).toEqual(['/web/exports/parts?lang=de', '/web/exports?all=true', '/web/exports/schedules?site=5', '/web/admin/organisations/23/purge-preview'])
    await createExport(http, { scope: 1, parts: ['metadata'], timeZone: 'UTC', aggregation: 'NONE', xlsx: false, language: 'de' })
    await runSchedule(http, 9)
    await purgeOrganisation(http, 23, 'Musterwerk', 'Ende')
    await createSchedule(http, scheduleBody(newScheduleForm(1, 'de', 'UTC')))
    expect(post.mock.calls.map((c) => (c as unknown[])[0])).toEqual(['/web/exports', '/web/exports/schedules/9/run', '/web/admin/organisations/23/purge', '/web/exports/schedules'])
    expect((post.mock.calls[2] as unknown[])[1]).toEqual({ confirmName: 'Musterwerk', reason: 'Ende' })
    await updateSchedule(http, 9, scheduleBody(newScheduleForm(1, 'de', 'UTC')))
    expect((put.mock.calls[0] as unknown[])[0]).toBe('/web/exports/schedules/9')
    await deleteExport(http, 'a/b')
    expect((del.mock.calls[0] as unknown[])[0]).toBe('/web/exports/a%2Fb')
    await exportLink(http, 'abc')
    expect((post.mock.calls[4] as unknown[])[0]).toBe('/web/exports/abc/link')
    expect(getBlob).not.toHaveBeenCalled()
  })
})
