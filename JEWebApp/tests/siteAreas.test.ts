/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it, vi } from 'vitest'
import { applyConversion, previewConversion, type PlanAction, type SiteSharing } from '../src/api/admin'
import { configures, readoutCounts, seesReadouts } from '../src/api/navigation'
import {
  groupedPlanLines,
  hasRefused,
  allAreas,
  areaCellChanged,
  areaLevel,
  areaLevelsOf,
  areaOfGroupName,
  areaRowChanged,
  areaRows,
  changedAreaAssignments,
  effectiveLevel,
  groupWithArea,
  impliedAreas,
  isImpliedOnly,
  planActionText,
  planLines,
  presetAreaState,
  withAllAreas,
  withAreaLevel,
} from '../src/admin/admin'
import { objectErrorText } from '../src/admin/objects'
import { areaErrorCode, writeErrorText } from '../src/edit/edit'
import { i18n } from '../src/i18n'
import { readoutsEntry } from '../src/nav/menu'
import { httpError } from './fixtures/edit'

/* Finer site roles (areas per site): helpers of the sharing table, plan texts, error codes, readouts; neutral data. */

const t = (key: string, v?: Record<string, unknown>) => `${key.split('.').pop()}:${JSON.stringify(v ?? {})}`
const real = (key: string, v?: Record<string, unknown>) => i18n.global.t(key, v ?? {})

function withLocale(locale: 'de' | 'en', test: () => void) {
  const before = i18n.global.locale.value
  i18n.global.locale.value = locale
  try {
    test()
  } finally {
    i18n.global.locale.value = before
  }
}

const sharing = (): SiteSharing => ({
  groups: { VIEW: { id: 42, name: 'Musterwerk – Ansehen' }, EDIT: null, MANAGE: null },
  usesAreas: true,
  areas: [{ key: 'DATA', name: 'Daten', group: { id: 60, name: 'Musterwerk – Daten' }, directories: [{ id: 70, name: 'Messwerte', className: 'Data Directory' }] }],
  access: { id: 61, name: 'Musterwerk – Zugang' },
  users: [
    { id: 5, account: 'demo-user', name: 'Demo User', preset: 'CUSTOM', areas: { ISO: 'NONE', OPERATIONS: 'EDIT', DATA: 'NONE', ANALYSIS: 'VIEW', CONFIG: 'NONE', FINANCE: 'NONE' }, implied: ['DATA'], manage: false },
    { id: 6, account: 'demo-admin', name: null, preset: 'MANAGE', areas: { ISO: 'EDIT', OPERATIONS: 'EDIT', DATA: 'DELETE', ANALYSIS: 'EDIT', CONFIG: 'EDIT', FINANCE: 'EDIT' }, implied: ['DATA'], manage: true },
  ],
})

describe('area levels', () => {
  it('reads levels and fills missing areas with NONE', () => {
    expect(areaLevel('EDIT')).toBe('EDIT')
    expect(areaLevel('MANAGE')).toBe('NONE')
    expect(areaLevel(null)).toBe('NONE')
    expect(areaLevelsOf({ DATA: 'VIEW', ISO: 'bogus' as never })).toEqual({ ...allAreas('NONE'), DATA: 'VIEW' })
    expect(areaLevelsOf(null)).toEqual(allAreas('NONE'))
  })

  it('maps presets as the conversion does', () => {
    expect(presetAreaState('VIEW')).toEqual({ manage: false, areas: allAreas('VIEW') })
    expect(presetAreaState('EDIT')).toEqual({ manage: false, areas: allAreas('EDIT') })
    expect(presetAreaState('MANAGE')).toEqual({ manage: true, areas: allAreas('EDIT') })
    expect(presetAreaState('CUSTOM')).toEqual({ manage: false, areas: allAreas('NONE') })
  })

  it('computes the implied view of "Daten" from "Auswertungen" and "Finanzen"', () => {
    const none = allAreas('NONE')
    expect(impliedAreas(none)).toEqual([])
    expect(impliedAreas({ ...none, ANALYSIS: 'VIEW' })).toEqual(['DATA'])
    expect(impliedAreas({ ...none, FINANCE: 'DELETE' })).toEqual(['DATA'])
    expect(impliedAreas({ ...none, CONFIG: 'EDIT' })).toEqual([])
    expect(effectiveLevel({ ...none, ANALYSIS: 'VIEW' }, 'DATA')).toBe('VIEW')
    expect(effectiveLevel({ ...none, ANALYSIS: 'VIEW', DATA: 'EDIT' }, 'DATA')).toBe('EDIT')
    expect(effectiveLevel(none, 'DATA')).toBe('NONE')
    expect(isImpliedOnly({ ...none, FINANCE: 'VIEW' }, 'DATA')).toBe(true)
    expect(isImpliedOnly({ ...none, FINANCE: 'VIEW', DATA: 'VIEW' }, 'DATA')).toBe(false)
    expect(isImpliedOnly({ ...none, FINANCE: 'VIEW' }, 'FINANCE')).toBe(false)
  })
})

describe('area rows and assignments', () => {
  it('builds the rows from the sharing answer', () => {
    const rows = areaRows(sharing())
    expect(rows).toHaveLength(2)
    expect(rows[0]).toMatchObject({ id: 5, account: 'demo-user', name: 'Demo User' })
    expect(rows[0].current).toEqual(rows[0].wanted)
    expect(rows[0].wanted.areas.OPERATIONS).toBe('EDIT')
    expect(rows[1].name).toBe('demo-admin')
    expect(rows[1].current.manage).toBe(true)
    expect(rows.some(areaRowChanged)).toBe(false)
    expect(changedAreaAssignments(rows)).toEqual({})
    expect(areaRows(null)).toEqual([])
  })

  it('prefills the wanted levels from the presets of a site without areas', () => {
    const s: SiteSharing = {
      groups: { VIEW: null, EDIT: null, MANAGE: null },
      users: [
        { id: 5, account: 'demo-user', name: null, preset: 'VIEW', areas: allAreas('NONE'), implied: [], manage: false },
        { id: 6, account: 'demo-admin', name: null, preset: 'MANAGE', areas: allAreas('NONE'), implied: [], manage: true },
        { id: 7, account: 'demo-old', name: null, preset: 'EDIT' },
      ],
    }
    const rows = areaRows(s, true)
    expect(rows[0].wanted).toEqual({ manage: false, areas: allAreas('VIEW') })
    expect(rows[1].wanted).toEqual({ manage: true, areas: allAreas('EDIT') })
    expect(rows[2].current).toEqual({ manage: false, areas: allAreas('NONE') })
    expect(rows[2].wanted.areas).toEqual(allAreas('EDIT'))
    /* tender point 14: "Bedienung" is not part of a preset, so it is not sent (unchanged NONE) */
    const { OPERATION: _v, ...view } = allAreas('VIEW')
    const { OPERATION: _e, ...edit } = allAreas('EDIT')
    expect(changedAreaAssignments(rows)).toEqual({ '5': { areas: view }, '6': { areas: edit }, '7': { areas: edit } })
  })

  it('sends only changed users and per user only the changed keys', () => {
    const rows = areaRows(sharing())
    rows[0].wanted = withAreaLevel(rows[0].wanted, 'ISO', 'VIEW')
    expect(areaCellChanged(rows[0], 'ISO')).toBe(true)
    expect(areaCellChanged(rows[0], 'DATA')).toBe(false)
    expect(changedAreaAssignments(rows)).toEqual({ '5': { areas: { ISO: 'VIEW' } } })
    rows[1].wanted = { ...rows[1].wanted, manage: false }
    expect(changedAreaAssignments(rows)).toEqual({ '5': { areas: { ISO: 'VIEW' } }, '6': { manage: false } })
    /* back to the stored level: unchanged again */
    rows[0].wanted = withAreaLevel(rows[0].wanted, 'ISO', 'NONE')
    expect(changedAreaAssignments(rows)).toEqual({ '6': { manage: false } })
  })

  it('applies the row shortcuts without touching "Verwalten"', () => {
    const state = { manage: true, areas: { ...allAreas('NONE'), DATA: 'DELETE' as const } }
    expect(withAllAreas(state, 'VIEW')).toEqual({ manage: true, areas: allAreas('VIEW') })
    expect(withAllAreas(state, 'EDIT').areas).toEqual(allAreas('EDIT'))
    expect(withAllAreas(state, 'NONE')).toEqual({ manage: true, areas: allAreas('NONE') })
    expect(state.areas.DATA).toBe('DELETE')
  })
})

describe('area group names ("Wer darf was?")', () => {
  it('finds the area of a group name in German and English', () => {
    expect(areaOfGroupName('Musterwerk – Daten')).toBe('DATA')
    expect(areaOfGroupName('Musterwerk - Data')).toBe('DATA')
    expect(areaOfGroupName('Musterwerk — Auswertungen')).toBe('ANALYSIS')
    expect(areaOfGroupName('Musterwerk – ISO 50001')).toBe('ISO')
    expect(areaOfGroupName('Musterwerk – Konfiguration')).toBe('CONFIG')
    expect(areaOfGroupName('Musterwerk – Finance')).toBe('FINANCE')
    expect(areaOfGroupName('Musterwerk – Betrieb')).toBe('OPERATIONS')
    expect(areaOfGroupName('Musterwerk – Zugang')).toBe('ACCESS')
    expect(areaOfGroupName('Musterwerk – Nord – Daten')).toBe('DATA')
    expect(areaOfGroupName('Musterwerk – Ansehen')).toBeNull()
    expect(areaOfGroupName('Datenpflege')).toBeNull()
    expect(areaOfGroupName('Musterwerk – Datenerfassung')).toBeNull()
    expect(areaOfGroupName(null)).toBeNull()
  })

  it('names the area next to the group', () => {
    expect(groupWithArea('Musterwerk – Ansehen', t)).toBe('Musterwerk – Ansehen')
    expect(groupWithArea('Musterwerk – Daten', t)).toBe('groupArea:{"group":"Musterwerk – Daten","area":"DATA:{}"}')
    withLocale('de', () => {
      expect(groupWithArea('Musterwerk – Data', real)).toBe('Musterwerk – Data (Bereich Daten)')
      expect(groupWithArea('Musterwerk – Zugang', real)).toBe('Musterwerk – Zugang (Zugang zum Standort)')
    })
    withLocale('en', () => {
      expect(groupWithArea('Musterwerk – Auswertungen', real)).toBe('Musterwerk – Auswertungen (area Analyses)')
    })
  })
})

describe('plan lines of the areas', () => {
  const user = { id: 5, name: 'demo-user' }
  const data = { id: 60, name: 'Musterwerk – Daten' }
  const access = { id: 61, name: 'Musterwerk – Zugang' }

  it('groups many owner changes of one group into one line and keeps the order', () => {
    const owners: PlanAction[] = Array.from({ length: 7 }, (_, i) => ({ type: 'ADD_RELATIONSHIP', category: 'AREA_OWNER', from: { id: 100 + i, name: 'Objekt ' + i }, to: data, relType: 100 }))
    const actions: PlanAction[] = [
      { type: 'CREATE_OBJECT', category: 'AREA_GROUP', name: 'Musterwerk – Daten', className: 'Group', parent: 'Gruppen' },
      owners[0],
      { type: 'ADD_RELATIONSHIP', category: 'AREA_MEMBERSHIP', from: user, to: data, relType: 101 },
      ...owners.slice(1),
      { type: 'ADD_RELATIONSHIP', category: 'AREA_MEMBERSHIP', from: user, to: data, relType: 102 },
      { type: 'ADD_RELATIONSHIP', category: 'AREA_OWNER', from: { id: 90, name: 'Allein' }, to: access, relType: 100 },
    ]
    const lines = groupedPlanLines(actions, t)
    expect(lines.map((l) => l.text)).toEqual([
      'createGroup:{"name":"Musterwerk – Daten","className":"Group","parent":"Gruppen"}',
      'addOwnerMany:{"group":"Musterwerk – Daten","count":7}',
      'addMember:{"user":"demo-user","group":"Musterwerk – Daten","rights":"READ:{}, WRITE:{}"}',
      'addOwner:{"object":"Allein","group":"Musterwerk – Zugang"}',
    ])
    expect(lines[1].items).toHaveLength(7)
    expect(lines[1].items![0]).toBe('addOwner:{"object":"Objekt 0","group":"Musterwerk – Daten"}')
    /* at most five stay single lines */
    expect(groupedPlanLines(owners.slice(0, 5), t).map((l) => l.items)).toEqual([undefined, undefined, undefined, undefined, undefined])
  })

  it('marks refused changes of the preview (joined memberships too)', () => {
    const actions: PlanAction[] = [
      { type: 'ADD_RELATIONSHIP', category: 'AREA_MEMBERSHIP', from: user, to: data, relType: 101, allowed: true },
      { type: 'ADD_RELATIONSHIP', category: 'AREA_MEMBERSHIP', from: user, to: data, relType: 102, allowed: false, reason: 'GRANT' },
      { type: 'ADD_RELATIONSHIP', category: 'ACCESS', from: user, to: access, relType: 101, allowed: true },
    ]
    const lines = groupedPlanLines(actions, t)
    expect(lines.map((l) => l.refused)).toEqual(['GRANT', undefined])
    expect(hasRefused(actions)).toBe(true)
    expect(hasRefused(actions.filter((a) => a.allowed))).toBe(false)
  })

  it('gives "Konfiguration" users the configuration pages by admin.objects', () => {
    expect(configures({ admin: { objects: true } })).toBe(true)
    expect(configures({ admin: { objects: false, readouts: true } })).toBe(false)
    expect(configures(null)).toBe(false)
  })

  it('joins area memberships and names implied, access and legacy changes', () => {
    const actions: PlanAction[] = [
      { type: 'CREATE_OBJECT', category: 'AREA_GROUP', name: 'Musterwerk – Daten', className: 'Group', parent: 'Gruppen' },
      { type: 'ADD_RELATIONSHIP', category: 'AREA_OWNER', from: { id: 70, name: 'Messwerte' }, to: data, relType: 100 },
      { type: 'ADD_RELATIONSHIP', category: 'AREA_MEMBERSHIP', from: user, to: data, relType: 101 },
      { type: 'ADD_RELATIONSHIP', category: 'AREA_MEMBERSHIP', from: user, to: data, relType: 102 },
      { type: 'ADD_RELATIONSHIP', category: 'AREA_IMPLIED', from: user, to: { id: 62, name: 'Musterwerk – Auswertungen' }, relType: 101 },
      { type: 'ADD_RELATIONSHIP', category: 'ACCESS', from: { id: 1, name: 'Musterwerk' }, to: access, relType: 100 },
      { type: 'ADD_RELATIONSHIP', category: 'ACCESS', from: user, to: access, relType: 101 },
      { type: 'REMOVE_RELATIONSHIP', category: 'LEGACY', from: user, to: { id: 42, name: 'Musterwerk – Ansehen' }, relType: 101 },
    ]
    const lines = planLines(actions, t)
    expect(lines.map((l) => l.text)).toEqual([
      'createGroup:{"name":"Musterwerk – Daten","className":"Group","parent":"Gruppen"}',
      'addOwner:{"object":"Messwerte","group":"Musterwerk – Daten"}',
      'addMember:{"user":"demo-user","group":"Musterwerk – Daten","rights":"READ:{}, WRITE:{}"}',
      'addImplied:{"user":"demo-user","group":"Musterwerk – Auswertungen","rights":"READ:{}"}',
      'addAccessOwner:{"object":"Musterwerk","group":"Musterwerk – Zugang"}',
      'addAccessMember:{"user":"demo-user","group":"Musterwerk – Zugang","rights":"READ:{}"}',
      'removeLegacy:{"user":"demo-user","group":"Musterwerk – Ansehen","rights":"READ:{}"}',
    ])
    expect(lines[6].type).toBe('REMOVE_RELATIONSHIP')
    expect(planActionText({ type: 'REMOVE_RELATIONSHIP', category: 'AREA_IMPLIED', from: user, to: data, relType: 101 }, t)).toBe(
      'removeImplied:{"user":"demo-user","group":"Musterwerk – Daten","rights":"READ:{}"}',
    )
  })

  it('has German and English texts', () => {
    const action: PlanAction = { type: 'REMOVE_RELATIONSHIP', category: 'LEGACY', from: user, to: { id: 42, name: 'Musterwerk – Ansehen' }, relType: 101 }
    withLocale('de', () => {
      expect(planActionText(action, real)).toBe('„demo-user“ verlässt „Musterwerk – Ansehen“ (Lesen) – ersetzt durch Bereiche')
      expect(real('admin.sharing.category.AREA_IMPLIED')).toBe('Mitgliedschaft (inbegriffen)')
      expect(real('admin.areaLevel.DELETE')).toBe('Bearbeiten inkl. Löschen')
      expect(real('admin.area.DATA')).toBe('Daten')
    })
    withLocale('en', () => {
      expect(planActionText(action, real)).toContain('replaced by areas')
      expect(real('admin.areaLevel.DELETE')).toBe('Edit incl. delete')
      expect(real('admin.area.ANALYSIS')).toBe('Analyses')
    })
  })
})

describe('conversion API', () => {
  it('posts the conversion preview and apply', async () => {
    const post = vi.fn(async () => ({ actions: [], warnings: [] }))
    await previewConversion({ post } as never, 1, true)
    expect(post).toHaveBeenCalledWith('/web/admin/sites/1/sharing/convert/preview', { includeSubtree: true })
    await applyConversion({ post } as never, 1, false)
    expect(post).toHaveBeenLastCalledWith('/web/admin/sites/1/sharing/convert/apply', { includeSubtree: false })
  })
})

describe('area rule errors', () => {
  const body = (code: string) => ({ code, message: 'Settings of data rows need the area Configuration' })

  it('reads the code of a 403 only', () => {
    expect(areaErrorCode(httpError(403, body('AREA_CONFIG')))).toBe('AREA_CONFIG')
    expect(areaErrorCode(httpError(403, { error: 'AREA_NOTES' }))).toBe('AREA_NOTES')
    expect(areaErrorCode(httpError(400, body('AREA_CONFIG')))).toBeNull()
    expect(areaErrorCode(httpError(403, body('RIGHTS')))).toBeNull()
    expect(areaErrorCode(httpError(403, 'AREA_CONFIG'))).toBeNull()
    expect(areaErrorCode(new Error('x'))).toBeNull()
  })

  it('translates the codes instead of the English message', () => {
    expect(writeErrorText(httpError(403, body('AREA_DIRECTORY')), t)).toBe('AREA_DIRECTORY:{}')
    expect(objectErrorText(httpError(403, body('AREA_CONFIG')), t)).toBe('AREA_CONFIG:{}')
    withLocale('de', () => {
      expect(writeErrorText(httpError(403, body('AREA_CONFIG')), real)).toBe('Einstellungen von Datenreihen ändern dürfen nur Benutzer mit „Konfiguration“ ab „Bearbeiten“.')
      expect(writeErrorText(httpError(403, body('AREA_NOTES')), real)).toContain('„Betrieb“')
      expect(objectErrorText(httpError(403, body('AREA_DIRECTORY')), real)).toBe('Den obersten Ordner eines Bereichs kann nur ein Sys Admin löschen oder verschieben.')
    })
    withLocale('en', () => {
      expect(writeErrorText(httpError(403, body('AREA_NOTES')), real)).toBe('Only users with "Operations" at "Edit" or higher may add or change notes.')
    })
    /* other 403 answers as before */
    expect(writeErrorText(httpError(403, 'Kein Schreibrecht'), t)).toBe('forbidden:{} (Kein Schreibrecht)')
  })
})

describe('readouts in the navigation', () => {
  const nav = {
    admin: { readouts: true },
    modules: { readouts: 12, readoutsOpen: 3 },
    modulesBySite: { '1': { readouts: 8, readoutsOpen: 2 }, '2': { readouts: 4, readoutsOpen: 1 }, none: { readouts: 1 } },
  }

  it('reads the flag and the counts (all sites or added up per site)', () => {
    expect(seesReadouts(nav)).toBe(true)
    expect(seesReadouts({ admin: { readouts: false } })).toBe(false)
    expect(seesReadouts(null)).toBe(false)
    expect(readoutCounts(nav)).toEqual({ total: 12, open: 3 })
    expect(readoutCounts(nav, (id) => id === 2)).toEqual({ total: 4, open: 1 })
    expect(readoutCounts(nav, () => true)).toEqual({ total: 12, open: 3 })
    expect(readoutCounts({ modules: { readouts: 2 } }, () => true)).toEqual({ total: 2, open: 0 })
    expect(readoutCounts(null)).toEqual({ total: 0, open: 0 })
  })

  it('gives readout-only users an own entry, others the badge in "Verwaltung"', () => {
    expect(readoutsEntry(false, true, 3)).toBeNull()
    expect(readoutsEntry(true, false, 3)).toEqual({ route: 'adminDataSources', open: 3, standalone: true })
    expect(readoutsEntry(true, true, 0)).toEqual({ route: 'adminDataSources', open: 0, standalone: false })
    expect(readoutsEntry(true, true, -1)?.open).toBe(0)
  })
})
