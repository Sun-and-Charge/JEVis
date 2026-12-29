<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { loadParts, loadScopes, type PartsAnswer, type ScopesAnswer } from '../api/exports'
import { exportTabs, parseTab, type ExportTab } from '../admin/exports'
import ExportJobsPanel from '../components/exports/ExportJobsPanel.vue'
import PurgePanel from '../components/exports/PurgePanel.vue'
import SchedulesPanel from '../components/exports/SchedulesPanel.vue'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/admin.css'
import '../styles/isoEdit.css'
import '../styles/exports.css'

/*
 * "Verwaltung → Export" (tender point 16, docs/EXPORT-HANDOVER.md) with tabs (?tab=):
 * - "Export" for every user with a readable site: parts with descriptions, presets ("Übergabepaket" = all parts, only
 *   site managers and Sys Admins), period, aggregation; server jobs with state, size, SHA-256 and download.
 * - "Geplante Exporte" for site managers and Sys Admins: daily/weekly/monthly to a folder, SFTP or e-mail.
 * - "Organisation löschen" for Sys Admins: preview, handover hint, reason, typed name, deletion record (PDF).
 * Deleting an organisation sits here and not under "Dienste": it is the last step after the handover package of the
 * same page, and both use the same scopes; "Dienste" is about the running services.
 * `?scope=<id>&preset=handover` preselects the export form (link from "Organisation löschen").
 */

const { t, locale } = useI18n()
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const nav = useNavigationStore()

const catalog = shallowRef<PartsAnswer | null>(null)
const scopes = shallowRef<ScopesAnswer | null>(null)
const state = ref<'loading' | 'ready' | 'error'>('loading')
let seq = 0

async function load() {
  const mine = ++seq
  state.value = 'loading'
  try {
    const [p, s] = await Promise.all([loadParts(auth.http, locale.value), loadScopes(auth.http)])
    if (mine !== seq) return
    catalog.value = { parts: Array.isArray(p?.parts) ? p.parts : [], presets: Array.isArray(p?.presets) ? p.presets : [], aggregations: Array.isArray(p?.aggregations) ? p.aggregations : ['NONE'], limits: p?.limits ?? {} }
    scopes.value = { sysAdmin: s?.sysAdmin === true, scopes: Array.isArray(s?.scopes) ? s.scopes.filter((x) => x && typeof x.id === 'number') : [] }
    state.value = 'ready'
  } catch {
    if (mine !== seq) return
    state.value = 'error'
  }
}
onMounted(() => void load())
watch(locale, () => void load())

const manages = computed(() => !!scopes.value?.scopes.some((s) => s.canManage))
const tabs = computed<ExportTab[]>(() => exportTabs(manages.value, scopes.value?.sysAdmin === true))
const tab = computed<ExportTab>(() => parseTab(route?.query.tab, tabs.value))
const queryNumber = (v: unknown) => {
  const s = Array.isArray(v) ? v[0] : v
  return typeof s === 'string' && /^\d+$/.test(s) ? Number(s) : null
}
const initialScope = computed(() => queryNumber(route?.query.scope))
const initialPreset = computed(() => {
  const v = route?.query.preset
  return typeof v === 'string' ? v : null
})
/* the export form starts anew when the link from "Organisation löschen" changes the preselection */
const formKey = computed(() => `${initialScope.value ?? ''}:${initialPreset.value ?? ''}`)

function setTab(next: ExportTab) {
  if (next === tab.value) return
  void router?.replace({ query: { tab: next === 'exports' ? undefined : next } })
}

function onTabKey(e: KeyboardEvent, index: number) {
  const n = tabs.value.length
  const step = e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : 0
  if (!step) return
  e.preventDefault()
  const next = tabs.value[(index + step + n) % n]
  setTab(next)
  document.getElementById('exp-tab-' + next)?.focus()
}

function handover(organisation: number) {
  void router?.replace({ query: { scope: String(organisation), preset: 'handover' } })
}

async function afterPurge() {
  await Promise.all([load(), nav.load()])
}
</script>

<template>
  <section class="admin-page exp-page" aria-labelledby="exp-title">
    <div class="mod-head">
      <h1 id="exp-title">{{ t('admin.nav.adminExport') }}</h1>
    </div>
    <p class="muted adm-hint">{{ t('exports.hint') }}</p>

    <p v-if="state === 'loading' && !catalog" class="muted" role="status">{{ t('admin.loading') }}</p>
    <div v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('exports.loadError') }}
      <button type="button" class="btn-link" @click="load">{{ t('modules.retry') }}</button>
    </div>

    <template v-else-if="catalog && scopes">
      <div v-if="tabs.length > 1" class="exp-tabs" role="tablist" :aria-label="t('exports.tabsLabel')">
        <button
          v-for="(k, i) in tabs"
          :id="'exp-tab-' + k"
          :key="k"
          type="button"
          role="tab"
          class="exp-tab"
          :class="{ 'is-danger': k === 'purge' }"
          :data-tab="k"
          :aria-selected="tab === k ? 'true' : 'false'"
          :aria-controls="'exp-panel-' + k"
          :tabindex="tab === k ? 0 : -1"
          @click="setTab(k)"
          @keydown="onTabKey($event, i)"
        >
          {{ t('exports.tab.' + k) }}
        </button>
      </div>

      <div :id="'exp-panel-' + tab" class="exp-panel" :role="tabs.length > 1 ? 'tabpanel' : undefined" :aria-labelledby="tabs.length > 1 ? 'exp-tab-' + tab : undefined">
        <ExportJobsPanel v-if="tab === 'exports'" :key="formKey" :catalog="catalog" :scopes="scopes" :initial-scope="initialScope" :initial-preset="initialPreset" />
        <SchedulesPanel v-else-if="tab === 'schedules'" :catalog="catalog" :scopes="scopes" />
        <PurgePanel v-else-if="tab === 'purge'" :scopes="scopes" @handover="handover" @deleted="afterPurge" />
      </div>
    </template>
  </section>
</template>
