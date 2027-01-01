<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import TableCount from '../components/page/TableCount.vue'
import { useSiteScope } from '../nav/useLinkedSite'
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { formatDateTime } from '../analysis/format'
import { loadReportDirectories, loadReports, type ReportConfig, type ReportDirectory, type ReportSummary } from '../api/reports'
import NewReportDialog from '../components/reports/NewReportDialog.vue'
import ReportDetails from '../components/reports/ReportDetails.vue'
import { useLoader } from '../iso/useLoader'
import { useNarrow } from '../modules/useNarrow'
import { runStatusDetail, runStatusKind, runStatusVariant } from '../reports/edit'
import { filterReports, groupReports, hasOutput, outputTime, parseReportId } from '../reports/reports'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/iso.css'
import '../styles/notes.css'
import '../styles/reports.css'

/*
 * Reports (W4.6, view only) like the Control Center's Report Plugin: the readable reports grouped by site on the
 * left, the selected report (?id=) with its outputs, downloads and PDF preview on the right. On phone width the
 * list comes first; selecting shows the report with a back button. Design system 6/7 (list and detail): page header
 * with "Neuer Bericht", info strip, count, status badges and empty/loading/error states.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const narrow = useNarrow()

const { data, state, reload } = useLoader(() => loadReports(auth.http))

const search = ref('')
const all = computed<ReportSummary[]>(() => data.value?.reports ?? [])
/* reports of the site chosen in the top bar (and below) */
const scope = useSiteScope()
const atSite = computed(() => all.value.filter((r) => scope.contains(r.site)))
const shown = computed(() => filterReports(atSite.value, search.value, locale.value))
const groups = computed(() => groupReports(shown.value, locale.value))

const selectedId = computed(() => parseReportId(route.query.id))
const selected = computed(() => (selectedId.value == null ? null : (all.value.find((r) => r.id === selectedId.value) ?? null)))

const formatTime = (ms: number) => formatDateTime(ms, locale.value)
const latestText = (r: ReportSummary) => (r.latest ? outputTime(r.latest.timestamp, formatTime) : t('reports.noOutput'))
const itemId = (id: number) => `report-item-${id}`

/* tender point 07: reports without output can be opened by those who may edit them */
const selectable = (r: ReportSummary) => hasOutput(r) || r.canWrite === true
const statusKind = (r: ReportSummary) => runStatusKind(r.status)
const statusTitle = (r: ReportSummary) => runStatusDetail(r.status, formatTime, (k, v) => t(k, v ?? {})) || undefined

/* "Neuer Bericht": the report folders the user may create in (none: no button) */
const directories = shallowRef<ReportDirectory[]>([])
const creating = ref(false)
onMounted(async () => {
  try {
    directories.value = await loadReportDirectories(auth.http)
  } catch {
    directories.value = []
  }
})
const readOnly = computed(() => !directories.value.length && !all.value.some((r) => r.canWrite))
const preferredSite = computed(() => (scope.choice.value === 'all' ? null : scope.choice.value))

/* after a finished request: the list again without the loading state (the details stay open) */
async function refreshQuietly() {
  try {
    data.value = await loadReports(auth.http)
  } catch {
    /* the next visit loads it */
  }
}

async function created(config: ReportConfig) {
  creating.value = false
  await router.push({ name: 'reportEdit', params: { id: String(config.id) } })
}

async function select(r: ReportSummary) {
  if (!selectable(r)) return
  await router.replace({ query: { ...route.query, id: String(r.id) } })
  if (narrow.value) {
    await nextTick()
    document.getElementById('report-detail-title')?.focus()
  }
}

async function back() {
  const previous = selectedId.value
  const query = { ...route.query }
  delete query.id
  await router.replace({ query })
  await nextTick()
  if (previous != null) document.getElementById(itemId(previous))?.focus()
}

const showList = computed(() => !narrow.value || selectedId.value == null)
const showDetail = computed(() => !narrow.value || selectedId.value != null)
/* design system 7 (list and detail): on wide screens the first report is selected, so the right side is never empty */
watch(
  () => (narrow.value || selectedId.value != null ? null : (groups.value.flatMap((g) => g.reports).find((r) => selectable(r)) ?? null)),
  (first) => {
    if (first) void router.replace({ query: { ...route.query, id: String(first.id) } })
  },
  { immediate: true },
)
</script>

<template>
  <section class="iso reports" aria-labelledby="reports-title">
    <PageHeader :title="t('modules.reports')" title-id="reports-title" :description="t('reports.description')">
      <template v-if="directories.length" #primary>
        <button type="button" class="btn btn-primary rep-new" @click="creating = true">{{ t('reports.create.button') }}</button>
      </template>
    </PageHeader>
    <InfoStrip v-if="readOnly" class="read-only">{{ t('reports.readOnly') }}</InfoStrip>

    <LoadingState v-if="state === 'loading' && !data" />
    <ErrorState v-else-if="state === 'error'" @retry="reload">{{ t('modules.loadError') }}</ErrorState>

    <EmptyState v-if="data && !all.length">
      {{ t('reports.empty') }}
      <template v-if="directories.length" #action><button type="button" class="btn btn-primary" @click="creating = true">{{ t('reports.create.button') }}</button></template>
    </EmptyState>
    <EmptyState v-else-if="data && !atSite.length">{{ t('modules.noneAtSite') }}</EmptyState>

    <div v-else-if="data" class="rep-layout" :class="{ 'is-narrow': narrow }">
      <nav v-if="showList" class="rep-side" :aria-label="t('reports.listLabel')">
        <div class="page-toolbar mod-filters rep-search">
          <div class="control search">
            <label for="reports-search">{{ t('modules.search') }}</label>
            <input id="reports-search" v-model="search" type="search" :placeholder="t('reports.searchPlaceholder')" />
          </div>
        </div>
        <TableCount class="mod-count" :shown="shown.length" :total="atSite.length" />
        <EmptyState v-if="!shown.length" kind="filtered">
          {{ t('reports.noMatch') }}
          <template #action><button type="button" class="btn btn-secondary rep-reset" @click="search = ''">{{ t('reports.resetSearch') }}</button></template>
        </EmptyState>
        <div v-for="g in groups" :key="g.key" class="rep-group">
          <h2 :id="'report-group-' + g.key" class="rep-group-title">{{ g.site ?? t('modules.noSite') }}</h2>
          <ul class="rep-list" :aria-labelledby="'report-group-' + g.key">
            <li v-for="r in g.reports" :key="r.id">
              <button
                :id="itemId(r.id)"
                type="button"
                class="rep-item"
                :class="{ 'is-selected': r.id === selectedId, 'is-empty': !hasOutput(r) }"
                :aria-current="r.id === selectedId ? 'true' : undefined"
                :disabled="!selectable(r)"
                @click="select(r)"
              >
                <span v-if="r.path" class="rep-item-path">{{ r.path }}</span>
                <span class="rep-item-name">{{ r.name }}</span>
                <span class="rep-item-meta">
                  {{ latestText(r) }}
                  <StatusBadge v-if="statusKind(r)" class="rep-status" :class="'is-' + statusKind(r)" :variant="runStatusVariant(statusKind(r)!)" :title="statusTitle(r)">
                    {{ t('reports.status.' + statusKind(r)) }}
                  </StatusBadge>
                </span>
              </button>
            </li>
          </ul>
        </div>
      </nav>

      <div v-if="showDetail" class="rep-main">
        <button v-if="narrow" type="button" class="btn btn-ghost btn-sm rep-back" @click="back">
          <span aria-hidden="true">‹ </span>{{ t('reports.back') }}
        </button>
        <ReportDetails v-if="selected" :key="selected.id" :report="selected" heading-id="report-detail-title" @changed="refreshQuietly" />
        <ErrorState v-else-if="selectedId != null" :retry="false" class="rep-missing">{{ t('reports.notFound') }}</ErrorState>
        <EmptyState v-else class="rep-placeholder">{{ t('reports.select') }}</EmptyState>
      </div>
    </div>

    <NewReportDialog v-if="creating" :directories="directories" :preferred-site="preferredSite" @close="creating = false" @created="created" />
  </section>
</template>
