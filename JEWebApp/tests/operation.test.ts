/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it, vi } from 'vitest'
import type { DeviceCommand } from '../src/api/operation'
import { cancelCommand, loadCommand, loadControlPoints, loadOperationLog, sendCommand } from '../src/api/operation'
import {
  allAreas,
  AREA_KEYS,
  areaLevel,
  areaLevelsFor,
  areaLevelsOf,
  areaOfGroupName,
  areaRows,
  changedAreaAssignments,
  coveredByPresets,
  presetAreaKeys,
  presetAreaState,
  withAllAreas,
} from '../src/admin/admin'
import { matrixRows } from '../src/admin/rightsMatrix'
import { notifierInfo } from '../src/admin/services'
import { configControlPoints } from '../src/dashboard/controlPoints'
import { moduleCounts } from '../src/api/navigation'
import { groupOfRoute, groupPages, menuGroups } from '../src/nav/menu'
import {
  canSend,
  commandOf,
  controlPointOf,
  currentValue,
  decimalsOf,
  defaultLogFilter,
  isFinal,
  limitsText,
  logOf,
  logPeriodCheck,
  operationError,
  operationErrorText,
  operationLogExportPath,
  operationLogQuery,
  parseNumberInput,
  pointListOf,
  pollCommand,
  setControlPoint,
  sourceControlPoints,
  sourceText,
  stepValue,
  valueProblem,
  valueText,
  widgetCommandValue,
} from '../src/operation/operation'
import { httpError } from './fixtures/edit'

/* Tender point 14 "Steuerung": helpers, value rules, polling, error texts, widget setting, 7th area (neutral data) */

const t = (key: string, values?: Record<string, unknown>) => (values ? `${key} ${JSON.stringify(values)}` : key)

const rawPoint = (over: Record<string, unknown> = {}) => ({
  id: 9001,
  name: 'Heizung Verwaltung – Sollwert',
  path: 'Musterwerk / Steuerungen',
  site: 100,
  valueType: 'NUMBER',
  unit: '°C',
  min: 16,
  max: 24,
  step: 0.5,
  labels: { on: 'Ein', off: 'Aus' },
  enabled: true,
  confirm: true,
  canOperate: true,
  canEdit: false,
  connection: 8800,
  notifier: null,
  unavailable: null,
  setpoint: { value: 21, ts: '2026-12-30T10:00:00.000+01:00' },
  actual: { value: 20.5, ts: '2026-12-30T10:05:00.000+01:00' },
  actualHidden: false,
  openCommand: null,
  last: { status: 'WRITTEN', ts: '2026-12-30T10:00:01.000+01:00', user: 'demo-verwalter', value: '21' },
  ...over,
})

const command = (over: Partial<DeviceCommand> = {}): DeviceCommand => ({
  id: 4711,
  point: 9001,
  site: 100,
  value: '21.5',
  status: 'PENDING',
  final: false,
  user: 'demo-verwalter',
  requestedAt: '2026-12-31T09:00:00.000+01:00',
  source: 'web',
  reason: null,
  oldValue: null,
  readbackValue: null,
  message: null,
  timeout: 30,
  ...over,
})

describe('answers', () => {
  it('reads the point list defensively', () => {
    const list = pointListOf({ site: 100, available: true, points: [rawPoint(), { id: 'x' }, rawPoint({ id: 9002, valueType: 'BOOLEAN', labels: null, unavailable: 'NOTIFIER_UNREACHABLE' })] })
    expect(list.points).toHaveLength(2)
    expect(list.available).toBe(true)
    expect(list.points[0].step).toBe(0.5)
    expect(list.points[1].labels).toEqual({ on: 'Ein', off: 'Aus' })
    expect(list.points[1].unavailable).toBe('NOTIFIER_UNREACHABLE')
    expect(pointListOf({ points: [], available: false }).available).toBe(false)
    expect(pointListOf(null).points).toEqual([])
    /* a disabled point without `unavailable` (older answer) still counts as disabled */
    expect(pointListOf({ points: [rawPoint({ enabled: false })] }).points[0].unavailable).toBe('DISABLED')
    expect(pointListOf({ points: [rawPoint({ labels: null })] }, false).points[0].labels).toEqual({ on: 'On', off: 'Off' })
  })

  it('reads commands and log pages', () => {
    expect(commandOf({ id: 1, status: 'WRITTEN', value: 21 })?.final).toBe(true)
    expect(commandOf({ id: 1, status: 'CLAIMED' })?.final).toBe(false)
    expect(commandOf({ status: 'WRITTEN' })).toBeNull()
    const log = logOf({ commands: [{ id: 3, status: 'FAILED', pointName: 'Lüftung Halle – Freigabe' }, null], next: 3 })
    expect(log.commands).toHaveLength(1)
    expect(log.next).toBe(3)
    expect(logOf({}).next).toBeNull()
  })

  it('decides whether a command can be sent', () => {
    const p = pointListOf({ points: [rawPoint()] }).points[0]
    expect(canSend(p)).toBe(true)
    expect(canSend(p, false)).toBe(false)
    expect(canSend({ ...p, canOperate: false })).toBe(false)
    expect(canSend({ ...p, unavailable: 'NOTIFIER_UNREACHABLE' })).toBe(false)
    expect(canSend({ ...p, openCommand: command() })).toBe(false)
  })

  it('calls the endpoints of the contract', async () => {
    const mocks = { get: vi.fn(async (_p: string) => ({})), post: vi.fn(async (_p: string, _b?: unknown) => ({})), delete: vi.fn(async (_p: string) => ({})) }
    const http = mocks as never as Parameters<typeof sendCommand>[0] & Parameters<typeof loadCommand>[0] & Parameters<typeof cancelCommand>[0]
    const { get, post, delete: del } = mocks
    await loadControlPoints(http, 100, 'de')
    expect(get).toHaveBeenLastCalledWith('/web/operation?site=100&lang=de')
    await loadControlPoints(http, null)
    expect(get).toHaveBeenLastCalledWith('/web/operation')
    await sendCommand(http, 9001, { value: 21.5, source: 'web-widget' }, 'de')
    expect(post).toHaveBeenLastCalledWith('/web/operation/9001/commands?lang=de', { value: 21.5, source: 'web-widget' })
    await loadCommand(http, 4711)
    expect(get).toHaveBeenLastCalledWith('/web/operation/commands/4711')
    await cancelCommand(http, 4711)
    expect(del).toHaveBeenLastCalledWith('/web/operation/commands/4711')
    await loadOperationLog(http, 'site=100')
    expect(get).toHaveBeenLastCalledWith('/web/operation/log?site=100')
  })
})

describe('values', () => {
  const p = { min: 16, max: 24, step: 0.5 }

  it('parses numbers with comma or dot', () => {
    expect(parseNumberInput('21,5')).toBe(21.5)
    expect(parseNumberInput(' 21.5 ')).toBe(21.5)
    expect(parseNumberInput('-3')).toBe(-3)
    expect(parseNumberInput('21,5 °C')).toBeNull()
    expect(parseNumberInput('')).toBeNull()
    expect(parseNumberInput('1e3')).toBeNull()
    expect(decimalsOf(0.5)).toBe(1)
    expect(decimalsOf(0.25)).toBe(2)
    expect(decimalsOf(1)).toBe(0)
    expect(decimalsOf(null)).toBe(0)
  })

  it('checks min, max and the step counted from min like the server', () => {
    expect(valueProblem(p, 21.5)).toBeNull()
    expect(valueProblem(p, 16)).toBeNull()
    expect(valueProblem(p, 24)).toBeNull()
    expect(valueProblem(p, 15.5)).toEqual({ key: 'operation.value.belowMin', params: { min: 16 } })
    expect(valueProblem(p, 24.5)).toEqual({ key: 'operation.value.aboveMax', params: { max: 24 } })
    expect(valueProblem(p, 21.3)).toEqual({ key: 'operation.value.step', params: { step: 0.5, base: 16 } })
    expect(valueProblem(p, null)?.key).toBe('operation.value.notNumber')
    /* step from min: 0.3 steps from 0.1 */
    expect(valueProblem({ min: 0.1, max: null, step: 0.3 }, 0.7)).toBeNull()
    expect(valueProblem({ min: null, max: null, step: 0 }, 21.37)).toBeNull()
  })

  it('steps on the grid and within the limits', () => {
    expect(stepValue(p, 21, 1)).toBe(21.5)
    expect(stepValue(p, 21, -1)).toBe(20.5)
    expect(stepValue(p, 24, 1)).toBe(24)
    expect(stepValue(p, 16, -1)).toBe(16)
    /* off the grid: the first press snaps to the next grid value in that direction */
    expect(stepValue(p, 21.3, 1)).toBe(21.5)
    expect(stepValue(p, 21.3, -1)).toBe(21)
    expect(stepValue(p, null, 1)).toBe(16.5)
    expect(stepValue({ min: 0, max: 1, step: 0.1 }, 0.2, 1)).toBe(0.3)
    expect(stepValue({ min: null, max: null, step: null }, 5, 1)).toBe(6)
  })

  it('shows values with labels, decimals and unit', () => {
    const point = pointListOf({ points: [rawPoint()] }).points[0]
    expect(valueText(point, 21.5, 'de')).toBe('21,5 °C')
    expect(valueText(point, '21', 'de')).toBe('21,0 °C')
    expect(valueText(point, null, 'de')).toBe('–')
    const bool = { ...point, valueType: 'BOOLEAN' as const }
    expect(valueText(bool, 'true', 'de')).toBe('Ein')
    expect(valueText(bool, 0, 'de')).toBe('Aus')
    expect(currentValue(point)).toBe(20.5)
    expect(currentValue({ ...point, actual: null })).toBe(21)
    expect(currentValue({ ...bool, actual: null, setpoint: { value: 1, ts: 'x' } })).toBe(true)
    expect(limitsText(point, t, 'de')).toBe('operation.limits.range {"min":"16","max":"24"} °C, operation.limits.step {"step":"0,5"}')
    expect(limitsText(bool, t, 'de')).toBe('')
  })
})

describe('polling', () => {
  it('reads the command every second until it is final', async () => {
    const answers = [command({ status: 'CLAIMED' }), command({ status: 'CLAIMED' }), command({ status: 'WRITTEN', final: true, readbackValue: '21.5' })]
    const get = vi.fn(async () => answers.shift())
    const sleeps: number[] = []
    const updates: string[] = []
    const end = await pollCommand(get, command(), { sleep: async (ms) => void sleeps.push(ms), onUpdate: (c) => updates.push(String(c.status)) })
    expect(end.status).toBe('WRITTEN')
    expect(end.readbackValue).toBe('21.5')
    expect(get).toHaveBeenCalledTimes(3)
    expect(sleeps).toEqual([1000, 1000, 1000])
    expect(updates).toEqual(['CLAIMED', 'CLAIMED', 'WRITTEN'])
  })

  it('tolerates read errors, stops when asked and gives up after maxMs', async () => {
    let n = 0
    const get = vi.fn(async () => {
      n++
      if (n === 1) throw new Error('network')
      return command({ status: 'TIMEOUT', final: true })
    })
    expect((await pollCommand(get, command(), { sleep: async () => undefined })).status).toBe('TIMEOUT')
    expect(get).toHaveBeenCalledTimes(2)

    const never = vi.fn(async () => command())
    let stop = false
    const stopped = pollCommand(never, command(), { sleep: async () => void (stop = true), stopped: () => stop })
    expect((await stopped).status).toBe('PENDING')

    let clock = 0
    const slow = await pollCommand(never, command(), { sleep: async (ms) => void (clock += ms), now: () => clock, maxMs: 3000 })
    expect(slow.status).toBe('PENDING')
    expect(never.mock.calls.length).toBeLessThanOrEqual(5)
    /* a final command is returned at once */
    expect(isFinal(command({ status: 'CANCELLED' }))).toBe(true)
    expect((await pollCommand(never, command({ status: 'FAILED', final: true }))).status).toBe('FAILED')
  })
})

describe('error texts', () => {
  const point = pointListOf({ points: [rawPoint()] }).points[0]

  it('maps the codes of the server to readable texts', () => {
    const text = (status: number, body: unknown) => operationErrorText(httpError(status, body), t, 'de', point)
    expect(text(403, { code: 'NO_EXECUTE', message: 'x' })).toBe('operation.error.NO_EXECUTE')
    expect(text(423, { code: 'DISABLED' })).toBe('operation.error.DISABLED')
    expect(text(503, { code: 'NOTIFIER_UNREACHABLE' })).toBe('operation.error.NOTIFIER_UNREACHABLE')
    expect(text(503, { code: 'NOT_AVAILABLE' })).toBe('operation.error.NOT_AVAILABLE')
    expect(text(400, { code: 'INVALID_VALUE', message: 'The value is above the maximum 24' })).toBe(
      'operation.error.INVALID_VALUE operation.error.limits {"limits":"operation.limits.range {\\"min\\":\\"16\\",\\"max\\":\\"24\\"} °C, operation.limits.step {\\"step\\":\\"0,5\\"}"} (The value is above the maximum 24)',
    )
    expect(text(409, { code: 'OPEN_COMMAND', command: { id: 5, status: 'CLAIMED', value: '22', user: 'demo-user' } })).toBe(
      'operation.error.OPEN_COMMANDWith {"user":"demo-user","value":"22,0 °C","status":"operation.status.CLAIMED"}',
    )
    expect(text(409, { code: 'OPEN_COMMAND' })).toBe('operation.error.OPEN_COMMAND')
    expect(text(404, '')).toBe('operation.error.notFound')
    expect(text(403, '')).toBe('operation.error.NO_EXECUTE')
    expect(text(500, 'boom')).toBe('operation.error.server {"status":500}')
    expect(operationErrorText(new Error('offline'), t, 'de')).toBe('operation.error.network')
    expect(operationError(httpError(409, { code: 'OPEN_COMMAND', command: { id: 5, status: 'PENDING' } }))?.command?.id).toBe(5)
    expect(operationError(new Error('x'))).toBeNull()
  })

  it('names the sources', () => {
    const te = (k: string) => ['operation.source.webWidget', 'operation.source.web'].includes(k)
    expect(sourceText('web-widget', t, te)).toBe('operation.source.webWidget')
    expect(sourceText('robot', t, te)).toBe('robot')
    expect(sourceText(null, t, te)).toBe('–')
  })
})

describe('Steuerungsprotokoll filters', () => {
  it('builds the query with keyset paging and the export path', () => {
    const f = { ...defaultLogFilter(100, Date.UTC(2026, 11, 31, 12)), point: 9001, status: 'FAILED' as const }
    const q = new URLSearchParams(operationLogQuery(f, 'de', 4711))
    expect(q.get('site')).toBe('100')
    expect(q.get('point')).toBe('9001')
    expect(q.get('status')).toBe('FAILED')
    expect(q.get('before')).toBe('4711')
    expect(q.get('from')).toMatch(/^2026-12-01T00:00:00[+-]\d\d:\d\d$/)
    expect(q.get('until')).toMatch(/^2026-12-31T23:59:59[+-]\d\d:\d\d$/)
    const all = new URLSearchParams(operationLogQuery({ site: 'all', point: null, from: '', until: '', status: '' }, 'en'))
    expect([...all.keys()]).toEqual(['lang'])
    expect(operationLogExportPath(f, 'xlsx', 'de')).toMatch(/^\/web\/operation\/log\?.*format=xlsx/)
    expect(operationLogExportPath(f, 'csv', 'de')).not.toContain('before=')
    expect(logPeriodCheck({ from: '2026-12-10', until: '2026-12-01' })).toBe('order')
    expect(logPeriodCheck({ from: '2026-13-10', until: '' })).toBe('invalid')
    expect(logPeriodCheck({ from: '', until: '' })).toBe('ok')
  })
})

describe('dashboard widget setting "Auf Anlage schreiben"', () => {
  it('stores the control point as widget key and keeps the other keys', () => {
    const widget: Record<string, unknown> = { uuid: 3, WidgetType: 'Toggle Switch', title: 'Lüftung', unknownKey: { a: 1 } }
    setControlPoint(widget, 9002)
    expect(widget.controlPoint).toBe(9002)
    expect(controlPointOf(widget)).toBe(9002)
    expect(JSON.parse(JSON.stringify(widget))).toEqual({ uuid: 3, WidgetType: 'Toggle Switch', title: 'Lüftung', unknownKey: { a: 1 }, controlPoint: 9002 })
    setControlPoint(widget, null)
    expect('controlPoint' in widget).toBe(false)
    expect(controlPointOf({ controlPoint: '42' })).toBe(42)
    expect(controlPointOf({ controlPoint: -1 })).toBeNull()
    expect(controlPointOf(null)).toBeNull()
  })

  it('finds the control points of a dashboard source and of a view configuration', () => {
    const source = { Widget: [{ uuid: 1, WidgetType: 'Value', controlPoint: 5 }, { uuid: 3, WidgetType: 'Toggle Switch', controlPoint: 9002 }, { uuid: 4, WidgetType: 'Slider' }, { uuid: 5, WidgetType: 'PlusMinus', controlPoint: 9001 }] }
    expect([...sourceControlPoints(source)]).toEqual([['3', 9002], ['5', 9001]])
    expect(sourceControlPoints(null).size).toBe(0)
    const config = { widgets: [{ uuid: '6', type: 'Value Editor', config: { controlPoint: 9001 } }, { uuid: '7', type: 'Gauge', config: { controlPoint: 1 } }] }
    expect([...configControlPoints(config as never)]).toEqual([['6', 9001]])
  })

  it('computes the value of a widget action from the point', () => {
    const point = pointListOf({ points: [rawPoint()] }).points[0]
    expect(widgetCommandValue('PlusMinus', point, { direction: 1 })).toBe(21)
    expect(widgetCommandValue('PlusMinus', point, { direction: -1 })).toBe(20)
    expect(widgetCommandValue('PlusMinus', { ...point, step: null }, { direction: 1, increment: 0.1 })).toBe(20.6)
    expect(widgetCommandValue('Slider', point, { value: 22 })).toBe(22)
    expect(widgetCommandValue('Value Editor', point, {})).toBeNull()
    const bool = { ...point, valueType: 'BOOLEAN' as const, actual: { value: 1, ts: 'x' } }
    expect(widgetCommandValue('Toggle Switch', bool, { toggle: true })).toBe(false)
    expect(widgetCommandValue('Toggle Switch', { ...bool, actual: null, setpoint: null }, { toggle: true })).toBe(true)
  })
})

describe('seventh area "Steuerung"', () => {
  const serverAreas = [
    { key: 'DATA', levels: ['NONE', 'VIEW', 'EDIT', 'DELETE'], presets: true },
    { key: 'OPERATION', levels: ['NONE', 'VIEW', 'OPERATE', 'EDIT', 'DELETE'], presets: false },
  ]

  it('has its own levels and is not covered by presets', () => {
    expect(AREA_KEYS).toHaveLength(7)
    expect(AREA_KEYS.at(-1)).toBe('OPERATION')
    expect(areaLevelsFor('OPERATION', serverAreas)).toEqual(['NONE', 'VIEW', 'OPERATE', 'EDIT', 'DELETE'])
    expect(areaLevelsFor('DATA', serverAreas)).toEqual(['NONE', 'VIEW', 'EDIT', 'DELETE'])
    /* without server information: OPERATE only in OPERATION */
    expect(areaLevelsFor('ISO')).toEqual(['NONE', 'VIEW', 'EDIT', 'DELETE'])
    expect(areaLevelsFor('OPERATION', [])).toContain('OPERATE')
    /* the server's list decides (NONE is always offered) */
    expect(areaLevelsFor('OPERATION', [{ key: 'OPERATION', levels: ['VIEW', 'OPERATE'] }])).toEqual(['NONE', 'VIEW', 'OPERATE'])
    expect(coveredByPresets('OPERATION', serverAreas)).toBe(false)
    expect(coveredByPresets('OPERATION')).toBe(false)
    expect(coveredByPresets('DATA')).toBe(true)
    expect(coveredByPresets('DATA', [{ key: 'DATA', presets: false }])).toBe(false)
    expect(presetAreaKeys()).toEqual(['ISO', 'OPERATIONS', 'DATA', 'ANALYSIS', 'CONFIG', 'FINANCE'])
  })

  it('reads OPERATE only in "Steuerung"', () => {
    expect(areaLevel('OPERATE', 'OPERATION')).toBe('OPERATE')
    expect(areaLevel('OPERATE', 'DATA')).toBe('NONE')
    expect(areaLevelsOf({ OPERATION: 'OPERATE', DATA: 'OPERATE', ISO: 'EDIT' })).toMatchObject({ OPERATION: 'OPERATE', DATA: 'NONE', ISO: 'EDIT' })
    const rows = matrixRows({ users: [{ id: 1, account: 'demo-verwalter', name: 'Demo', preset: null, manage: false, groups: [], areas: { OPERATION: { level: 'OPERATE', implied: false }, DATA: { level: 'OPERATE', implied: false } } }] }, 'de')
    expect(rows[0].cells.OPERATION.level).toBe('OPERATE')
    expect(rows[0].cells.DATA.level).toBe('NONE')
    expect(areaOfGroupName('Musterwerk – Steuerung')).toBe('OPERATION')
    expect(areaOfGroupName('Musterwerk - Operation')).toBe('OPERATION')
  })

  it('leaves "Steuerung" alone in presets and row shortcuts', () => {
    expect(allAreas('VIEW').OPERATION).toBe('NONE')
    expect(presetAreaState('EDIT').areas.OPERATION).toBe('NONE')
    const state = { manage: false, areas: { ...allAreas('NONE'), OPERATION: 'OPERATE' as const } }
    expect(withAllAreas(state, 'EDIT').areas).toMatchObject({ ISO: 'EDIT', FINANCE: 'EDIT', OPERATION: 'OPERATE' })
    expect(withAllAreas(state, 'NONE').areas.OPERATION).toBe('OPERATE')
    /* a site without areas: the presets prefill the table, a stored "Steuerung" level stays */
    const rows = areaRows({ groups: { VIEW: null, EDIT: null, MANAGE: null }, areas: serverAreas as never, users: [{ id: 5, account: 'demo-user', name: null, preset: 'EDIT', areas: {}, implied: [] }] }, true)
    expect(rows[0].wanted.areas.OPERATION).toBe('NONE')
    expect(rows[0].wanted.areas.DATA).toBe('EDIT')
    const assigned = changedAreaAssignments(rows)
    expect(assigned['5'].areas).not.toHaveProperty('OPERATION')
    /* granting "Steuern" on purpose is sent */
    rows[0].wanted = { ...rows[0].wanted, areas: { ...rows[0].wanted.areas, OPERATION: 'OPERATE' } }
    expect(changedAreaAssignments(rows)['5'].areas?.OPERATION).toBe('OPERATE')
  })
})

describe('menu and services', () => {
  const none = { appointments: 0, maintenance: 0, readings: 0, readingsReview: 0, actionPlans: 0, nonconformities: 0, legal: 0, meters: 0, basedata: 0, equipment: 0, notes: 0, alarms: 0, alarmsOpen: 0, reports: 0, contracts: 0, invoices: 0, costs: 0, certificates: 0 }

  it('places "Steuerung" right after "Alarme" in "Betrieb"', () => {
    const keys = (counts: Record<string, number>) => menuGroups({ ...none, ...counts } as never, true).find((g) => g.id === 'operations')!.modules.map((m) => m.key)
    expect(keys({ alarms: 1, notes: 2, readings: 1, operation: 2 })).toEqual(['readings', 'alarms', 'operation', 'notes', 'corrections'])
    expect(keys({ notes: 2, operation: 1 })).toEqual(['operation', 'notes', 'corrections'])
    expect(keys({ readings: 1, operation: 1 })).toEqual(['readings', 'operation', 'corrections'])
    expect(groupOfRoute('operation')).toBe('operations')
  })

  it('hides "Steuerung" without control points in the scope of the top bar', () => {
    const keys = (counts: Record<string, number>, shown: Record<string, number>) =>
      menuGroups({ ...none, ...counts } as never, true, { ...none, ...shown } as never).find((g) => g.id === 'operations')!.modules.map((m) => m.key)
    expect(keys({ notes: 2 }, { notes: 2 })).toEqual(['notes', 'corrections'])
    /* points at another site than the chosen one: hidden; at the chosen one: shown */
    expect(keys({ notes: 2, operation: 3 }, { notes: 1 })).toEqual(['notes', 'corrections'])
    expect(keys({ notes: 2, operation: 3 }, { notes: 1, operation: 1 })).toEqual(['operation', 'notes', 'corrections'])
    expect(groupPages({ ...none } as never).map((p) => p.key)).not.toContain('operation')
    expect(groupPages({ ...none, operation: 1 } as never).map((p) => p.key)).toContain('operation')
    expect(groupPages().map((p) => p.key)).toContain('operation')
    expect(moduleCounts({ modules: { operation: 4 } } as never).operation).toBe(4)
    expect(moduleCounts({ modules: {} } as never).operation).toBe(0)
  })

  it('shows the heartbeat of JENotifier instances', () => {
    const base = { id: 1, name: 'JENotifier', className: 'JENotifier' }
    expect(notifierInfo(base)).toBeNull()
    expect(notifierInfo({ ...base, notifier: null })?.state).toBe('unseen')
    expect(notifierInfo({ ...base, notifier: { lastSeen: '2026-12-31T09:00:00+01:00', reachable: true, default: true, host: 'pi-musterwerk', drivers: ['MQTT Broker', 7 as never], version: '3.1' } })).toEqual({
      state: 'reachable',
      lastSeen: '2026-12-31T09:00:00+01:00',
      host: 'pi-musterwerk',
      version: '3.1',
      drivers: ['MQTT Broker'],
      isDefault: true,
    })
    expect(notifierInfo({ ...base, notifier: { reachable: false } })?.state).toBe('unreachable')
  })
})
