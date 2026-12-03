/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import { HttpError } from '../src/api/http'
import type { Service } from '../src/api/services'
import {
  bytesText,
  cycleInput,
  cycleParts,
  diskRows,
  durationText,
  healthOf,
  isConflict,
  MAX_CYCLE_MS,
  MIN_CYCLE_MS,
  serviceBadge,
  serviceErrorText,
  servicesOf,
  tileCounts,
} from '../src/admin/services'
import { i18n } from '../src/i18n'

/* E10.5 pure helpers of the services page; neutral data. */

const t = (key: string, values?: Record<string, unknown>, plural?: number) =>
  plural == null ? i18n.global.t(key, values ?? {}) : i18n.global.t(key, values ?? {}, plural)

function service(over: Partial<Service> = {}): Service {
  return { id: 1, name: 'Dienst A', className: 'JECalc', enabled: true, cycleMs: 900_000, state: 'RUNNING', ...over }
}

describe('service state', () => {
  it('maps the state to a badge', () => {
    expect(serviceBadge(service())).toEqual({ key: 'running', cls: 'is-done', problem: false })
    expect(serviceBadge(service({ state: 'IDLE' }))).toEqual({ key: 'idle', cls: 'is-idle', problem: false })
    expect(serviceBadge(service({ state: 'STOPPED' }))).toEqual({ key: 'stopped', cls: 'is-overdue', problem: true })
    expect(serviceBadge(service({ state: 'SILENT' }))).toEqual({ key: 'silent', cls: 'is-overdue', problem: true })
    expect(serviceBadge(service({ state: null })).key).toBe('none')
    expect(serviceBadge(service({ state: 'running' })).key).toBe('running')
  })

  it('never counts a disabled service as a problem', () => {
    expect(serviceBadge(service({ state: 'STOPPED', enabled: false }))).toEqual({ key: 'stopped', cls: 'is-unknown', problem: false })
    expect(serviceBadge(service({ state: 'SILENT', enabled: false })).problem).toBe(false)
    expect(serviceBadge(service({ state: 'UNUSED' }))).toEqual({ key: 'unused', cls: 'is-unknown', problem: false })
  })

  it('has German and English labels', () => {
    i18n.global.locale.value = 'de'
    expect(t('services.state.silent')).toBe('keine Meldung')
    expect(t('services.state.unused')).toBe('nicht verwendet')
    expect(t('services.state.idle')).toBe('wartet')
    i18n.global.locale.value = 'en'
    expect(t('services.state.running')).toBe('running')
    i18n.global.locale.value = 'de'
  })
})

describe('answers', () => {
  it('reads the services answer', () => {
    const a = servicesOf({ services: [service(), { name: 'kaputt' }], canWrite: true, disk: [{ mount: '/', totalBytes: 100, freeBytes: 50 }, { name: 'x' }] })
    expect(a.services.map((s) => s.id)).toEqual([1])
    expect(a.canWrite).toBe(true)
    expect(a.disk).toHaveLength(1)
    expect(servicesOf({ services: [], canWrite: false })).toEqual({ services: [], canWrite: false, disk: null })
    expect(servicesOf(null)).toEqual({ services: [], canWrite: false, disk: null })
  })

  it('fills missing health lists', () => {
    const h = healthOf({ checkedAt: '2026-12-01T10:00:00Z', sources: { total: 250, items: [{ id: 5, name: 'Quelle A' }] } })
    expect(h.checkedAt).toBe('2026-12-01T10:00:00Z')
    expect(h.sources.total).toBe(250)
    expect(h.cleanData).toEqual({ total: 0, items: [] })
    expect(h.reports).toEqual({ total: 0, items: [] })
    expect(healthOf({ calculations: { items: [{ id: 1, name: 'B' }, { id: 2, name: 'C' }] } }).calculations.total).toBe(2)
  })
})

describe('tiles', () => {
  it('counts problems', () => {
    const services = [service(), service({ id: 2, state: 'SILENT' }), service({ id: 3, state: 'STOPPED', enabled: false }), service({ id: 4, state: 'STOPPED' })]
    const health = healthOf({
      sources: {
        total: 3,
        items: [
          { id: 10, name: 'Quelle A', state: 'ERROR', overdueChannels: 0 },
          { id: 11, name: 'Quelle B', state: 'OK', overdueChannels: 2 },
          { id: 12, name: 'Quelle C', state: 'ERROR', overdueChannels: 1 },
        ],
      },
      cleanData: { total: 4, items: [] },
      calculations: { total: 1, items: [] },
      reports: { total: 0, items: [] },
    })
    expect(tileCounts(services, health)).toEqual({
      services: { total: 4, problems: 2 },
      sources: { total: 3, errors: 2, overdue: 2 },
      cleanData: 4,
      calculations: 1,
      reports: 0,
    })
    expect(tileCounts([], null)).toEqual({ services: { total: 0, problems: 0 }, sources: { total: 0, errors: 0, overdue: 0 }, cleanData: 0, calculations: 0, reports: 0 })
  })
})

describe('cycle dialog', () => {
  it('splits a cycle into number and unit', () => {
    expect(cycleParts(900_000)).toEqual({ value: '15', unit: 'min' })
    expect(cycleParts(3_600_000)).toEqual({ value: '1', unit: 'h' })
    expect(cycleParts(7 * 86_400_000)).toEqual({ value: '168', unit: 'h' })
    expect(cycleParts(30_000)).toEqual({ value: '30', unit: 's' })
    expect(cycleParts(90_000)).toEqual({ value: '90', unit: 's' })
    expect(cycleParts(1500)).toEqual({ value: '1.5', unit: 's' })
    expect(cycleParts(null)).toEqual({ value: '', unit: 'min' })
  })

  it('converts and validates the input', () => {
    expect(cycleInput('15', 'min')).toEqual({ ms: 900_000 })
    expect(cycleInput(' 2 ', 'h')).toEqual({ ms: 7_200_000 })
    expect(cycleInput('10', 's')).toEqual({ ms: MIN_CYCLE_MS })
    expect(cycleInput('168', 'h')).toEqual({ ms: MAX_CYCLE_MS })
    expect(cycleInput('1,5', 'min')).toEqual({ ms: 90_000 })
    expect(cycleInput('9', 's')).toEqual({ problem: 'services.cycleDialog.problem.range' })
    expect(cycleInput('169', 'h')).toEqual({ problem: 'services.cycleDialog.problem.range' })
    expect(cycleInput('', 'min')).toEqual({ problem: 'services.cycleDialog.problem.number' })
    expect(cycleInput('-5', 'min')).toEqual({ problem: 'services.cycleDialog.problem.number' })
    expect(cycleInput('0', 'min')).toEqual({ problem: 'services.cycleDialog.problem.number' })
    expect(cycleInput('abc', 's')).toEqual({ problem: 'services.cycleDialog.problem.number' })
  })
})

describe('texts', () => {
  it('formats a lag', () => {
    i18n.global.locale.value = 'de'
    expect(durationText(45 * 60_000, t)).toBe('45 Minuten')
    expect(durationText(60_000, t)).toBe('1 Minute')
    expect(durationText(3 * 3_600_000, t)).toBe('3 Stunden')
    expect(durationText(3 * 86_400_000, t)).toBe('3 Tage')
    expect(durationText(null, t)).toBe('–')
  })

  it('computes the disk rows', () => {
    const rows = diskRows([
      { name: 'data', mount: '/data', totalBytes: 1000, freeBytes: 50 },
      { mount: '/', totalBytes: 1000, freeBytes: 500 },
      { mount: '/leer', totalBytes: 0, freeBytes: 0 },
    ])
    expect(rows[0]).toMatchObject({ mount: '/data', freePct: 5, low: true })
    expect(rows[1]).toMatchObject({ name: '', freePct: 50, low: false })
    expect(rows[2]).toMatchObject({ freePct: 0, low: true })
    expect(diskRows(null)).toEqual([])
  })

  it('formats bytes', () => {
    expect(bytesText(512, 'de')).toBe('512 B')
    expect(bytesText(1536, 'de')).toBe('1,5 KB')
    expect(bytesText(500 * 1024 ** 3, 'en')).toBe('500 GB')
    expect(bytesText(null, 'de')).toBe('–')
  })

  it('names the errors', () => {
    i18n.global.locale.value = 'de'
    expect(serviceErrorText(new HttpError(400, JSON.stringify({ code: 'BAD_CYCLE' })), t)).toContain('10 Sekunden')
    const conflict = new HttpError(409, '')
    expect(isConflict(conflict)).toBe(true)
    expect(serviceErrorText(conflict, t)).toContain('neu geladen')
    expect(isConflict(new HttpError(400, ''))).toBe(false)
  })
})
