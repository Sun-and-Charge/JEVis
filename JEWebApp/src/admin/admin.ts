/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { HttpError } from '../api/http'
import type { AdminRef, AdminScope, AdminSite, AdminUser, AreaAssignment, AreaKey, AreaLevel, EffectiveRights, Membership, PlanAction, Preset, Right, SiteSharing, Version } from '../api/admin'
import { matchesTerms, searchTerms } from '../modules/search'
import { compareNames } from '../nav/order'
import { passwordProblem } from '../passwordRules'

/*
 * Pure helpers of the administration pages (E10.1): rights and presets, membership changes, the user form and its
 * checks, the site sharing assignments and the error codes of the server.
 */

/** All rights in display order (LESEN, SCHREIBEN, AUSFÜHREN, ERSTELLEN, LÖSCHEN). */
export const RIGHTS: readonly Right[] = ['READ', 'WRITE', 'EXECUTE', 'CREATE', 'DELETE']
export const PRESETS: readonly Preset[] = ['VIEW', 'EDIT', 'MANAGE']

const PRESET_RIGHTS: Record<Preset, readonly Right[]> = {
  VIEW: ['READ'],
  EDIT: ['READ', 'WRITE', 'EXECUTE', 'CREATE'],
  MANAGE: RIGHTS,
}

/** The known rights of a list, without duplicates, in display order. */
export function normalizeRights(rights: readonly unknown[] | null | undefined): Right[] {
  const set = new Set((rights ?? []).filter((r): r is Right => typeof r === 'string' && (RIGHTS as readonly string[]).includes(r)))
  return RIGHTS.filter((r) => set.has(r))
}

export function presetRights(preset: Preset): Right[] {
  return [...PRESET_RIGHTS[preset]]
}

/** The preset with exactly these rights, null for none, 'CUSTOM' for another combination. */
export function presetOfRights(rights: readonly Right[]): Preset | null | 'CUSTOM' {
  const norm = normalizeRights(rights)
  if (!norm.length) return null
  for (const p of PRESETS) {
    const want = PRESET_RIGHTS[p]
    if (want.length === norm.length && want.every((r) => norm.includes(r))) return p
  }
  return 'CUSTOM'
}

/** Rights with one right switched on or off. */
export function toggleRight(rights: readonly Right[], right: Right, on: boolean): Right[] {
  const set = new Set(normalizeRights(rights))
  if (on) set.add(right)
  else set.delete(right)
  return RIGHTS.filter((r) => set.has(r))
}

export function sameRights(a: readonly Right[], b: readonly Right[]): boolean {
  const x = normalizeRights(a)
  const y = normalizeRights(b)
  return x.length === y.length && x.every((r, i) => r === y[i])
}

/** Name of a reference that the server sends as object, plain name or id. */
export function refName(ref: AdminRef | string | number | null | undefined): string {
  if (ref == null) return ''
  if (typeof ref === 'string') return ref
  if (typeof ref === 'number') return String(ref)
  return ref.name ?? String(ref.id)
}

/** Id of a reference that the server sends as object or id; null for names and nothing. */
export function refId(ref: AdminRef | string | number | null | undefined): number | null {
  if (typeof ref === 'number') return ref
  if (ref && typeof ref === 'object' && typeof ref.id === 'number') return ref.id
  return null
}

/** Display name of a user: "Vorname Nachname", else the account. */
export function userName(u: Pick<AdminUser, 'account' | 'firstName' | 'lastName'>): string {
  const full = [u.firstName, u.lastName].filter((s) => s && s.trim()).join(' ').trim()
  return full || u.account
}

/* ---------- memberships ---------- */

export interface MembershipDiff {
  added: Membership[]
  removed: Membership[]
  changed: { id: number; before: Right[]; after: Right[] }[]
}

/** The memberships that `after` adds, removes or changes against `before` (a membership without rights is none). */
export function membershipDiff(before: readonly Membership[], after: readonly Membership[]): MembershipDiff {
  const b = new Map(before.filter((m) => normalizeRights(m.rights).length).map((m) => [m.id, normalizeRights(m.rights)]))
  const a = new Map(after.filter((m) => normalizeRights(m.rights).length).map((m) => [m.id, normalizeRights(m.rights)]))
  const diff: MembershipDiff = { added: [], removed: [], changed: [] }
  for (const [id, rights] of a) {
    const old = b.get(id)
    if (!old) diff.added.push({ id, rights })
    else if (!sameRights(old, rights)) diff.changed.push({ id, before: old, after: rights })
  }
  for (const [id, rights] of b) if (!a.has(id)) diff.removed.push({ id, rights })
  return diff
}

export function isEmptyDiff(d: MembershipDiff): boolean {
  return !d.added.length && !d.removed.length && !d.changed.length
}

/** The memberships to send: only those with rights, rights normalized. */
export function membershipsToSend(list: readonly Membership[]): Membership[] {
  return list.map((m) => ({ id: m.id, rights: normalizeRights(m.rights) })).filter((m) => m.rights.length)
}

/* ---------- users ---------- */

export interface UserForm {
  directory: number | null
  account: string
  firstName: string
  lastName: string
  email: string
  enabled: boolean
  sysAdmin: boolean
  password: string
  repeat: string
}

export function emptyUserForm(directory: number | null = null): UserForm {
  return { directory, account: '', firstName: '', lastName: '', email: '', enabled: true, sysAdmin: false, password: '', repeat: '' }
}

export function userFormOf(u: AdminUser): UserForm {
  return {
    directory: u.directory?.id ?? null,
    account: u.account,
    firstName: u.firstName ?? '',
    lastName: u.lastName ?? '',
    email: u.email ?? '',
    enabled: u.enabled,
    sysAdmin: u.sysAdmin,
    password: '',
    repeat: '',
  }
}

/** Same data (the password fields are not compared: they are a separate action). */
export function sameUserForm(a: UserForm, b: UserForm): boolean {
  return (
    a.directory === b.directory &&
    a.account.trim() === b.account.trim() &&
    a.firstName.trim() === b.firstName.trim() &&
    a.lastName.trim() === b.lastName.trim() &&
    a.email.trim() === b.email.trim() &&
    a.enabled === b.enabled &&
    a.sysAdmin === b.sysAdmin
  )
}

export interface FormProblem {
  field: string
  /** i18n key */
  key: string
}

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
const ACCOUNT = /^[^\s/\\]+$/

/** Checks of the user data; `isNew` also checks directory, account and the initial password. */
export function userFormProblems(form: UserForm, isNew: boolean): FormProblem[] {
  const problems: FormProblem[] = []
  if (isNew) {
    if (form.directory == null) problems.push({ field: 'directory', key: 'admin.problem.directory' })
    const account = form.account.trim()
    if (!account) problems.push({ field: 'account', key: 'admin.problem.account' })
    else if (!ACCOUNT.test(account)) problems.push({ field: 'account', key: 'admin.problem.accountChars' })
  }
  const email = form.email.trim()
  if (email && !EMAIL.test(email)) problems.push({ field: 'email', key: 'admin.problem.email' })
  if (isNew) {
    const p = passwordProblem(form.password, form.repeat)
    if (p) problems.push({ field: p === 'password.mismatch' ? 'repeat' : 'password', key: p })
  }
  return problems
}

/** Problem of the "Passwort setzen" sub-form (i18n key) or null. */
export function newPasswordProblem(password: string, repeat: string): string | null {
  return passwordProblem(password, repeat)
}

/** Users matching all search words (account, names, e-mail, groups). */
export function filterUsers(users: readonly AdminUser[], text: string, locale: string): AdminUser[] {
  const terms = searchTerms(text, locale)
  if (!terms.length) return [...users]
  return users.filter((u) => matchesTerms(terms, [u.account, u.firstName, u.lastName, u.email, ...u.groups.map((g) => g.name)], locale))
}

export function sortByName<T>(list: readonly T[], name: (x: T) => string, locale: string): T[] {
  return [...list].sort((a, b) => compareNames(name(a), name(b), locale))
}

/* ---------- scope ---------- */

/** The administration is offered to Sys Admins and to managers of at least one site. */
export function canAdminister(scope: AdminScope | null | undefined): boolean {
  return !!scope && (scope.sysAdmin === true || (scope.sites ?? []).some((s) => s.canManage))
}

/** Sites with a writable user directory (target of "Neuer Benutzer"). */
export function userDirectories(scope: AdminScope | null | undefined): { site: AdminSite; directory: number; name: string }[] {
  return (scope?.sites ?? [])
    .map((site) => ({ site, directory: refId(site.userDirectory), name: refName(site.userDirectory) }))
    .filter((d): d is { site: AdminSite; directory: number; name: string } => d.directory != null)
}

/** Sites with a writable group directory (target of "Neue Gruppe"). */
export function groupDirectories(scope: AdminScope | null | undefined): { site: AdminSite; directory: number; name: string }[] {
  return (scope?.sites ?? [])
    .map((site) => ({ site, directory: refId(site.groupDirectory), name: refName(site.groupDirectory) }))
    .filter((d): d is { site: AdminSite; directory: number; name: string } => d.directory != null)
}

/* ---------- site sharing ---------- */

export type PresetChoice = Preset | null

export interface SharingRow {
  id: number
  account: string
  name: string
  /** the access the user has now (via the sharing groups) */
  current: PresetChoice
  /** the wanted access */
  wanted: PresetChoice
}

export function presetChoice(value: unknown): PresetChoice {
  return value === 'VIEW' || value === 'EDIT' || value === 'MANAGE' ? value : null
}

export function sharingRows(sharing: SiteSharing | null | undefined): SharingRow[] {
  return (sharing?.users ?? []).map((u) => {
    const current = presetChoice(u.preset)
    return { id: u.id, account: u.account, name: u.name || u.account, current, wanted: current }
  })
}

/** The changed users as assignments of the request (null removes the access). */
export function changedAssignments(rows: readonly SharingRow[]): Record<string, PresetChoice> {
  const out: Record<string, PresetChoice> = {}
  for (const r of rows) if (r.wanted !== r.current) out[String(r.id)] = r.wanted
  return out
}

/* ---------- site sharing with areas (finer site roles) ---------- */

/** The seven areas in table order (tender point 14: "Steuerung" last). */
export const AREA_KEYS: readonly AreaKey[] = ['ISO', 'OPERATIONS', 'DATA', 'ANALYSIS', 'CONFIG', 'FINANCE', 'OPERATION']
/** The levels in ascending order (OPERATE = read + execute, only in OPERATION). */
export const AREA_LEVELS: readonly AreaLevel[] = ['NONE', 'VIEW', 'OPERATE', 'EDIT', 'DELETE']

/** Areas whose level ≥ VIEW implies VIEW in the key area ("Auswertungen" and "Finanzen" read "Daten"). */
export const AREA_IMPLIED_BY: Readonly<Partial<Record<AreaKey, readonly AreaKey[]>>> = { DATA: ['ANALYSIS', 'FINANCE'] }

/** What the server says about an area (GET sharing / rights-matrix `areas`): its levels and whether presets set it. */
export interface AreaInfo {
  key: AreaKey | string
  levels?: readonly string[] | null
  presets?: boolean | null
}

/** The levels of an area without server information: OPERATE only in "Steuerung". */
export function defaultAreaLevels(key: AreaKey): readonly AreaLevel[] {
  return key === 'OPERATION' ? AREA_LEVELS : AREA_LEVELS.filter((l) => l !== 'OPERATE')
}

/** The selectable levels of an area: the server's `levels` (known ones, NONE always first), else the defaults. */
export function areaLevelsFor(key: AreaKey, areas?: readonly AreaInfo[] | null): readonly AreaLevel[] {
  const info = areas?.find((a) => a.key === key)
  const given = Array.isArray(info?.levels) ? AREA_LEVELS.filter((l) => info!.levels!.includes(l)) : []
  if (!given.length) return defaultAreaLevels(key)
  return given.includes('NONE') ? given : ['NONE', ...given]
}

/** Whether the presets and the row shortcuts set the area (server `presets`, default: all but "Steuerung"). */
export function coveredByPresets(key: AreaKey, areas?: readonly AreaInfo[] | null): boolean {
  const info = areas?.find((a) => a.key === key)
  return typeof info?.presets === 'boolean' ? info.presets : key !== 'OPERATION'
}

/** The areas the presets and row shortcuts set. */
export function presetAreaKeys(areas?: readonly AreaInfo[] | null): AreaKey[] {
  return AREA_KEYS.filter((k) => coveredByPresets(k, areas))
}

export type AreaLevels = Record<AreaKey, AreaLevel>

export interface AreaState {
  manage: boolean
  areas: AreaLevels
}

export interface AreaRow {
  id: number
  account: string
  name: string
  /** the state stored now */
  current: AreaState
  /** the wanted state (table) */
  wanted: AreaState
}

/** A level of a server answer; unknown values and levels the area does not offer (OPERATE outside "Steuerung") = NONE. */
export function areaLevel(value: unknown, key?: AreaKey): AreaLevel {
  if (typeof value !== 'string' || !(AREA_LEVELS as readonly string[]).includes(value)) return 'NONE'
  const level = value as AreaLevel
  return key && !defaultAreaLevels(key).includes(level) ? 'NONE' : level
}

/** The preset areas at one level, the others (presets: false, "Steuerung") NONE. */
export function allAreas(level: AreaLevel, presetKeys: readonly AreaKey[] = presetAreaKeys()): AreaLevels {
  return Object.fromEntries(AREA_KEYS.map((k) => [k, presetKeys.includes(k) ? level : 'NONE'])) as AreaLevels
}

/** The seven explicit levels of a server answer (missing or unknown = NONE). */
export function areaLevelsOf(value: Partial<Record<AreaKey, unknown>> | null | undefined): AreaLevels {
  return Object.fromEntries(AREA_KEYS.map((k) => [k, areaLevel(value?.[k], k)])) as AreaLevels
}

/** The area state an old preset stands for (the conversion): VIEW/EDIT → all areas, MANAGE → manage + all EDIT. */
export function presetAreaState(preset: unknown, presetKeys: readonly AreaKey[] = presetAreaKeys()): AreaState {
  if (preset === 'MANAGE') return { manage: true, areas: allAreas('EDIT', presetKeys) }
  if (preset === 'EDIT') return { manage: false, areas: allAreas('EDIT', presetKeys) }
  if (preset === 'VIEW') return { manage: false, areas: allAreas('VIEW', presetKeys) }
  return { manage: false, areas: allAreas('NONE', presetKeys) }
}

/**
 * The rows of the area table. `fromPresets` (a site without areas switched to the area table): the wanted state is
 * that of the user's preset, as the conversion would set it, so that only real changes are left to choose.
 */
export function areaRows(sharing: SiteSharing | null | undefined, fromPresets = false): AreaRow[] {
  return (sharing?.users ?? []).map((u) => {
    const current: AreaState = { manage: u.manage === true, areas: areaLevelsOf(u.areas) }
    const presetKeys = presetAreaKeys(sharing?.areas)
    const preset = fromPresets && !AREA_KEYS.some((k) => current.areas[k] !== 'NONE') ? presetAreaState(u.preset, presetKeys) : null
    /* areas the presets do not cover ("Steuerung") keep their stored level */
    const fromPreset = preset ? (Object.fromEntries(AREA_KEYS.map((k) => [k, presetKeys.includes(k) ? preset.areas[k] : current.areas[k]])) as AreaLevels) : null
    const wanted: AreaState = preset && fromPreset ? { manage: current.manage || preset.manage, areas: fromPreset } : { manage: current.manage, areas: { ...current.areas } }
    return { id: u.id, account: u.account, name: u.name || u.account, current, wanted }
  })
}

/** The areas whose VIEW another area implies at these levels (computed, so it follows the table while editing). */
export function impliedAreas(levels: AreaLevels): AreaKey[] {
  return AREA_KEYS.filter((k) => (AREA_IMPLIED_BY[k] ?? []).some((by) => levels[by] !== 'NONE'))
}

/** The effective level: the higher of the explicit and the implied one. */
export function effectiveLevel(levels: AreaLevels, key: AreaKey): AreaLevel {
  const explicit = levels[key]
  return explicit === 'NONE' && impliedAreas(levels).includes(key) ? 'VIEW' : explicit
}

/** The cell shows "inbegriffen": no explicit level, but another area implies VIEW. */
export function isImpliedOnly(levels: AreaLevels, key: AreaKey): boolean {
  return levels[key] === 'NONE' && impliedAreas(levels).includes(key)
}

export function areaCellChanged(row: AreaRow, key: AreaKey): boolean {
  return row.current.areas[key] !== row.wanted.areas[key]
}

export function areaRowChanged(row: AreaRow): boolean {
  return row.current.manage !== row.wanted.manage || AREA_KEYS.some((k) => areaCellChanged(row, k))
}

/**
 * Row shortcuts: "Alle ansehen" (VIEW), "Alle bearbeiten" (EDIT), "Keine" (NONE) for the preset areas; "Verwalten" and
 * the areas without presets ("Steuerung", granted on purpose only) stay as they are.
 */
export function withAllAreas(state: AreaState, level: AreaLevel, presetKeys: readonly AreaKey[] = presetAreaKeys()): AreaState {
  const areas = { ...state.areas }
  for (const k of presetKeys) areas[k] = level
  return { manage: state.manage, areas }
}

export function withAreaLevel(state: AreaState, key: AreaKey, level: AreaLevel): AreaState {
  return { manage: state.manage, areas: { ...state.areas, [key]: level } }
}

/**
 * The changed users in the area form of the request: per user only the changed areas and `manage` only when it
 * changed (missing keys = unchanged on the server).
 */
export function changedAreaAssignments(rows: readonly AreaRow[]): Record<string, AreaAssignment> {
  const out: Record<string, AreaAssignment> = {}
  for (const r of rows) {
    const a: AreaAssignment = {}
    if (r.wanted.manage !== r.current.manage) a.manage = r.wanted.manage
    const areas: Partial<AreaLevels> = {}
    for (const k of AREA_KEYS) if (areaCellChanged(r, k)) areas[k] = r.wanted.areas[k]
    if (Object.keys(areas).length) a.areas = areas
    if (a.manage !== undefined || a.areas) out[String(r.id)] = a
  }
  return out
}

/** The area of a group name "<site> – <Bereich>" (German or English, also with "-" or "—"), "ACCESS" for "– Zugang". */
export function areaOfGroupName(name: string | null | undefined): AreaKey | 'ACCESS' | null {
  if (!name) return null
  const m = /^.*\s[–—-]\s+(.+?)\s*$/.exec(name)
  if (!m) return null
  const word = m[1].toLocaleLowerCase('de')
  for (const [key, names] of Object.entries(AREA_GROUP_WORDS)) if (names.includes(word)) return key as AreaKey | 'ACCESS'
  return null
}

const AREA_GROUP_WORDS: Record<AreaKey | 'ACCESS', readonly string[]> = {
  ISO: ['iso 50001'],
  OPERATIONS: ['betrieb', 'operations'],
  DATA: ['daten', 'data'],
  ANALYSIS: ['auswertungen', 'analyses'],
  CONFIG: ['konfiguration', 'configuration'],
  FINANCE: ['finanzen', 'finance'],
  OPERATION: ['steuerung', 'operation'],
  ACCESS: ['zugang', 'access'],
}

/** A group name with the area it stands for ("Musterwerk – Daten (Bereich Daten)"); other groups unchanged. */
export function groupWithArea(name: string, t: (key: string, values?: Record<string, unknown>) => string): string {
  const area = areaOfGroupName(name)
  if (!area) return name
  return t(area === 'ACCESS' ? 'admin.area.groupAccess' : 'admin.area.groupArea', { group: name, area: area === 'ACCESS' ? '' : t('admin.area.' + area) })
}

/** Text of a planned change: the server's text, else composed from the action. */
const MEMBER_RIGHTS: Record<number, Right> = { 101: 'READ', 102: 'WRITE', 103: 'EXECUTE', 104: 'CREATE', 105: 'DELETE' }

/**
 * Readable sentence of a planned change, built from its structured fields (the server's {@code text} is technical and
 * only used when the fields are missing). Memberships name the right ({@code relType} 101–105).
 */
export function planActionText(a: PlanAction, t: (key: string, values?: Record<string, unknown>) => string): string {
  return planText(a, t, a.relType != null && MEMBER_RIGHTS[a.relType] ? [MEMBER_RIGHTS[a.relType]] : [])
}

function planText(a: PlanAction, t: (key: string, values?: Record<string, unknown>) => string, rights: Right[]): string {
  const from = refName(a.from)
  const to = refName(a.to)
  switch (a.type) {
    case 'CREATE_OBJECT': {
      if (!a.name) break
      const values = { name: a.name, className: a.className ?? '', parent: refName(a.parent) }
      if (a.category === 'GROUP' || a.category === 'AREA_GROUP') return t('admin.sharing.action.createGroup', values)
      if (a.category === 'DIRECTORY') return t('admin.sharing.action.createDirectory', values)
      return t('admin.sharing.action.create', values)
    }
    case 'ADD_RELATIONSHIP':
    case 'REMOVE_RELATIONSHIP': {
      if (!from || !to) break
      const add = a.type === 'ADD_RELATIONSHIP'
      if (a.category === 'OWNER' || a.category === 'AREA_OWNER') return t(add ? 'admin.sharing.action.addOwner' : 'admin.sharing.action.removeOwner', { object: from, group: to })
      /* areas: the access group "– Zugang" owns the site and the way (owner) and every area member reads it (membership) */
      if (a.category === 'ACCESS') {
        if (rights.length) {
          const names = rights.map((r) => t('admin.rights.' + r)).join(', ')
          return t(add ? 'admin.sharing.action.addAccessMember' : 'admin.sharing.action.removeAccessMember', { user: from, group: to, rights: names })
        }
        return t(add ? 'admin.sharing.action.addAccessOwner' : 'admin.sharing.action.removeAccessOwner', { object: from, group: to })
      }
      if ((a.category === 'AREA_MEMBERSHIP' || a.category === 'AREA_IMPLIED' || a.category === 'LEGACY') && rights.length) {
        const names = rights.map((r) => t('admin.rights.' + r)).join(', ')
        const kind = a.category === 'AREA_MEMBERSHIP' ? 'Member' : a.category === 'AREA_IMPLIED' ? 'Implied' : 'Legacy'
        return t('admin.sharing.action.' + (add ? 'add' : 'remove') + kind, { user: from, group: to, rights: names })
      }
      if (a.category === 'ENTRY_POINT') return t(add ? 'admin.sharing.action.addEntry' : 'admin.sharing.action.removeEntry', { group: from, object: to })
      /* the rights in "Edit" that "Manage" implies (site managers edit the contents without deleting them) */
      if (a.category === 'MANAGER_EDIT') {
        const names = rights.map((r) => t('admin.rights.' + r)).join(', ')
        return t(add ? 'admin.sharing.action.addManagerEdit' : 'admin.sharing.action.removeManagerEdit', { user: from, group: to, rights: names })
      }
      if (a.category === 'MEMBERSHIP' && rights.length) {
        const names = rights.map((r) => t('admin.rights.' + r)).join(', ')
        return t(add ? 'admin.sharing.action.addMember' : 'admin.sharing.action.removeMember', { user: from, group: to, rights: names })
      }
      return t(add ? 'admin.sharing.action.add' : 'admin.sharing.action.remove', { from, to, kind: relationLabel(a, t) })
    }
  }
  return a.text ? a.text : String(a.type)
}

/**
 * The lines of a plan: memberships of one user in one group are joined into one line with all rights
 * ("emuster erhält in „Musterwerk – Ansehen“: Lesen, Schreiben").
 */
export function planLines(actions: PlanAction[], t: (key: string, values?: Record<string, unknown>) => string): { text: string; type: string }[] {
  const lines: { text: string; type: string }[] = []
  const joined = new Map<string, { index: number; action: PlanAction; rights: Right[] }>()
  for (const a of actions) {
    const right = a.relType != null ? MEMBER_RIGHTS[a.relType] : undefined
    if (a.category && JOINED_CATEGORIES.includes(a.category) && right && a.from && a.to) {
      const key = [a.type, a.category, refName(a.from), refId(a.from), refName(a.to), refId(a.to)].join('|')
      const entry = joined.get(key)
      if (entry) {
        entry.rights.push(right)
        lines[entry.index] = { text: planText(entry.action, t, entry.rights), type: a.type }
        continue
      }
      joined.set(key, { index: lines.length, action: a, rights: [right] })
    }
    lines.push({ text: planActionText(a, t), type: a.type })
  }
  return lines
}

/** a preview line; many owner changes of one group come as one line with the single changes as {@code items} */
export interface PlanLine {
  text: string
  type: string
  items?: string[]
  /** the server will refuse (a change of the line is not allowed): the reason code, e.g. GRANT */
  refused?: string
}

/** whether a preview contains changes the caller may not make (then it cannot be applied) */
export function hasRefused(actions: PlanAction[]): boolean {
  return actions.some((a) => a.allowed === false)
}

/**
 * {@link planLines} with the owner changes (OWNER, AREA_OWNER) of one group grouped into one line when there are more
 * than {@code limit} of them (e.g. "include existing contents" plans hundreds), the single changes as {@code items}.
 */
export function groupedPlanLines(actions: PlanAction[], t: (key: string, values?: Record<string, unknown>) => string, limit = 5): PlanLine[] {
  const groups = new Map<string, PlanAction[]>()
  const order: (PlanAction[] | PlanAction)[] = []
  const rest: PlanAction[] = []
  for (const a of actions) {
    if ((a.category === 'OWNER' || a.category === 'AREA_OWNER') && a.to) {
      const key = [a.type, a.category, refName(a.to), refId(a.to)].join('|')
      let list = groups.get(key)
      if (!list) {
        list = []
        groups.set(key, list)
        order.push(list)
      }
      list.push(a)
    } else {
      order.push(a)
      rest.push(a)
    }
  }
  const restLines = planLines(rest, t)
  const lineOf = lineIndexes(rest)
  const restIndex = new Map<PlanAction, number>()
  rest.forEach((a, i) => restIndex.set(a, lineOf[i]))
  const lines: PlanLine[] = []
  const seen = new Set<number>()
  for (const entry of order) {
    if (Array.isArray(entry)) {
      if (entry.length > limit) {
        const first = entry[0]
        const add = first.type === 'ADD_RELATIONSHIP'
        const refused = entry.find((a) => a.allowed === false)
        lines.push({
          text: t(add ? 'admin.sharing.action.addOwnerMany' : 'admin.sharing.action.removeOwnerMany', { group: refName(first.to), count: entry.length }),
          type: first.type,
          items: entry.map((a) => planActionText(a, t)),
          ...(refused ? { refused: refused.reason || 'REFUSED' } : {}),
        })
      } else {
        for (const a of entry) lines.push({ text: planActionText(a, t), type: a.type, ...(a.allowed === false ? { refused: a.reason || 'REFUSED' } : {}) })
      }
    } else {
      /* planLines joins memberships: a joined line is emitted at its first action only */
      const index = restIndex.get(entry)!
      if (!seen.has(index)) {
        seen.add(index)
        const line: PlanLine = { ...restLines[index] }
        const refused = rest.find((a, i) => lineOf[i] === index && a.allowed === false)
        if (refused) line.refused = refused.reason || 'REFUSED'
        lines.push(line)
      }
    }
  }
  return lines
}

/* for each action of planLines(actions): the index of its line (joined memberships share the line of their first action) */
function lineIndexes(actions: PlanAction[]): number[] {
  const result: number[] = []
  const joined = new Map<string, number>()
  let line = -1
  for (const a of actions) {
    const right = a.relType != null ? MEMBER_RIGHTS[a.relType] : undefined
    if (a.category && JOINED_CATEGORIES.includes(a.category) && right && a.from && a.to) {
      const key = [a.type, a.category, refName(a.from), refId(a.from), refName(a.to), refId(a.to)].join('|')
      const known = joined.get(key)
      if (known != null) {
        result.push(known)
        continue
      }
      joined.set(key, ++line)
      result.push(line)
    } else {
      result.push(++line)
    }
  }
  return result
}

/* memberships joined into one line per user and group */
const JOINED_CATEGORIES = ['MEMBERSHIP', 'MANAGER_EDIT', 'AREA_MEMBERSHIP', 'AREA_IMPLIED', 'ACCESS', 'LEGACY']

function relationLabel(a: PlanAction, t: (key: string) => string): string {
  if (a.category) {
    const key = 'admin.sharing.category.' + a.category
    const label = t(key)
    if (label !== key) return label
    return a.category
  }
  return a.relType != null ? String(a.relType) : ''
}

/* ---------- who may do what ---------- */

export interface RightReason {
  right: Right
  granted: boolean
  /** the groups (with covering roles) the right comes from */
  sources: { group: string; roles: string[] }[]
}

const SOURCE_FIELD: Record<Right, keyof EffectiveRights> = {
  READ: 'readSources',
  WRITE: 'writeSources',
  EXECUTE: 'executeSources',
  CREATE: 'createSources',
  DELETE: 'deleteSources',
}
const FLAG_FIELD: Record<Right, keyof EffectiveRights> = { READ: 'read', WRITE: 'write', EXECUTE: 'execute', CREATE: 'create', DELETE: 'delete' }

/** The five rights of a user on an object with the groups they come from. */
export function rightReasons(r: EffectiveRights): RightReason[] {
  return RIGHTS.map((right) => {
    const sources = (r[SOURCE_FIELD[right]] as EffectiveRights['readSources'] | undefined) ?? []
    return {
      right,
      granted: r[FLAG_FIELD[right]] === true,
      sources: sources.map((s) => ({ group: s.groupName ?? String(s.groupId), roles: (s.roles ?? []).map((x) => refName(x)) })),
    }
  })
}

/** Rights of a flags object (group rights) as list. */
export function flagRights(r: { read?: boolean; write?: boolean; execute?: boolean; create?: boolean; delete?: boolean }): Right[] {
  return RIGHTS.filter((right) => r[FLAG_FIELD[right] as 'read'] === true)
}

/* ---------- errors ---------- */

/** Error code of a server answer: JSON `{error|code}` or a plain text that starts with an upper-case code. */
export function errorCode(e: unknown): string | null {
  if (!(e instanceof HttpError)) return null
  const json = e.json<Record<string, unknown>>()
  if (json && typeof json === 'object' && !Array.isArray(json)) {
    for (const k of ['error', 'code', 'reason']) {
      const v = json[k]
      if (typeof v === 'string' && /^[A-Z][A-Z_]+$/.test(v)) return v
    }
  }
  const m = /^\s*([A-Z][A-Z_]{2,})\b/.exec(e.body ?? '')
  return m ? m[1] : null
}

/** The current state in the body of a 409 (version conflict), null if there is none. */
export function conflictState<T extends { id: number; version?: Version }>(e: unknown): T | null {
  if (!(e instanceof HttpError) || e.status !== 409) return null
  const json = e.json<Record<string, unknown>>()
  if (!json || typeof json !== 'object') return null
  const candidate = (typeof json.id === 'number' ? json : json.current) as T | undefined
  return candidate && typeof candidate === 'object' && typeof candidate.id === 'number' ? candidate : null
}

/** Message key of a known error code of the administration, or null. */
export function adminErrorKey(e: unknown): string | null {
  const code = errorCode(e)
  if (!code) return null
  const known = ['ACCOUNT_EXISTS', 'SELF', 'GRANT', 'HAS_MEMBERS', 'PASSWORD_POLICY']
  return known.includes(code) ? 'admin.error.' + code : null
}

/* ---------- API keys ---------- */

/** Fields of the "Neuer API-Schlüssel" form with a problem: user, name, expires (date not in the future). */
export function apiKeyProblems(form: { userId: number | null; name: string; expires: string }, today: Date = new Date()): string[] {
  const problems: string[] = []
  if (form.userId == null) problems.push('user')
  if (!form.name.trim()) problems.push('name')
  if (form.expires) {
    const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(form.expires)
    const day = m ? new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3])) : null
    const start = new Date(today.getFullYear(), today.getMonth(), today.getDate())
    if (!day || Number.isNaN(day.getTime()) || day.getTime() < start.getTime()) problems.push('expires')
  }
  return problems
}
