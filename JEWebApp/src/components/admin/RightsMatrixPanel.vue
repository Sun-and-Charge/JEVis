<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { linkSite } from '../../nav/useLinkedSite'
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

const site = ref<number | null>(null)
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
linkSite(
  () => site.value,
  (v) => (site.value = v),
  (choice) => (choice !== 'all' && sites.value.some((s) => s.id === choice) ? choice : site.value),
  (v) => v ?? undefined,
)

const rows = computed(() => matrixRows(matrix.value, locale.value))

onMounted(async () => {
  await admin.load()
  if (site.value == null && sites.value.length === 1) site.value = sites.value[0].id
})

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

    <fieldset class="mod-filters">
      <legend class="visually-hidden">{{ t('modules.filters') }}</legend>
      <div class="control">
        <label for="adm-matrix-site">{{ t('modules.site') }}</label>
        <select id="adm-matrix-site" v-model="site">
          <option :value="null" disabled>{{ t('admin.sharing.chooseSite') }}</option>
          <option v-for="s in sites" :key="s.id" :value="s.id">{{ s.name }}</option>
        </select>
      </div>
    </fieldset>

    <p v-if="admin.loaded && !sites.length" class="muted">{{ t('admin.sharing.noSites') }}</p>
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
    <div v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ error }}
      <button type="button" class="btn-link" @click="fetchMatrix">{{ t('modules.retry') }}</button>
    </div>

    <template v-if="state === 'ready' && matrix">
      <p v-if="!matrix.usesAreas" class="alert adm-area-note" role="status">{{ t('admin.rightsMatrix.fromPresets') }}</p>
      <p v-if="!rows.length" class="muted">{{ t('admin.rightsMatrix.empty') }}</p>
      <template v-else>
        <div class="edit-actions adm-left adm-matrix-export">
          <button type="button" class="edit-btn is-small adm-matrix-csv" :title="t('admin.rightsMatrix.csv')" :aria-label="t('admin.rightsMatrix.csv')" @click="exportCsv">CSV</button>
          <button type="button" class="edit-btn is-small adm-matrix-xlsx" :title="t('admin.rightsMatrix.xlsx')" :aria-label="t('admin.rightsMatrix.xlsx')" @click="exportXlsx">Excel</button>
        </div>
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
