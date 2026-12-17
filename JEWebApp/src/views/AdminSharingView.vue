<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { linkSite } from '../nav/useLinkedSite'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  applyConversion,
  applySharing,
  listUsers,
  loadSharing,
  previewConversion,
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
  AREA_LEVELS,
  areaCellChanged,
  areaRowChanged,
  areaRows,
  changedAreaAssignments,
  changedAssignments,
  isImpliedOnly,
  PRESETS,
  sharingRows,
  sortByName,
  userName,
  withAllAreas,
  withAreaLevel,
  type AreaRow,
  type PresetChoice,
  type SharingRow,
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
 * users × six areas (ISO 50001, Betrieb, Daten, Auswertungen, Konfiguration, Finanzen) with a level per cell (Keine,
 * Ansehen, Bearbeiten, Bearbeiten inkl. Löschen), "Verwalten" (users, groups, sharing) and row shortcuts; "Daten" shows
 * "inbegriffen" when "Auswertungen" or "Finanzen" imply its view. Sites without areas keep the presets (one group per
 * preset: Ansehen, Bearbeiten, Verwalten), offer the conversion of the preset groups to areas (preview, then apply) and
 * the area table on request (prefilled with the levels of the presets). "Vorschau" shows the planned changes and only
 * an unchanged preview can be applied; without a change the preview checks that groups, directories and owners are
 * complete. "Übernehmen" executes the plan with the caller's rights and lists what failed.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const admin = useAdminStore()
const { busy, run } = useBusy()

const site = ref<number | null>(null)
const sharing = shallowRef<SiteSharing | null>(null)
const rows = ref<SharingRow[]>([])
const areaTable = ref<AreaRow[]>([])
/** a site without areas: the user chose the area table */
const chooseAreas = ref(false)
const users = shallowRef<AdminUser[]>([])
const includeSubtree = ref(false)
const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const plan = shallowRef<SharingPlan | null>(null)
const result = shallowRef<SharingResult | null>(null)
const error = ref<string | null>(null)
const addChoice = ref<number | null>(null)
/* conversion of the preset groups to areas */
const convertSubtree = ref(false)
const convertPlan = shallowRef<SharingPlan | null>(null)
const convertResult = shallowRef<SharingResult | null>(null)
const convertError = ref<string | null>(null)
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
const areaMode = computed(() => usesAreas.value || chooseAreas.value)
const assignments = computed<SharingRequest['assignments']>(() => (areaMode.value ? changedAreaAssignments(areaTable.value) : changedAssignments(rows.value)))
const changed = computed(() => Object.keys(assignments.value).length > 0)
const shownIds = computed(() => (areaMode.value ? areaTable.value : rows.value).map((r) => r.id))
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
  convertPlan.value = null
  convertError.value = null
  if (site.value == null) {
    state.value = 'idle'
    return
  }
  state.value = 'loading'
  try {
    const [s, u] = await Promise.all([loadSharing(auth.http, site.value), listUsers(auth.http).catch(() => [] as AdminUser[])])
    if (current !== seq) return
    sharing.value = s
    chooseAreas.value = false
    rows.value = sharingRows(s)
    areaTable.value = areaRows(s)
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
  convertResult.value = null
  void fetchSharing()
})
/* any change makes the preview stale */
watch([rows, areaTable, includeSubtree, chooseAreas], () => (plan.value = null), { deep: true })
watch(convertSubtree, () => (convertPlan.value = null))

function setWanted(row: SharingRow, value: string) {
  const wanted = (value === '' ? null : value) as PresetChoice
  rows.value = rows.value.map((r) => (r.id === row.id ? { ...r, wanted } : r))
}

function updateArea(row: AreaRow, change: (r: AreaRow) => AreaRow['wanted']) {
  areaTable.value = areaTable.value.map((r) => (r.id === row.id ? { ...r, wanted: change(r) } : r))
}
const setLevel = (row: AreaRow, key: AreaKey, value: string) => updateArea(row, (r) => withAreaLevel(r.wanted, key, value as AreaLevel))
const setAll = (row: AreaRow, level: AreaLevel) => updateArea(row, (r) => withAllAreas(r.wanted, level))
/* row shortcut as a select ("Schnellauswahl …"): applies the choice and shows the prompt again */
function applyShortcut(row: AreaRow, select: HTMLSelectElement) {
  const level = select.value as AreaLevel | ''
  select.value = ''
  if (level) setAll(row, level)
}
const setManage = (row: AreaRow, manage: boolean) => updateArea(row, (r) => ({ ...r.wanted, manage }))

/** a site without areas: the area table, prefilled with the levels of the presets (as the conversion sets them) */
function useAreaTable(on: boolean) {
  chooseAreas.value = on
  areaTable.value = areaRows(sharing.value, on)
}

function addUser() {
  const u = users.value.find((x) => x.id === addChoice.value)
  if (!u) return
  if (areaMode.value) {
    const none = { manage: false, areas: allAreas('NONE') }
    areaTable.value = [...areaTable.value, { id: u.id, account: u.account, name: userName(u), current: none, wanted: { manage: false, areas: allAreas('VIEW') } }]
  } else {
    rows.value = [...rows.value, { id: u.id, account: u.account, name: userName(u), current: null, wanted: 'VIEW' }]
  }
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

async function previewConvert() {
  if (site.value == null) return
  convertError.value = null
  convertResult.value = null
  await run(async () => {
    try {
      convertPlan.value = cleanPlan(await previewConversion(auth.http, site.value!, convertSubtree.value))
    } catch (e) {
      convertError.value = writeErrorText(e, t)
    }
  })
}

async function applyConvert() {
  if (site.value == null || !convertPlan.value) return
  convertError.value = null
  await run(async () => {
    try {
      convertResult.value = await applyConversion(auth.http, site.value!, convertSubtree.value)
      convertPlan.value = null
    } catch (e) {
      convertError.value = writeErrorText(e, t)
    }
  })
  if (convertResult.value) {
    const done = convertResult.value
    await fetchSharing()
    convertResult.value = done
  }
}

const presetLabel = (p: PresetChoice) => (p ? t('admin.preset.' + p) : t('admin.preset.none'))
const groupName = (p: (typeof PRESETS)[number]) => sharing.value?.groups?.[p]?.name ?? null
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
    <template v-if="state === 'ready' && areaMode">
      <p class="muted adm-hint">{{ t('admin.sharing.areasIntro') }}</p>
      <p class="muted adm-hint">{{ t('admin.sharing.levels') }}</p>
    </template>
    <template v-else>
      <p class="muted adm-hint">{{ t('admin.sharing.intro') }}</p>
      <p class="muted adm-hint">{{ t('admin.sharing.presets') }}</p>
    </template>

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
      <!-- areas: the groups and the table users × areas -->
      <template v-if="areaMode">
        <p v-if="!usesAreas" class="alert adm-area-note" role="status">
          {{ t('admin.sharing.areasFromPresets') }}
          <button type="button" class="btn-link" :disabled="busy" @click="useAreaTable(false)">{{ t('admin.sharing.backToPresets') }}</button>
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
                    <option v-for="l in AREA_LEVELS" :key="l" :value="l">{{ t('admin.areaLevel.' + l) }}</option>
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
      </template>

      <!-- presets (sites without areas) -->
      <template v-else>
        <ul class="adm-preset-groups">
          <li v-for="p in PRESETS" :key="p">
            <strong>{{ t('admin.preset.' + p) }}:</strong>
            {{ groupName(p) ?? t('admin.sharing.groupNew') }}
          </li>
        </ul>

        <p v-if="!rows.length" class="muted">{{ t('admin.sharing.noUsers') }}</p>
        <div v-else class="mod-table-wrap">
          <table class="mod-table">
            <caption class="visually-hidden">{{ t('admin.nav.adminSharing') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('admin.col.account') }}</th>
                <th scope="col">{{ t('admin.col.name') }}</th>
                <th scope="col">{{ t('admin.sharing.current') }}</th>
                <th scope="col">{{ t('admin.sharing.wanted') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="r in rows" :key="r.id" class="mod-row" :class="{ 'adm-changed': r.wanted !== r.current }">
                <th scope="row">{{ r.account }}</th>
                <td>{{ r.name === r.account ? '–' : r.name }}</td>
                <td>{{ presetLabel(r.current) }}</td>
                <td>
                  <select :value="r.wanted ?? ''" :disabled="busy" :aria-label="t('admin.sharing.wantedOf', { name: r.account })" @change="setWanted(r, ($event.target as HTMLSelectElement).value)">
                    <option value="">{{ t('admin.preset.none') }}</option>
                    <option v-for="p in PRESETS" :key="p" :value="p">{{ t('admin.preset.' + p) }}</option>
                  </select>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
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
        {{ areaMode ? t('admin.sharing.subtreeAreas') : t('admin.sharing.subtree') }}
      </label>
      <p class="muted adm-hint">{{ areaMode ? t('admin.sharing.subtreeAreasHint') : t('admin.sharing.subtreeHint') }}</p>

      <div class="edit-actions adm-left">
        <button type="button" class="edit-btn" :disabled="busy" @click="preview">{{ t('admin.sharing.preview') }}</button>
        <button type="button" class="btn btn-primary" :disabled="busy || !plan || !plan.actions.length || hasRefused(plan.actions)" @click="apply">{{ busy ? t('edit.saving') : t('admin.sharing.apply') }}</button>
      </div>
      <p v-if="!changed && !result && !plan" class="muted">{{ t('admin.sharing.noChanges') }}</p>
    </template>

    <p v-if="error && state !== 'error'" class="alert alert-error edit-error" role="alert">{{ error }}</p>

    <SharingPlanResult :plan="plan" :result="result" id-prefix="adm" />

    <!-- conversion of the preset groups to areas (sites without areas) -->
    <section v-if="state === 'ready' && sharing && !usesAreas" class="adm-convert" aria-labelledby="adm-convert-title">
      <h2 id="adm-convert-title" class="adm-subtitle">{{ t('admin.sharing.convert.title') }}</h2>
      <p class="muted adm-hint">{{ t('admin.sharing.convert.intro') }}</p>
      <label class="adm-check adm-subtree">
        <input v-model="convertSubtree" type="checkbox" :disabled="busy" />
        {{ t('admin.sharing.subtreeAreas') }}
      </label>
      <div class="edit-actions adm-left">
        <button type="button" class="edit-btn" :disabled="busy" @click="previewConvert">{{ t('admin.sharing.convert.preview') }}</button>
        <button type="button" class="btn btn-primary" :disabled="busy || !convertPlan || !convertPlan.actions.length || hasRefused(convertPlan.actions)" @click="applyConvert">{{ t('admin.sharing.convert.apply') }}</button>
        <button v-if="!chooseAreas" type="button" class="btn-link" :disabled="busy" @click="useAreaTable(true)">{{ t('admin.sharing.convert.manual') }}</button>
      </div>
      <p v-if="convertError" class="alert alert-error edit-error" role="alert">{{ convertError }}</p>
      <SharingPlanResult :plan="convertPlan" :result="convertResult" id-prefix="adm-convert" :plan-title="t('admin.sharing.convert.planTitle')" />
    </section>
    <SharingPlanResult v-else-if="convertResult" :plan="null" :result="convertResult" id-prefix="adm-convert" />
  </section>
</template>
