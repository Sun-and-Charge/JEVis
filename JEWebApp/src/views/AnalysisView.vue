<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { loadAnalysis, loadAnalysisData, loadExpectedBand, loadPreviewData, type AnalysisConfig, type AnalysisData } from '../api/analysis'
import { historyDefinition, rowAnalysisConfig } from '../dashboard/history'
import type { ExpectedBandState } from '../analysis/expected'
import { HttpError } from '../api/http'
import { modelsForRows, type RegressionModelInfo } from '../api/regressionModels'
import '../analysis/echarts'
import { buildChartViews, type ChartView, type RowView } from '../analysis/model'
import { editableRowNote, type NotePoint } from '../analysis/notes'
import { formatDateTime, formatNumber } from '../analysis/format'
import type { RowNote, RowTimeOffset } from '../api/analysis'
import type { SavedValue, EntryInfo } from '../api/entry'
import EditDialog from '../components/edit/EditDialog.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import EntryDialog from '../components/edit/EntryDialog.vue'
import NoteDialog from '../components/edit/NoteDialog.vue'
import { formatEntryTime } from '../edit/entry'
import type { OptionContext } from '../analysis/options'
import { browserTimeZone, dataRequest, settingsFromQuery, viewDefaults, settingsToQuery, shiftRange, type AnalysisSettings } from '../analysis/settings'
import AnalysisChart from '../components/analysis/AnalysisChart.vue'
import AnalysisToolbar from '../components/analysis/AnalysisToolbar.vue'
import AnalysisEditPanel from '../components/analysis/edit/AnalysisEditPanel.vue'
import AnalysisNameDialog from '../components/analysis/edit/AnalysisNameDialog.vue'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import { useAnalysisEditing } from '../analysis/useAnalysisEditing'
import { i18nTagName, type EditableNote } from '../notes/notes'
import '../styles/edit.css'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'

/** `row` (tender point 06, route rowAnalysis, id 0): an unsaved analysis of that object's attribute (query `attribute`,
 * `name`), shown with the preview data; "Speichern unter" stores it */
const props = defineProps<{ id: number; row?: number }>()
const { t, te, locale } = useI18n()
const auth = useAuthStore()
const nav = useNavigationStore()
const route = useRoute()
const router = useRouter()

const config = shallowRef<AnalysisConfig | null>(null)
const data = shallowRef<AnalysisData | null>(null)
const configState = ref<'loading' | 'ready' | 'error' | 'notFound'>('loading')
const dataState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
let configSeq = 0
let dataSeq = 0

const title = computed(() => (config.value ? config.value.names?.[locale.value] || config.value.name : ''))
const settings = computed<AnalysisSettings>(() => settingsFromQuery(route.query, viewDefaults(config.value)))
/** compares settings without object identity (the query object changes on every navigation) */
const settingsKey = computed(() => JSON.stringify(settingsToQuery(settings.value)))

async function fetchConfig() {
  const seq = ++configSeq
  configState.value = 'loading'
  config.value = null
  data.value = null
  dataState.value = 'idle'
  try {
    const result = props.row ? unsavedRowConfig(props.row) : await loadAnalysis(auth.http, props.id)
    if (seq !== configSeq) return
    config.value = result
    configState.value = 'ready'
  } catch (e) {
    if (seq !== configSeq) return
    configState.value = e instanceof HttpError && (e.status === 404 || e.status === 403) ? 'notFound' : 'error'
  }
}

function unsavedRowConfig(row: number): AnalysisConfig {
  const one = (v: unknown) => (Array.isArray(v) ? v[0] : v)
  const attribute = String(one(route.query.attribute) || 'Value')
  const name = String(one(route.query.name) || '') || t('analysis.unsavedRow', { id: row })
  return rowAnalysisConfig({ objectId: row, attribute, name }, name)
}
const unsaved = computed(() => !!props.row)

/** settings of the last data request (leaving edit mode reloads the data when the toolbar changed meanwhile) */
let fetchedKey = ''

async function fetchData() {
  if (!config.value) return
  fetchedKey = settingsKey.value
  const seq = ++dataSeq
  dataState.value = 'loading'
  try {
    const request = { ...dataRequest(settings.value, browserTimeZone()), lang: locale.value }
    const result = unsaved.value
      ? await loadPreviewData(auth.http, historyDefinition({ ...config.value, name: title.value }), request)
      : await loadAnalysisData(auth.http, props.id, request)
    if (seq !== dataSeq) return
    data.value = result
    dataState.value = 'ready'
  } catch {
    if (seq !== dataSeq) return
    dataState.value = 'error'
  }
}

watch(() => [props.id, props.row, unsaved.value ? route.query.attribute : null] as const, fetchConfig, { immediate: true })
watch([config, settingsKey], () => {
  // while editing, the preview of the draft is loaded instead (the saved data stays for "Verwerfen")
  if (!ed.editing.value) void fetchData()
})

/* ---- E3: edit mode ---- */

const ed = useAnalysisEditing({
  id: () => props.id,
  config,
  data,
  title,
  request: () => dataRequest(settings.value, browserTimeZone()),
  settingsKey,
  replaceConfig: (next) => {
    configSeq++
    config.value = next
    configState.value = 'ready'
  },
})
/* the unsaved row view sets its config synchronously during setup, before the watcher above exists: load once now */
if (config.value && !ed.editing.value) void fetchData()
const {
  editing,
  draft,
  dirty,
  problems,
  busy: editBusy,
  canEdit,
  canWrite,
  canDelete,
  canSaveAs,
  previewState,
  result,
  leaveAsk,
  saveAs,
  saveAsError,
  overwrite,
  deleting,
  deleteError,
  conflictOpen,
} = ed

onMounted(() => void nav.loadDirectories())

watch(editing, (now, was) => {
  if (was && !now && fetchedKey !== settingsKey.value) void fetchData()
})

/*
 * "Neue Analyse" of the navigation opens the new analysis with ?edit=1. The route query changes before the id prop
 * (the prop follows with the next render), so edit mode starts only once the loaded analysis is the one of the route;
 * otherwise the analysis that was open before would be edited (and saved) instead of the new one.
 */
watch(
  () => [configState.value, config.value?.id, props.id, route.query.edit, nav.directories] as const,
  ([state, loadedId, id, edit, directories]) => {
    if (state !== 'ready' || loadedId !== id || edit !== '1' || directories === null || editing.value) return
    const query = { ...route.query }
    delete query.edit
    void router.replace({ query })
    ed.start()
  },
  { immediate: true },
)

function onFilter(chartId: number, column: string, text: string) {
  if (editing.value) ed.setFilterText(chartId, column, text)
}

function applySettings(next: AnalysisSettings) {
  router.replace({ query: settingsToQuery(next) })
}

const range = computed(() => {
  const answer = ed.shownData.value
  if (!answer) return null
  const from = Date.parse(answer.from)
  const to = Date.parse(answer.to)
  return Number.isNaN(from) || Number.isNaN(to) ? null : { from: new Date(from), to: new Date(to) }
})

function shift(direction: -1 | 1) {
  if (!range.value) return
  const next = shiftRange(settings.value.timeFrame, range.value.from, range.value.to, direction)
  applySettings({ ...settings.value, timeFrame: 'CUSTOM', from: next.from, to: next.to })
}

const ctx = computed<OptionContext>(() => ({
  locale: locale.value,
  labels: {
    noData: t('analysis.state.noData'),
    noPermission: t('analysis.state.noPermission'),
    error: t('analysis.state.error'),
    count: t('analysis.count'),
    note: t('notes.note'),
    model: t('analysis.regression.model'),
    expected: t('analysis.band.expected'),
    corrected: t('corrections.marker.text'),
  },
  tagName: i18nTagName(t, te),
  /* sorted values: load duration curve with an hours axis */
  duration: settings.value.manipulation.startsWith('SORTED') ? { label: t('analysis.duration') } : undefined,
}))

/* while editing: the draft and its preview data */
const shown = computed(() => ed.shownConfig.value)
/** legend hint of a shifted row, e.g. "-1 Jahr" */
const offsetName = (o: RowTimeOffset) => `${o.amount > 0 ? '+' : ''}${o.amount} ${t('analysis.offsetUnits.' + o.unit, Math.abs(o.amount))}`
const charts = computed<ChartView[]>(() => (shown.value ? buildChartViews(shown.value, ed.shownData.value, t('analysis.state.noAccess'), offsetName) : []))

/* item 04 A: regression models whose target, driver or output rows are shown (model panel, "Als Modell speichern") */
const models = shallowRef<RegressionModelInfo[]>([])
const modelRowsKey = computed(() => [...new Set(charts.value.flatMap((c) => c.rows.flatMap((r) => (r.objectId ? [r.objectId] : []))))].sort((a, b) => a - b).join(','))
let modelSeq = 0
/** a model was created or recalculated: new rows exist (reload the analysis data too, the rows may be shown) */
function onModelsChanged() {
  void fetchModels()
  void fetchData()
}
async function fetchModels() {
  const seq = ++modelSeq
  const ids = modelRowsKey.value ? modelRowsKey.value.split(',').map(Number) : []
  try {
    const result = await modelsForRows(auth.http, ids, locale.value)
    if (seq === modelSeq) models.value = result
  } catch {
    if (seq === modelSeq) models.value = []
  }
}
watch(modelRowsKey, () => void fetchModels(), { immediate: true })

/** consecutive pies / tables side by side (horizontalPies / horizontalTables of the analysis) */
const blocks = computed(() => {
  const result: { key: string; columns: number; charts: ChartView[] }[] = []
  const pies = Math.max(1, shown.value?.horizontalPies ?? 1)
  const tables = Math.max(1, shown.value?.horizontalTables ?? 1)
  for (const chart of charts.value) {
    const columns = chart.kind === 'pie' ? pies : chart.kind === 'table' ? tables : 1
    const last = result[result.length - 1]
    if (columns > 1 && last && last.columns === columns && last.charts[0].kind === chart.kind && last.charts.length < columns) {
      last.charts.push(chart)
    } else {
      result.push({ key: 'c' + chart.id, columns, charts: [chart] })
    }
  }
  return result.map((b) => ({ ...b, columns: Math.min(b.columns, b.charts.length) }))
})

const perScreen = computed(() => Math.min(6, Math.max(1, Math.round(shown.value?.chartsPerScreen || 1))))

/** fixed height of a chart in the configuration (autoSize off) */
function chartStyle(chart: ChartView) {
  return shown.value && !shown.value.autoSize && chart.height > 0 ? { '--chart-h': `${chart.height}px` } : undefined
}

/** data or preview request running */
const busy = computed(() => (editing.value ? previewState.value === 'loading' : dataState.value === 'loading'))

const from = computed(() => range.value?.from.getTime() ?? null)
const to = computed(() => range.value?.to.getTime() ?? null)

/* ---- E1: notes from the chart, manual values ---- */

type NoteDialogState =
  | { kind: 'new'; rowId: number; rowName: string; timestamp: number }
  | { kind: 'edit'; note: EditableNote; rowName: string }
  | { kind: 'pick'; point: NotePoint }
const noteDialog = ref<NoteDialogState | null>(null)
const entryDialog = ref<{ rowId: number; rowName: string } | null>(null)
const message = ref<string | null>(null)
const tagName = computed(() => i18nTagName(t, te))

const toEditable = (n: RowNote): EditableNote => ({
  id: n.id!,
  timestamp: n.timestamp,
  text: n.text,
  tags: n.tags,
  version: n.version ?? null,
  canEdit: n.canEdit === true,
  canDelete: n.canDelete === true,
})

function onNote(point: NotePoint) {
  message.value = null
  const editable = point.notes.filter(editableRowNote)
  if (!point.notes.length) {
    if (point.canAddNote) noteDialog.value = { kind: 'new', rowId: point.objectId, rowName: point.rowName, timestamp: point.timestamp }
  } else if (point.notes.length === 1 && editable.length === 1) {
    noteDialog.value = { kind: 'edit', note: toEditable(editable[0]), rowName: point.rowName }
  } else {
    noteDialog.value = { kind: 'pick', point }
  }
}

function pickEdit(point: NotePoint, n: RowNote) {
  noteDialog.value = { kind: 'edit', note: toEditable(n), rowName: point.rowName }
}

function pickNew(point: NotePoint) {
  noteDialog.value = { kind: 'new', rowId: point.objectId, rowName: point.rowName, timestamp: point.timestamp }
}

function onAddNote(row: RowView) {
  if (typeof row.objectId !== 'number') return
  message.value = null
  noteDialog.value = { kind: 'new', rowId: row.objectId, rowName: row.name, timestamp: Date.now() }
}

function onEntry(row: RowView) {
  if (typeof row.objectId !== 'number') return
  message.value = null
  entryDialog.value = { rowId: row.objectId, rowName: row.name }
}

function noteDone(text: string) {
  noteDialog.value = null
  message.value = text
  void fetchData()
}

function entrySaved(result: SavedValue, info: EntryInfo) {
  entryDialog.value = null
  const value = formatNumber(result.value, locale.value, { min: 0, max: 6 }) + (info.unit ? ' ' + info.unit : '')
  message.value = t('entry.saved', { value, time: formatEntryTime(result.timestamp, info.mode, locale.value, info.timeZone) })
  void fetchData()
}

const pickTime = (ms: number) => formatDateTime(ms, locale.value)

/* ---- expected band per row ("Erwartungsbereich", docs/WEB-API.md "Anomaly detection") ----
 * a view option of the saved analysis: not stored, reset when the analysis changes, reloaded with the time frame /
 * aggregation; not offered while editing (the unsaved preview has no band) */
const bands = shallowRef<Record<string, ExpectedBandState>>({})
/** request number per row key: only the newest answer of a row is taken (also after off / on) */
const bandRequests = new Map<string, number>()
let bandSeq = 0

function setBand(key: string, state: ExpectedBandState | null) {
  const next = { ...bands.value }
  if (state) next[key] = state
  else delete next[key]
  bands.value = next
}

async function fetchBand(key: string) {
  const seq = ++bandSeq
  bandRequests.set(key, seq)
  setBand(key, { state: 'loading' })
  const current = () => bandRequests.get(key) === seq && !!bands.value[key]
  try {
    const band = await loadExpectedBand(auth.http, props.id, dataRequest(settings.value, browserTimeZone()), key)
    if (current()) setBand(key, { state: 'ready', band })
  } catch {
    if (current()) setBand(key, { state: 'error' })
  }
}

function onBand(row: RowView) {
  if (editing.value || unsaved.value) return
  if (bands.value[row.key]) setBand(row.key, null)
  else void fetchBand(row.key)
}

function clearBands() {
  bandRequests.clear()
  bands.value = {}
}

watch(config, clearBands)
watch(settingsKey, () => {
  if (!editing.value) for (const key of Object.keys(bands.value)) void fetchBand(key)
})
watch(editing, (now) => {
  if (now) clearBands()
})
</script>

<template>
  <section class="analysis" :class="{ 'is-editing': editing }" :style="{ '--per-screen': perScreen }" aria-labelledby="an-title">
    <LoadingState v-if="configState === 'loading'" kind="chart" />
    <ErrorState v-else-if="configState !== 'ready'" :retry="configState === 'error'" @retry="fetchConfig">
      {{ configState === 'notFound' ? t('analysis.notFound') : t('analysis.loadError') }}
    </ErrorState>

    <template v-else-if="config">
      <!-- design system 7 (viewer): title, period control and "Bearbeiten" in the header -->
      <div class="an-top">
        <PageHeader :title="title" title-id="an-title">
          <template v-if="unsaved" #below><span class="muted an-unsaved">{{ t('analysis.unsaved') }}</span></template>
          <template v-if="canEdit && !editing" #actions>
            <button type="button" class="btn btn-secondary an-edit" :aria-label="t('analysisEdit.editLabel', { name: title })" @click="ed.start()">
              <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M3 13l1-3.5L10.5 3 13 5.5 6.5 12zM9.5 4l2.5 2.5" /></svg>
              {{ t('analysisEdit.edit') }}
            </button>
          </template>
        </PageHeader>
        <AnalysisToolbar :settings="settings" :range="range" :busy="busy" @change="applySettings" @shift="shift" />
      </div>

      <div class="layout" :class="{ 'is-editing': editing }">
        <div class="main-col">
          <div class="status" role="status">
            <span v-if="busy" class="loading"><span class="bar" aria-hidden="true" />{{ t('analysis.updating') }}</span>
          </div>
          <ErrorState v-if="!editing && dataState === 'error'" @retry="fetchData">{{ t('analysis.dataError') }}</ErrorState>

          <p v-if="message" class="alert alert-ok edit-result analysis-message" role="status">{{ message }}</p>
          <p v-if="result" class="alert edit-result analysis-edit-result" :class="result.ok ? 'alert-ok' : 'alert-error'" role="status">{{ result.text }}</p>
          <EmptyState v-if="!charts.length">{{ t('analysis.noCharts') }}</EmptyState>
          <div class="charts" :class="{ stale: busy }">
            <div v-for="block in blocks" :key="block.key" class="block" :style="{ '--columns': block.columns }">
              <AnalysisChart
                v-for="chart in block.charts"
                :key="chart.id"
                :style="chartStyle(chart)"
                :chart="chart"
                :ctx="ctx"
                :from="from"
                :to="to"
                :export-name="title"
                :bands="editing || unsaved ? undefined : bands"
                :models="editing ? undefined : models"
                :aggregation="settings.aggregation"
                :time-zone="browserTimeZone()"
                @models-changed="onModelsChanged"
                @band="onBand"
                @note="onNote"
                @add-note="onAddNote"
                @entry="onEntry"
                @filter="(column: string, text: string) => onFilter(chart.id, column, text)"
              />
            </div>
          </div>
        </div>
        <AnalysisEditPanel
          v-if="editing && draft"
          :draft="draft"
          :problems="problems"
          :can-write="canWrite"
          :can-delete="canDelete"
          :can-save-as="canSaveAs"
          :dirty="dirty"
          :busy="editBusy"
          :error="ed.error.value"
          :messages="ed.messages.value"
          :preview-state="previewState"
          :preview-messages="ed.previewMessages.value"
          @save="ed.save()"
          @save-as="ed.openSaveAs()"
          @discard="ed.discard()"
          @remove="ed.askDelete()"
        />
      </div>
    </template>

    <!-- E3 dialogs -->
    <ConfirmDialog
      v-if="leaveAsk"
      :title="t('analysisEdit.leave.title')"
      :message="t('analysisEdit.leave.message')"
      :confirm-label="t('analysisEdit.leave.confirm')"
      danger
      @confirm="leaveAsk(true)"
      @cancel="leaveAsk(false)"
    />
    <AnalysisNameDialog
      v-if="saveAs && !overwrite"
      :title="t('analysisEdit.nameDialog.saveAsTitle')"
      :confirm-label="t('analysisEdit.save')"
      :directories="nav.creatableDirectories"
      :name="saveAs.name"
      :directory-id="saveAs.directoryId"
      :busy="editBusy"
      :error="saveAsError"
      @close="saveAs = null"
      @submit="ed.submitSaveAs"
    />
    <ConfirmDialog
      v-if="overwrite"
      :title="t('analysisEdit.overwrite.title')"
      :message="t('analysisEdit.overwrite.message', { name: overwrite.name })"
      :confirm-label="t('analysisEdit.overwrite.confirm')"
      :busy="editBusy"
      danger
      @confirm="ed.confirmOverwrite()"
      @cancel="ed.cancelOverwrite()"
    />
    <ConfirmDialog
      v-if="deleting"
      :title="t('analysisEdit.deleteDialog.title')"
      :message="t('analysisEdit.deleteDialog.message', { name: title })"
      :confirm-label="t('analysisEdit.deleteDialog.confirm')"
      :busy="editBusy"
      :error="deleteError"
      danger
      @confirm="ed.confirmDelete()"
      @cancel="ed.cancelDelete()"
    />
    <EditDialog v-if="conflictOpen" :title="t('analysisEdit.conflictDialog.title')" :busy="editBusy" @close="conflictOpen = false">
      <p class="edit-message">{{ t('analysisEdit.conflictDialog.message') }}</p>
      <template #footer>
        <button type="button" class="btn btn-secondary" :disabled="editBusy" @click="conflictOpen = false">{{ t('edit.cancel') }}</button>
        <button v-if="canSaveAs" type="button" class="btn btn-secondary an-conflict-save-as" :disabled="editBusy" @click="ed.conflictSaveAs()">{{ t('analysisEdit.saveAs') }}</button>
        <button type="button" class="btn btn-primary an-conflict-reload" :disabled="editBusy" @click="ed.conflictReload()">{{ t('analysisEdit.conflictDialog.reload') }}</button>
      </template>
    </EditDialog>

    <NoteDialog
      v-if="noteDialog?.kind === 'new'"
      :row-id="noteDialog.rowId"
      :row-name="noteDialog.rowName"
      :timestamp="noteDialog.timestamp"
      :tag-name="tagName"
      @close="noteDialog = null"
      @saved="noteDone(t('noteEdit.saved'))"
      @stale="fetchData"
    />
    <NoteDialog
      v-else-if="noteDialog?.kind === 'edit'"
      :note="noteDialog.note"
      :row-name="noteDialog.rowName"
      :tag-name="tagName"
      @close="noteDialog = null"
      @saved="noteDone(t('noteEdit.saved'))"
      @deleted="noteDone(t('noteEdit.deleted'))"
      @stale="fetchData"
    />
    <EditDialog v-else-if="noteDialog?.kind === 'pick'" :title="t('noteEdit.pickTitle', { time: pickTime(noteDialog.point.timestamp) })" @close="noteDialog = null">
      <p class="muted edit-message">{{ noteDialog.point.rowName }}</p>
      <h3 class="pick-head">{{ t('noteEdit.pickExisting') }}</h3>
      <ul class="pick-list">
        <li v-for="(n, i) in noteDialog.point.notes" :key="n.id ?? i">
          <span class="pick-text">{{ n.text || t('modules.none') }}</span>
          <span v-if="n.user" class="muted"> · {{ n.user }}</span>
          <button v-if="editableRowNote(n)" type="button" class="btn btn-secondary btn-sm pick-edit" @click="pickEdit(noteDialog.point, n)">{{ t('noteEdit.edit') }}</button>
        </li>
      </ul>
      <template #footer>
        <button type="button" class="btn btn-secondary" @click="noteDialog = null">{{ t('edit.cancel') }}</button>
        <button v-if="noteDialog.point.canAddNote" type="button" class="btn btn-primary pick-new" @click="pickNew(noteDialog.point)">{{ t('noteEdit.addHere') }}</button>
      </template>
    </EditDialog>
    <EntryDialog v-if="entryDialog" :row-id="entryDialog.rowId" :row-name="entryDialog.rowName" @close="entryDialog = null" @saved="entrySaved" />
  </section>
</template>

<style scoped>
.analysis {
  /* height of one chart: the viewport below header and toolbar, divided by the charts per screen */
  --chart-h: max(240px, calc((100dvh - var(--header-h) - 12rem) / var(--per-screen) - 5.5rem));
  /* keeps visually hidden texts inside the scrolling area */
  position: relative;
  min-width: 0;
}

.an-top {
  position: sticky;
  /* the sticky offset counts from inside the padding of <main> */
  top: -1.5rem;
  z-index: 5;
  margin: -1.5rem -1.5rem 0;
  padding: 1.25rem 1.5rem 0.75rem;
  background: var(--bg);
  border-bottom: 1px solid var(--line);
}

.an-top :deep(.page-header) {
  margin-bottom: var(--space-3);
}

.an-top :deep(h1) {
  overflow-wrap: anywhere;
}

.status {
  min-height: 1.6rem;
  padding: 0.3rem 0;
  font-size: var(--font-xs);
  color: var(--text-muted);
}

.loading {
  display: inline-flex;
  align-items: center;
  gap: 0.5rem;
}

.bar {
  width: 2.5rem;
  height: 3px;
  background: linear-gradient(90deg, var(--accent) 0 40%, var(--line) 40%);
  background-size: 200% 100%;
  animation: slide 1s linear infinite;
}

@keyframes slide {
  from {
    background-position: 100% 0;
  }
  to {
    background-position: -100% 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .bar {
    animation: none;
  }
}

.pick-head {
  font-size: var(--font-base);
  margin: 0 0 0.4rem;
}

.pick-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 0.5rem;
}

.pick-list li {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 0.4rem;
}

.pick-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.an-edit svg {
  width: 0.875rem;
  height: 0.875rem;
  margin-right: var(--space-1);
  fill: none;
  stroke: currentColor;
  stroke-width: 1.5;
  stroke-linejoin: round;
}

.layout {
  min-width: 0;
}

/* while editing the panel stays in view instead of the toolbar */
.analysis.is-editing .an-top {
  position: static;
}

.layout.is-editing {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(20rem, 26rem);
  gap: 1rem;
  align-items: start;
}

.main-col {
  min-width: 0;
}

.charts {
  display: grid;
  gap: 1rem;
  transition: opacity 0.2s;
}

.charts.stale {
  opacity: 0.6;
}

.block {
  display: grid;
  grid-template-columns: repeat(var(--columns, 1), minmax(0, 1fr));
  gap: 1rem;
  min-width: 0;
}

@media (max-width: 800px) {
  .an-top {
    top: -1rem;
    margin: -1rem -1rem 0;
    padding: 1rem 1rem 0.75rem;
  }
}

@media (max-width: 800px) {
  .layout.is-editing {
    display: block;
    /* room for the folded panel */
    padding-bottom: 6rem;
  }
}

@media (max-width: 640px) {
  .analysis {
    --chart-h: 320px;
  }

  .an-top {
    position: static;
  }

  .block {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
