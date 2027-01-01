<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadRegisters, type RegisterKind, type RegisterRow } from '../api/registers'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import KpiTile from '../components/page/KpiTile.vue'
import KpiTiles from '../components/page/KpiTiles.vue'
import LoadingState from '../components/page/LoadingState.vue'
import TableCount from '../components/page/TableCount.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import SiteSelect from '../components/page/SiteSelect.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import type { BadgeVariant } from '../components/page/badge'
import RegisterDetails from '../components/registers/RegisterDetails.vue'
import RegisterEditDialog from '../components/registers/RegisterEditDialog.vue'
import { sortRows, type ColumnContext, type SortDirection } from '../iso/columns'
import { useLoader } from '../iso/useLoader'
import { useNarrow } from '../modules/useNarrow'
import { useSingleSite } from '../nav/useSingleSite'
import { useNavigationStore } from '../stores/navigation'
import { groupSites, groupsOfSite } from '../registers/siteGroups'
import {
  loadColumnChoice,
  registerColumns,
  saveColumnChoice,
  toggleColumnChoice,
  visibleColumnIds,
  emptyChoice,
  type RegisterColumnDef,
  type RegisterEnv,
} from '../registers/columns'
import { registerCsv, registerCsvName } from '../registers/csv'
import { ALL, defaultFilter, filterRows, meterOptions, meterSummary, yearOptions, type RegisterFilter } from '../registers/filter'
import { verificationState } from '../registers/format'
import { useRegisterEditing } from '../registers/useRegisterEditing'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/iso.css'
import '../styles/registers.css'
import '../styles/edit.css'

/*
 * Meters, base data and equipment (W4.3, view only): a single-site page (design system 5; the site select replaces
 * the former tabs per site), one tab per group of the site (meter directories, base data folders, equipment
 * classes), a sortable table with column chooser
 * (cards on phone width), search, the meter filters and key figures of the Control Center, CSV export of the
 * visible columns and a detail panel per row. E5: "Neu" per group, "Bearbeiten" / "Löschen" / "Zählerwechsel" in the
 * details of meters and equipment, as far as the rights of the list allow.
 */

const props = defineProps<{ kind: RegisterKind }>()
const { t, te, locale } = useI18n()
const auth = useAuthStore()
const narrow = useNarrow()

const { data, state, reload } = useLoader(() => loadRegisters(auth.http, props.kind, locale.value))

const filter = reactive<RegisterFilter>(defaultFilter(null))
const selected = ref<string | null>(null)
const choice = ref(loadColumnChoice(props.kind))
const sortId = ref<string | null>(null)
const sortDir = ref<SortDirection>('asc')
const expanded = ref(new Set<number>())

const {
  editable,
  writable,
  editing,
  deleting,
  deleteError,
  deleteBusy,
  message,
  openCreate,
  openEdit,
  close: closeEdit,
  onSaved,
  askDelete,
  confirmDelete,
  cancelDelete,
} = useRegisterEditing(
  () => props.kind,
  data,
  reload,
  (id) => {
    expanded.value = new Set([...expanded.value, id])
  },
)

/* the year of "due until end of" starts with the server's year, once per kind */
let yearSet = false

/* the same view serves all three routes: start over on a new kind; names come in the UI language */
watch(
  () => props.kind,
  (kind) => {
    data.value = null
    yearSet = false
    Object.assign(filter, defaultFilter(null))
    selected.value = null
    choice.value = loadColumnChoice(kind)
    sortId.value = null
    expanded.value = new Set()
    editing.value = null
    deleting.value = null
    message.value = null
    reload()
  },
)
watch(locale, () => reload())

watch(data, (d) => {
  if (d && !yearSet) {
    yearSet = true
    filter.year = defaultFilter(d.today).year
  }
})

const allGroups = computed(() => data.value?.groups ?? [])
const nav = useNavigationStore()
/* groups with a site make this a single-site page; equipment classes (no site) are shown all */
const bySite = computed(() => allGroups.value.some((g) => g.site))
const offered = computed(() => groupSites(allGroups.value, nav.data, locale.value))
const { site, options: siteOptions } = useSingleSite(() => offered.value)
/* the groups of the chosen site; groups without a site belong to none and are shown with every site */
const groups = computed(() => (bySite.value ? groupsOfSite(allGroups.value, site.value) : allGroups.value))
watch(site, () => {
  selected.value = null
})
const groupName = (g: { name: string }) => g.name || t('registers.noSite')
const group = computed(() => groups.value.find((g) => g.key === selected.value) ?? groups.value[0] ?? null)
const meters = computed(() => props.kind === 'meters')
const today = computed(() => data.value?.today ?? new Date().toISOString().slice(0, 10))

const env = computed<RegisterEnv>(() => ({ locale: locale.value, today: today.value, t: (k: string) => t(k), te: (k: string) => te(k) }))
const ctx = computed<ColumnContext>(() => ({ locale: locale.value, t: t as ColumnContext['t'] }))

const columns = computed(() => registerColumns(props.kind, group.value, env.value))
const visibleIds = computed(() => visibleColumnIds(columns.value, choice.value))
const visible = computed(() => columns.value.filter((c) => visibleIds.value.includes(c.id)))

const allRows = computed(() => group.value?.rows ?? [])
const rows = computed(() => filterRows(allRows.value, filter, columns.value, env.value, meters.value))
const sorted = computed(() =>
  sortRows(
    rows.value,
    columns.value.find((c) => c.id === sortId.value),
    sortDir.value,
    ctx.value,
  ),
)
const options = computed(() => meterOptions(allRows.value, env.value))
const summary = computed(() => meterSummary(rows.value, filter.year, env.value))
const years = computed(() => yearOptions(defaultFilter(data.value?.today).year))

/* a new tab has other media, types and locations */
watch(
  () => group.value?.key,
  () => {
    filter.medium = ALL
    filter.type = ALL
    filter.location = ALL
    expanded.value = new Set()
  },
)

const title = computed(() => t('modules.' + props.kind))

function selectTab(key: string) {
  selected.value = key
}

function onTabKey(event: KeyboardEvent, index: number) {
  const list = groups.value
  let next = -1
  if (event.key === 'ArrowRight') next = (index + 1) % list.length
  else if (event.key === 'ArrowLeft') next = (index - 1 + list.length) % list.length
  else if (event.key === 'Home') next = 0
  else if (event.key === 'End') next = list.length - 1
  if (next < 0) return
  event.preventDefault()
  selectTab(list[next].key)
  const tab = document.getElementById(tabId(list[next].key))
  tab?.focus()
}

const tabId = (key: string) => `reg-${props.kind}-tab-${key}`
const panelId = computed(() => `reg-${props.kind}-panel`)

function toggle(column: RegisterColumnDef) {
  choice.value = toggleColumnChoice(choice.value, column, visibleIds.value.includes(column.id))
  saveColumnChoice(props.kind, choice.value)
}

function resetColumns() {
  choice.value = emptyChoice()
  saveColumnChoice(props.kind, choice.value)
}

function sortBy(id: string) {
  if (sortId.value === id) sortDir.value = sortDir.value === 'asc' ? 'desc' : 'asc'
  else {
    sortId.value = id
    sortDir.value = 'asc'
  }
}

function ariaSort(id: string): 'ascending' | 'descending' | 'none' {
  if (sortId.value !== id) return 'none'
  return sortDir.value === 'asc' ? 'ascending' : 'descending'
}

function toggleRow(id: number) {
  const next = new Set(expanded.value)
  if (!next.delete(id)) next.add(id)
  expanded.value = next
}

const cell = (c: RegisterColumnDef, row: RegisterRow) => c.text(row, ctx.value)
const badge = (c: RegisterColumnDef, row: RegisterRow) => c.badge?.(row) ?? null
/* verification: overdue = warn, due soon = info (design system 11) */
const BADGES: Record<string, BadgeVariant> = { overdue: 'warn', dueSoon: 'info', ok: 'ok' }
const badgeVariant = (state: string) => BADGES[state] ?? 'neutral'
const listNote = (list: readonly { name: string; count: number }[]) => list.map((m) => `${m.name} ${m.count}`).join(' · ')
/* overdue verification: marked also when its column is hidden */
const rowClass = (row: RegisterRow) => (meters.value && verificationState(row, today.value) === 'overdue' ? 'is-overdue' : undefined)

function exportCsv() {
  const csv = registerCsv(visible.value, sorted.value, locale.value)
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' }))
  const a = document.createElement('a')
  a.href = url
  a.download = registerCsvName(title.value, groups.value.length > 1 && group.value ? groupName(group.value) : null)
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  try {
    a.click()
  } finally {
    a.remove()
    setTimeout(() => URL.revokeObjectURL(url), 30_000)
  }
}

const id = (suffix: string) => `reg-${props.kind}-${suffix}`
/* objects of this kind are not edited here, but values can be entered (base data) */
const anyEnter = computed(() => groups.value.some((g) => g.rows.some((r) => r.canEnter === true)))
const showDetails = (row: RegisterRow) => t('modules.showDetails', { title: row.name })
</script>

<template>
  <section class="iso registers" :aria-labelledby="id('title')">
    <PageHeader :title="title" :title-id="id('title')" :description="t('registers.description.' + kind)">
      <template v-if="data && group" #actions>
        <button
          type="button"
          class="btn btn-secondary reg-export"
          :disabled="!rows.length"
          :aria-label="t('registers.export.csvLabel', { name: groupName(group) })"
          @click="exportCsv"
        >
          {{ t('registers.export.button') }}
        </button>
      </template>
      <template v-if="data && group && editable && group.canCreate" #primary>
        <button type="button" class="btn btn-primary reg-new" :aria-label="t('registerEdit.newLabel.' + kind, { group: groupName(group) })" @click="openCreate(group)">
          {{ t('registerEdit.newButton.' + kind) }}
        </button>
      </template>
    </PageHeader>
    <InfoStrip v-if="data && !writable" class="read-only">{{ anyEnter ? t('registers.enterHint') : t('registers.readOnly') }}</InfoStrip>
    <p v-if="message" class="alert edit-result reg-message" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">
      {{ message.text }}
    </p>

    <LoadingState v-if="state === 'loading' && !data" />
    <ErrorState v-else-if="state === 'error'" @retry="reload">{{ t('modules.loadError') }}</ErrorState>

    <EmptyState v-if="data && !allGroups.length">{{ t('registers.empty') }}</EmptyState>
    <template v-else-if="data">
      <PageToolbar :label="t('modules.filters')">
        <SiteSelect v-if="bySite && site != null" :id="id('site')" v-model="site" :options="siteOptions" />
        <template v-if="group">
          <div class="control search">
            <label :for="id('search')">{{ t('modules.search') }}</label>
            <input :id="id('search')" v-model="filter.text" type="search" :placeholder="t('registers.searchPlaceholder.' + kind)" />
          </div>
          <template v-if="meters">
            <div v-if="options.media.length > 1" class="control">
              <label :for="id('medium')">{{ t('registers.col.medium') }}</label>
              <select :id="id('medium')" v-model="filter.medium">
                <option :value="ALL">{{ t('iso.filter.all') }}</option>
                <option v-for="m in options.media" :key="m" :value="m">{{ m }}</option>
              </select>
            </div>
            <div v-if="options.types.length" class="control">
              <label :for="id('type')">{{ t('registers.filter.type') }}</label>
              <select :id="id('type')" v-model="filter.type">
                <option :value="ALL">{{ t('iso.filter.all') }}</option>
                <option v-for="m in options.types" :key="m" :value="m">{{ m }}</option>
              </select>
            </div>
            <div v-if="options.locations.length" class="control">
              <label :for="id('location')">{{ t('registers.filter.location') }}</label>
              <select :id="id('location')" v-model="filter.location">
                <option :value="ALL">{{ t('iso.filter.all') }}</option>
                <option v-for="m in options.locations" :key="m" :value="m">{{ m }}</option>
              </select>
            </div>
            <div class="control reg-overdue">
              <label :for="id('year')">{{ t('registers.filter.verification') }}</label>
              <div class="reg-overdue-row">
                <label class="reg-check">
                  <input v-model="filter.overdueOnly" type="checkbox" />
                  {{ t('registers.filter.overdue') }}
                </label>
                <select :id="id('year')" v-model.number="filter.year">
                  <option v-for="y in years" :key="y" :value="y">{{ y }}</option>
                </select>
              </div>
            </div>
          </template>
        </template>
        <template v-if="group" #end>
          <details class="iso-columns">
            <summary>{{ t('iso.columns.title') }}</summary>
            <div class="iso-columns-panel">
              <fieldset>
                <legend class="visually-hidden">{{ t('iso.columns.title') }}</legend>
                <label v-for="c in columns" :key="c.id">
                  <input
                    type="checkbox"
                    :checked="visibleIds.includes(c.id)"
                    :disabled="visibleIds.length === 1 && visibleIds.includes(c.id)"
                    @change="toggle(c)"
                  />
                  {{ c.label }}
                </label>
              </fieldset>
              <button type="button" class="btn btn-ghost btn-sm" @click="resetColumns">{{ t('iso.columns.reset') }}</button>
            </div>
          </details>
        </template>
      </PageToolbar>

      <EmptyState v-if="!group">{{ t('modules.noneAtSite') }}</EmptyState>
      <template v-else>
        <div v-if="groups.length > 1" class="reg-tabs" role="tablist" :aria-label="t('registers.groups')">
          <button
            v-for="(g, i) in groups"
            :id="tabId(g.key)"
            :key="g.key"
            type="button"
            role="tab"
            class="reg-tab"
            :aria-selected="g.key === group.key"
            :aria-controls="panelId"
            :tabindex="g.key === group.key ? 0 : -1"
            @click="selectTab(g.key)"
            @keydown="onTabKey($event, i)"
          >
            {{ groupName(g) }} <span class="reg-tab-count">{{ g.rows.length }}</span>
          </button>
        </div>

        <div :id="panelId" :role="groups.length > 1 ? 'tabpanel' : undefined" :aria-labelledby="groups.length > 1 ? tabId(group.key) : undefined">
          <KpiTiles v-if="meters" class="iso-stats" :label="t('registers.summary.title')">
            <KpiTile :label="t('registers.summary.total')" :value="summary.total" />
            <KpiTile
              class="reg-overdue-tile"
              :label="t('registers.summary.overdue', { year: filter.year })"
              :value="summary.overdue"
              :variant="summary.overdue > 0 ? 'warn' : 'neutral'"
              selectable
              :pressed="filter.overdueOnly"
              @select="filter.overdueOnly = !filter.overdueOnly"
            />
            <KpiTile
              v-if="summary.perMedium.length"
              :label="t('registers.summary.perMedium')"
              :value="summary.perMedium.length"
              :unit="t('registers.summary.media', summary.perMedium.length)"
              :note="listNote(summary.perMedium)"
            />
            <KpiTile
              v-if="summary.perType.length"
              :label="t('registers.summary.perType')"
              :value="summary.perType.length"
              :unit="t('registers.summary.types', summary.perType.length)"
              :note="listNote(summary.perType)"
            />
          </KpiTiles>

          <TableCount v-if="allRows.length" :shown="rows.length" :total="allRows.length" />

          <EmptyState v-if="!allRows.length">{{ t('registers.emptyGroup') }}</EmptyState>
          <EmptyState v-else-if="!rows.length" kind="filtered">{{ t('registers.noMatch') }}</EmptyState>

          <ul v-else-if="narrow" class="mod-cards">
            <li v-for="row in sorted" :key="row.id" class="mod-card" :class="rowClass(row)">
              <h2>{{ row.name }}</h2>
              <dl class="mod-dl">
                <template v-for="c in visible.filter((v) => v.id !== 'name')" :key="c.id">
                  <dt>{{ c.label }}</dt>
                  <dd>
                    <StatusBadge v-if="badge(c, row)" :variant="badgeVariant(badge(c, row)!)">{{ cell(c, row) }}</StatusBadge>
                    <template v-else>{{ cell(c, row) || t('modules.none') }}</template>
                  </dd>
                </template>
              </dl>
              <button
                type="button"
                class="mod-toggle"
                :aria-expanded="expanded.has(row.id)"
                :aria-controls="id('c-' + row.id)"
                :aria-label="showDetails(row)"
                @click="toggleRow(row.id)"
              >
                <span class="chevron" aria-hidden="true">›</span>{{ t('modules.details') }}
              </button>
              <div v-if="expanded.has(row.id)" :id="id('c-' + row.id)" class="mod-details">
                <RegisterDetails
                  :kind="kind"
                  :row="row"
                  :columns="group.columns"
                  :today="today"
                  @changed="reload"
                  @edit="openEdit(group, row)"
                  @remove="askDelete(row)"
                />
              </div>
            </li>
          </ul>

          <div v-else class="mod-table-wrap">
            <table class="mod-table iso-table">
              <caption class="visually-hidden">{{ groupName(group) }}</caption>
              <thead>
                <tr>
                  <th scope="col" class="iso-toggle-col"><span class="visually-hidden">{{ t('modules.details') }}</span></th>
                  <th v-for="c in visible" :key="c.id" scope="col" :aria-sort="ariaSort(c.id)" :class="{ num: c.numeric }">
                    <button type="button" class="iso-sort" @click="sortBy(c.id)">
                      {{ c.label }}<span class="iso-sort-mark" aria-hidden="true">{{ sortId === c.id ? (sortDir === 'asc' ? '▲' : '▼') : '' }}</span>
                    </button>
                  </th>
                </tr>
              </thead>
              <tbody>
                <template v-for="row in sorted" :key="row.id">
                  <tr class="mod-row" :class="rowClass(row)" @click="toggleRow(row.id)">
                    <td class="iso-toggle-col">
                      <button
                        type="button"
                        class="mod-toggle"
                        :aria-expanded="expanded.has(row.id)"
                        :aria-controls="id('d-' + row.id)"
                        :aria-label="showDetails(row)"
                        :title="showDetails(row)"
                        @click.stop="toggleRow(row.id)"
                      >
                        <span class="chevron" aria-hidden="true">›</span>
                      </button>
                    </td>
                    <td v-for="c in visible" :key="c.id" :class="{ nowrap: c.nowrap, num: c.numeric, 'iso-text': !c.nowrap && !c.numeric }">
                      <StatusBadge v-if="badge(c, row)" :variant="badgeVariant(badge(c, row)!)">{{ cell(c, row) }}</StatusBadge>
                      <template v-else>{{ cell(c, row) }}</template>
                    </td>
                  </tr>
                  <tr v-if="expanded.has(row.id)" :id="id('d-' + row.id)" class="mod-detail">
                    <td :colspan="visible.length + 1">
                      <RegisterDetails
                        :kind="kind"
                        :row="row"
                        :columns="group.columns"
                        :today="today"
                        @changed="reload"
                        @edit="openEdit(group, row)"
                        @remove="askDelete(row)"
                      />
                    </td>
                  </tr>
                </template>
              </tbody>
            </table>
          </div>
        </div>
      </template>
    </template>

    <RegisterEditDialog
      v-if="editing && editable"
      :key="editing.row ? 'e' + editing.row.id : 'n' + editing.group.key"
      :kind="editable"
      :group="editing.group"
      :row="editing.row"
      @close="closeEdit"
      @saved="onSaved"
      @changed="reload"
    />
    <ConfirmDialog
      v-if="deleting"
      :title="t('registerEdit.deleteTitle.' + kind)"
      :message="t('registerEdit.deleteQuestion', { name: deleting.name })"
      :confirm-label="t('registerEdit.delete')"
      :busy="deleteBusy"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="cancelDelete"
    />
  </section>
</template>
