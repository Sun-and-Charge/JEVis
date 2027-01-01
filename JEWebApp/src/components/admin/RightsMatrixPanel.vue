<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { useSingleSite } from '../../nav/useSingleSite'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadRightsMatrix, type RightsMatrix } from '../../api/admin'
import { AREA_KEYS, sortByName } from '../../admin/admin'
import { cellText, matrixGrid, matrixRows } from '../../admin/rightsMatrix'
import { buildXlsxGrid } from '../../analysis/fileExport'
import { fileName } from '../../analysis/table'
import { compareCsv } from '../../co2/compare'
import { writeErrorText } from '../../edit/edit'
import { saveBlob } from '../../iso/download'
import EmptyState from '../page/EmptyState.vue'
import ErrorState from '../page/ErrorState.vue'
import InfoStrip from '../page/InfoStrip.vue'
import LoadingState from '../page/LoadingState.vue'
import PageToolbar from '../page/PageToolbar.vue'
import SiteSelect from '../page/SiteSelect.vue'
import TableCount from '../page/TableCount.vue'
import { useAdminStore } from '../../stores/admin'
import { useAuthStore } from '../../stores/auth'
import '../../styles/modules.css'
import '../../styles/edit.css'
import '../../styles/admin.css'

/*
 * Tab "Standort" of the page "Rechte" (tender point 15, site managers and Sys Admins): all accounts of a site against
 * the seven areas (GET /web/admin/sites/{id}/rights-matrix; tender point 14: "Steuerung" with "Steuern"), read-only. Changes are made on "Freigaben"; a click on an
 * account opens the tab "Benutzer" with that account (event "user").
 */

const emit = defineEmits<{ user: [id: number] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const admin = useAdminStore()

const matrix = shallowRef<RightsMatrix | null>(null)
const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const error = ref<string | null>(null)
let seq = 0

const sites = computed(() =>
  sortByName(
    (admin.scope?.sites ?? []).filter((s) => s.canManage || admin.sysAdmin),
    (s) => s.name,
    locale.value,
  ),
)
/* single-site (design system 5): linked with the site picker in the top bar, never empty */
const { site, options: siteOptions } = useSingleSite(() => sites.value.map((s) => ({ id: s.id, name: s.name, path: s.name, depth: 0 })))

const rows = computed(() => matrixRows(matrix.value, locale.value))

onMounted(() => void admin.load())

async function fetchMatrix() {
  const current = ++seq
  error.value = null
  if (site.value == null) {
    matrix.value = null
    state.value = 'idle'
    return
  }
  state.value = 'loading'
  try {
    const m = await loadRightsMatrix(auth.http, site.value)
    if (current !== seq) return
    matrix.value = m
    state.value = 'ready'
  } catch (e) {
    if (current !== seq) return
    error.value = writeErrorText(e, t)
    state.value = 'error'
  }
}
watch(site, () => void fetchMatrix(), { immediate: true })

const baseName = computed(() => fileName(`${t('admin.rightsMatrix.sheet')} - ${matrix.value?.site?.name ?? ''}`))

/** the groups in one line; the site prefix ("Musterwerk – ") is left out because the site is chosen above */
function groupList(groups: string[], site: string): string {
  const prefix = site + ' – '
  return groups.map((g) => (g.startsWith(prefix) ? g.slice(prefix.length) : g)).join(', ')
}

function exportCsv() {
  saveBlob(new Blob([compareCsv(matrixGrid(rows.value, t), locale.value)], { type: 'text/csv;charset=utf-8' }), baseName.value + '.csv')
}

function exportXlsx() {
  const g = matrixGrid(rows.value, t)
  const bytes = buildXlsxGrid(g.header, g.rows, t('admin.rightsMatrix.sheet'))
  saveBlob(new Blob([bytes as BlobPart], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), baseName.value + '.xlsx')
}
</script>

<template>
  <div class="adm-matrix-panel">
    <p class="muted adm-hint">{{ t('admin.rightsMatrix.intro') }}</p>
    <p class="muted adm-hint">{{ t('admin.sharing.levels') }}</p>

    <PageToolbar v-if="siteOptions.length" :label="t('modules.filters')">
      <SiteSelect id="adm-matrix-site" v-model="site" :options="siteOptions" />
      <template v-if="state === 'ready' && rows.length" #end>
        <button type="button" class="btn btn-secondary btn-sm adm-matrix-csv" :title="t('admin.rightsMatrix.csv')" :aria-label="t('admin.rightsMatrix.csv')" @click="exportCsv">CSV</button>
        <button type="button" class="btn btn-secondary btn-sm adm-matrix-xlsx" :title="t('admin.rightsMatrix.xlsx')" :aria-label="t('admin.rightsMatrix.xlsx')" @click="exportXlsx">Excel</button>
      </template>
    </PageToolbar>

    <EmptyState v-if="admin.loaded && !sites.length" kind="noRight">{{ t('admin.sharing.noSites') }}</EmptyState>
    <LoadingState v-if="state === 'loading'" />
    <ErrorState v-else-if="state === 'error'" @retry="fetchMatrix">{{ error }}</ErrorState>

    <template v-if="state === 'ready' && matrix">
      <InfoStrip v-if="!matrix.usesAreas" class="adm-area-note">{{ t('admin.rightsMatrix.fromPresets') }}</InfoStrip>
      <EmptyState v-if="!rows.length">{{ t('admin.rightsMatrix.empty') }}</EmptyState>
      <template v-else>
        <TableCount :shown="rows.length" :total="rows.length" />
        <div class="mod-table-wrap adm-matrix-wrap">
          <table class="mod-table adm-area-table adm-matrix">
            <caption class="visually-hidden">{{ t('admin.rightsMatrix.caption', { site: matrix.site.name }) }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('admin.col.account') }}</th>
                <th v-for="k in AREA_KEYS" :key="k" scope="col">{{ t('admin.area.' + k) }}</th>
                <th scope="col">{{ t('admin.rightsMatrix.manage') }}</th>
                <th scope="col">{{ t('admin.rightsMatrix.groups') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="r in rows" :key="r.id" class="mod-row">
                <th scope="row">
                  <button type="button" class="btn-link adm-matrix-user" :title="t('admin.rightsMatrix.openUser')" @click="emit('user', r.id)">{{ r.account }}</button>
                  <span v-if="r.name && r.name !== r.account" class="adm-block muted">{{ r.name }}</span>
                </th>
                <td v-for="k in AREA_KEYS" :key="k" :class="['adm-matrix-cell', 'is-' + r.cells[k].level.toLowerCase(), { 'is-implied': r.cells[k].implied }]">
                  {{ cellText(r.cells[k], t) }}
                </td>
                <td>{{ r.manage ? t('admin.rightsMatrix.yes') : '–' }}</td>
                <td class="adm-matrix-groups">
                  {{ groupList(r.groups, matrix.site.name) }}
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p class="muted adm-hint">{{ t('admin.sharing.impliedHint') }} {{ t('admin.rightsMatrix.sysAdmins') }}</p>
      </template>
    </template>
  </div>
</template>

<style scoped>
.adm-matrix-wrap {
  max-height: 70vh;
  overflow: auto;
}
/* the header row stays visible while the table scrolls */
.adm-matrix thead th {
  position: sticky;
  top: 0;
  z-index: 2;
  background: var(--surface);
  box-shadow: inset 0 -1px 0 var(--line);
}
.adm-matrix thead th:first-child {
  z-index: 3;
}
.adm-matrix-cell {
  white-space: nowrap;
}
.adm-matrix-cell.is-none {
  color: var(--text-muted);
}
.adm-matrix-cell.is-delete {
  font-weight: 600;
}
.adm-matrix-cell.is-implied {
  color: var(--text-muted);
  font-style: italic;
}
.adm-matrix-groups {
  min-width: 16rem;
  font-size: var(--font-xs);
  color: var(--text-muted);
}
</style>
