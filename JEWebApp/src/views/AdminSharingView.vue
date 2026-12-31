<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { linkSite } from '../nav/useLinkedSite'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  applySharing,
  listUsers,
  loadSharing,
  previewSharing,
  type AdminUser,
  type AreaKey,
  type AreaLevel,
  type SharingPlan,
  type SharingRequest,
  type SharingResult,
  type SiteSharing,
} from '../api/admin'
import {
  allAreas,
  AREA_IMPLIED_BY,
  AREA_KEYS,
  areaCellChanged,
  areaLevelsFor,
  areaRowChanged,
  areaRows,
  changedAreaAssignments,
  isImpliedOnly,
  presetAreaKeys,
  sortByName,
  userName,
  withAllAreas,
  withAreaLevel,
  type AreaRow,
  hasRefused,
} from '../admin/admin'
import SharingPlanResult from '../components/admin/SharingPlanResult.vue'
import { useBusy, writeErrorText } from '../edit/edit'
import { useAdminStore } from '../stores/admin'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/admin.css'

/*
 * "Freigaben" (E10.1, wizard "Zugriff einrichten" of the Control Center). Sites with areas (finer site roles): a table
 * users × seven areas (ISO 50001, Betrieb, Daten, Auswertungen, Konfiguration, Finanzen, Bedienung) with a level per
 * cell (Keine, Ansehen, Bearbeiten, Bearbeiten inkl. Löschen; "Bedienung" also "Bedienen" = read + execute, the levels
 * come from the server's `levels`), "Verwalten" (users, groups, sharing) and row shortcuts (they and the presets leave
 * areas with `presets: false`, i.e. "Bedienung", as they are: operating devices is granted on purpose); "Daten" shows
 * "inbegriffen" when "Auswertungen" or "Finanzen" imply its view. Sites without areas (old preset groups Ansehen,
 * Bearbeiten, Verwalten, or no sharing yet) get the same table, prefilled with the levels of their presets: every
 * account is sent, so the first "Übernehmen" creates the area groups and moves the accounts out of the preset groups
 * in one plan (user decision 2026-12-28, no separate conversion step). "Vorschau" shows the planned changes and only
 * an unchanged preview can be applied; without a change the preview checks that groups, directories and owners are
 * complete. "Übernehmen" executes the plan with the caller's rights and lists what failed.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const admin = useAdminStore()
const { busy, run } = useBusy()

const site = ref<number | null>(null)
const sharing = shallowRef<SiteSharing | null>(null)
const areaTable = ref<AreaRow[]>([])
const users = shallowRef<AdminUser[]>([])
const includeSubtree = ref(false)
const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const plan = shallowRef<SharingPlan | null>(null)
const result = shallowRef<SharingResult | null>(null)
const error = ref<string | null>(null)
const addChoice = ref<number | null>(null)
let seq = 0

const sites = computed(() =>
  sortByName(
    (admin.scope?.sites ?? []).filter((s) => s.canManage || admin.sysAdmin),
    (s) => s.name,
    locale.value,
  ),
)
/* linked with the site picker in the top bar (a site that cannot be managed here, or "Alle", keeps the current one) */
linkSite(
  () => site.value,
  (v) => (site.value = v),
  (choice) => (choice !== 'all' && sites.value.some((s) => s.id === choice) ? choice : site.value),
  (v) => v ?? undefined,
)
const usesAreas = computed(() => sharing.value?.usesAreas === true)
const assignments = computed<SharingRequest['assignments']>(() => changedAreaAssignments(areaTable.value))
const changed = computed(() => Object.keys(assignments.value).length > 0)
const shownIds = computed(() => areaTable.value.map((r) => r.id))
const addable = computed(() =>
  sortByName(
    users.value.filter((u) => !shownIds.value.includes(u.id)),
    (u) => u.account,
    locale.value,
  ),
)

onMounted(async () => {
  await admin.load()
  if (sites.value.length === 1) site.value = sites.value[0].id
})

async function fetchSharing() {
  const current = ++seq
  plan.value = null
  error.value = null
  if (site.value == null) {
    state.value = 'idle'
    return
  }
  state.value = 'loading'
  try {
    const [s, u] = await Promise.all([loadSharing(auth.http, site.value), listUsers(auth.http).catch(() => [] as AdminUser[])])
    if (current !== seq) return
    sharing.value = s
    /* without areas: the levels of the presets, so that "Übernehmen" switches the site to areas */
    areaTable.value = areaRows(s, s.usesAreas !== true)
    users.value = Array.isArray(u) ? u : []
    state.value = 'ready'
  } catch (e) {
    if (current !== seq) return
    error.value = writeErrorText(e, t)
    state.value = 'error'
  }
}

watch(site, () => {
  result.value = null
  void fetchSharing()
})
/* any change makes the preview stale */
watch([areaTable, includeSubtree], () => (plan.value = null), { deep: true })

function updateArea(row: AreaRow, change: (r: AreaRow) => AreaRow['wanted']) {
  areaTable.value = areaTable.value.map((r) => (r.id === row.id ? { ...r, wanted: change(r) } : r))
}
const setLevel = (row: AreaRow, key: AreaKey, value: string) => updateArea(row, (r) => withAreaLevel(r.wanted, key, value as AreaLevel))
const presetKeys = computed(() => presetAreaKeys(sharing.value?.areas))
const levelsOf = (k: AreaKey) => areaLevelsFor(k, sharing.value?.areas)
const setAll = (row: AreaRow, level: AreaLevel) => updateArea(row, (r) => withAllAreas(r.wanted, level, presetKeys.value))
/* row shortcut as a select ("Schnellauswahl …"): applies the choice and shows the prompt again */
function applyShortcut(row: AreaRow, select: HTMLSelectElement) {
  const level = select.value as AreaLevel | ''
  select.value = ''
  if (level) setAll(row, level)
}
const setManage = (row: AreaRow, manage: boolean) => updateArea(row, (r) => ({ ...r.wanted, manage }))

function addUser() {
  const u = users.value.find((x) => x.id === addChoice.value)
  if (!u) return
  const none = { manage: false, areas: allAreas('NONE') }
  areaTable.value = [...areaTable.value, { id: u.id, account: u.account, name: userName(u), current: none, wanted: { manage: false, areas: allAreas('VIEW', presetKeys.value) } }]
  addChoice.value = null
}

const request = (): SharingRequest => ({ assignments: assignments.value, includeSubtree: includeSubtree.value })
const cleanPlan = (p: SharingPlan | null | undefined): SharingPlan => ({ actions: Array.isArray(p?.actions) ? p.actions : [], warnings: Array.isArray(p?.warnings) ? p.warnings : [] })

async function preview() {
  if (site.value == null) return
  error.value = null
  result.value = null
  await run(async () => {
    try {
      plan.value = cleanPlan(await previewSharing(auth.http, site.value!, request()))
    } catch (e) {
      error.value = writeErrorText(e, t)
    }
  })
}

async function apply() {
  if (site.value == null || !plan.value) return
  error.value = null
  await run(async () => {
    try {
      result.value = await applySharing(auth.http, site.value!, request())
      plan.value = null
    } catch (e) {
      error.value = writeErrorText(e, t)
    }
  })
  if (result.value) await fetchSharing()
}

const areaName = (k: AreaKey) => t('admin.area.' + k)
const areaInfo = (k: AreaKey) => sharing.value?.areas?.find((a) => a.key === k) ?? null
const directoriesText = (k: AreaKey) => (areaInfo(k)?.directories ?? []).map((d) => d.name).join(', ')
const impliedBy = (k: AreaKey) => (AREA_IMPLIED_BY[k] ?? []).map(areaName).join(', ')
const impliedId = (r: AreaRow, k: AreaKey) => `adm-implied-${r.id}-${k}`
</script>

<template>
  <section class="admin-page" aria-labelledby="adm-sharing-title">
    <div class="mod-head">
      <h1 id="adm-sharing-title">{{ t('admin.nav.adminSharing') }}</h1>
    </div>
    <p class="muted adm-hint">{{ t('admin.sharing.areasIntro') }}</p>
    <p class="muted adm-hint">{{ t('admin.sharing.levels') }}</p>

    <fieldset class="mod-filters">
      <legend class="visually-hidden">{{ t('modules.filters') }}</legend>
      <div class="control">
        <label for="adm-sharing-site">{{ t('modules.site') }}</label>
        <select id="adm-sharing-site" v-model="site" :disabled="busy">
          <option :value="null" disabled>{{ t('admin.sharing.chooseSite') }}</option>
          <option v-for="s in sites" :key="s.id" :value="s.id">{{ s.name }}</option>
        </select>
      </div>
    </fieldset>

    <p v-if="admin.loaded && !sites.length" class="muted">{{ t('admin.sharing.noSites') }}</p>
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
    <div v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ error }}
      <button type="button" class="btn-link" @click="fetchSharing">{{ t('modules.retry') }}</button>
    </div>

    <template v-if="state === 'ready' && sharing">
      <!-- the groups and the table users × areas -->
      <template v-if="sharing">
        <p v-if="!usesAreas" class="alert adm-area-note" role="status">
          {{ areaTable.length ? t('admin.sharing.areasFromPresets') : t('admin.sharing.areasNew') }}
        </p>
        <ul class="adm-preset-groups adm-area-groups" :aria-label="t('admin.sharing.areaGroups')">
          <li v-for="k in AREA_KEYS" :key="k">
            <strong>{{ areaName(k) }}:</strong>
            {{ areaInfo(k)?.group?.name ?? t('admin.sharing.groupNew') }}
            <span class="muted adm-small">({{ directoriesText(k) ? t('admin.sharing.directories', { names: directoriesText(k) }) : t('admin.sharing.noDirectories') }})</span>
          </li>
          <li>
            <strong>{{ t('admin.area.ACCESS') }}:</strong>
            {{ sharing.access?.name ?? t('admin.sharing.groupNew') }}
            <span class="muted adm-small">({{ t('admin.sharing.accessHint') }})</span>
          </li>
        </ul>

        <p v-if="!areaTable.length" class="muted">{{ t('admin.sharing.noUsers') }}</p>
        <div v-else class="mod-table-wrap">
          <table class="mod-table adm-area-table">
            <caption class="visually-hidden">{{ t('admin.sharing.areaTable') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('admin.sharing.user') }}</th>
                <th v-for="k in AREA_KEYS" :key="k" scope="col">{{ areaName(k) }}</th>
                <th scope="col">{{ t('admin.preset.MANAGE') }}</th>
                <th scope="col"><span class="visually-hidden">{{ t('admin.sharing.shortcuts') }}</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="r in areaTable" :key="r.id" class="mod-row" :class="{ 'adm-changed': areaRowChanged(r) }" :data-id="r.id">
                <th scope="row">
                  {{ r.account }}
                  <span v-if="r.name !== r.account" class="muted adm-small adm-block">{{ r.name }}</span>
                </th>
                <td v-for="k in AREA_KEYS" :key="k" :class="{ 'adm-cell-changed': areaCellChanged(r, k), 'is-implied': isImpliedOnly(r.wanted.areas, k) }" :data-area="k">
                  <select
                    :value="r.wanted.areas[k]"
                    :title="t('admin.areaLevel.' + r.wanted.areas[k])"
                    :disabled="busy"
                    :aria-label="t('admin.sharing.levelOf', { area: areaName(k), name: r.account })"
                    :aria-describedby="isImpliedOnly(r.wanted.areas, k) ? impliedId(r, k) : undefined"
                    @change="setLevel(r, k, ($event.target as HTMLSelectElement).value)"
                  >
                    <option v-for="l in levelsOf(k)" :key="l" :value="l">{{ t('admin.areaLevel.' + l) }}</option>
                  </select>
                  <span v-if="isImpliedOnly(r.wanted.areas, k)" :id="impliedId(r, k)" class="adm-implied" :title="t('admin.sharing.impliedBy', { areas: impliedBy(k) })">{{ t('admin.sharing.implied') }}</span>
                  <span v-if="areaCellChanged(r, k)" class="visually-hidden">{{ t('admin.sharing.changed') }}</span>
                </td>
                <td :class="{ 'adm-cell-changed': r.wanted.manage !== r.current.manage }">
                  <input
                    type="checkbox"
                    :checked="r.wanted.manage"
                    :disabled="busy"
                    :aria-label="t('admin.sharing.manageOf', { name: r.account })"
                    @change="setManage(r, ($event.target as HTMLInputElement).checked)"
                  />
                </td>
                <td class="adm-shortcuts">
                  <select :disabled="busy" :aria-label="t('admin.sharing.shortcutsOf', { name: r.account })" @change="applyShortcut(r, $event.target as HTMLSelectElement)">
                    <option value="">{{ t('admin.sharing.shortcuts') }} …</option>
                    <option value="VIEW">{{ t('admin.sharing.allView') }}</option>
                    <option value="EDIT">{{ t('admin.sharing.allEdit') }}</option>
                    <option value="NONE">{{ t('admin.sharing.allNone') }}</option>
                  </select>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p class="muted adm-hint">{{ t('admin.sharing.impliedHint') }}</p>
        <p v-if="AREA_KEYS.some((k) => !presetKeys.includes(k))" class="muted adm-hint adm-operation-hint">{{ t('admin.sharing.operationHint') }}</p>
      </template>

      <div v-if="addable.length" class="edit-actions adm-left adm-add">
        <label for="adm-sharing-add" class="visually-hidden">{{ t('admin.sharing.addUser') }}</label>
        <select id="adm-sharing-add" v-model.number="addChoice" :disabled="busy">
          <option :value="null">{{ t('admin.sharing.addUserChoose') }}</option>
          <option v-for="u in addable" :key="u.id" :value="u.id">{{ u.account }}{{ userName(u) !== u.account ? ' (' + userName(u) + ')' : '' }}</option>
        </select>
        <button type="button" class="edit-btn" :disabled="busy || addChoice == null" @click="addUser">{{ t('admin.sharing.addUser') }}</button>
      </div>

      <label class="adm-check adm-subtree">
        <input v-model="includeSubtree" type="checkbox" :disabled="busy" />
        {{ t('admin.sharing.subtreeAreas') }}
      </label>
      <p class="muted adm-hint">{{ t('admin.sharing.subtreeAreasHint') }}</p>

      <div class="edit-actions adm-left">
        <button type="button" class="edit-btn" :disabled="busy" @click="preview">{{ t('admin.sharing.preview') }}</button>
        <button type="button" class="btn btn-primary" :disabled="busy || !plan || !plan.actions.length || hasRefused(plan.actions)" @click="apply">{{ busy ? t('edit.saving') : t('admin.sharing.apply') }}</button>
      </div>
      <p v-if="!changed && !result && !plan" class="muted">{{ t('admin.sharing.noChanges') }}</p>
    </template>

    <p v-if="error && state !== 'error'" class="alert alert-error edit-error" role="alert">{{ error }}</p>

    <SharingPlanResult :plan="plan" :result="result" id-prefix="adm" />

  </section>
</template>
