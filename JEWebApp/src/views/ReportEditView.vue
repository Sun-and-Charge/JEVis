<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { formatDateTime } from '../analysis/format'
import type { PickedRow } from '../analysis/editor'
import { HttpError } from '../api/http'
import {
  deleteReport,
  deleteWordTemplate,
  loadReportConfig,
  loadReportTemplate,
  restoreStandardTemplate,
  saveReportConfig,
  uploadReportTemplate,
  type ReportConfig,
  type ReportTemplate,
  type TemplateKind,
} from '../api/reports'
import RowPickerDialog from '../components/analysis/edit/RowPickerDialog.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import PeoplePicker from '../components/edit/PeoplePicker.vue'
import { useBusy, writeErrorKind, writeErrorText } from '../edit/edit'
import { useLeaveGuard } from '../edit/useLeaveGuard'
import { saveBlob } from '../iso/download'
import { serverMessages } from '../iso/edit'
import {
  AGGREGATIONS,
  canRunNow,
  checkReport,
  cloneReportForm,
  CUSTOM_SCHEDULE,
  FIXED_PERIODS,
  hasProblems,
  MANIPULATIONS,
  MAX_ROWS,
  mergeReportForm,
  moveRow,
  newRowForm,
  optionsWith,
  PERIOD_MODES,
  PERIOD_NEEDS_FIXED,
  reportBody,
  reportChanges,
  reportForm,
  RUN_SCHEDULES,
  runStatusDetail,
  runStatusKind,
  runStatusVariant,
  splitPeriod,
  joinPeriod,
  templateFileName,
  timeZones,
  TITLE_MAX,
  type Problem,
  type ReportForm,
  type ReportProblems,
  type RowForm,
} from '../reports/edit'
import { useAuthStore } from '../stores/auth'
import '../styles/alarmSettings.css'
import '../styles/modules.css'
import '../styles/iso.css'
import '../styles/isoEdit.css'
import '../styles/notes.css'
import '../styles/registersEdit.css'
import '../styles/reports.css'

/*
 * "Bericht bearbeiten" (tender point 07, docs/REPORT-EDITOR.md section 5): a Periodic Report in four sections
 * - Allgemein: name, active, schedule, start of the next period (Start Record, in the report's time zone), time zone,
 *   PDF, and the status of the last run;
 * - Datenreihen: one row per Report Link (title, data row via the row picker – links are resolved to their target –,
 *   aggregation, manipulation, period, previous year, optional), added, removed and moved (order = template order);
 * - Empfänger: the e-mail notification as in the alarm settings (people, addresses, cc / bcc, subject, message);
 * - Vorlage: the generated standard template (regenerated on save) or an own XLSX upload, an optional Word
 *   template, downloads and the check of the template's variables against the rows.
 * "Speichern" sends the changed blocks with the version (409: "Neu laden" / "Weiter bearbeiten"), "Verwerfen" resets
 * the form, "Löschen" moves the report to the recycle bin. Template actions are written right away.
 */

const props = defineProps<{ id: number }>()
const { t, te, locale } = useI18n()
const auth = useAuthStore()
const router = useRouter()
const { busy, run } = useBusy()
const uid = `rep-edit-${props.id}`
const fid = (suffix: string) => `${uid}-${suffix}`

type LoadState = 'loading' | 'ready' | 'error' | 'notFound'
const loadState = ref<LoadState>('loading')
const current = shallowRef<ReportConfig | null>(null)
const initial = ref<ReportForm | null>(null)
const form = ref<ReportForm | null>(null)

const problems = ref<ReportProblems>({ row: {} })
const error = ref<string | null>(null)
const messages = ref<string[]>([])
const info = ref<string | null>(null)
const conflict = shallowRef<ReportConfig | null>(null)

const canWrite = computed(() => current.value?.canWrite === true)
const canDelete = computed(() => current.value?.canDelete === true)
const changes = computed(() => (initial.value && form.value ? reportChanges(initial.value, form.value) : new Set()))
const dirty = computed(() => canWrite.value && changes.value.size > 0)
const rowsDirty = computed(() => changes.value.has('rows'))

const { leaveAsk } = useLeaveGuard(dirty)

function take(c: ReportConfig) {
  current.value = c
  initial.value = reportForm(c)
  form.value = cloneReportForm(initial.value)
  templateMode.value = c.template?.standard === false ? 'own' : 'standard'
}

async function load() {
  loadState.value = 'loading'
  try {
    take(await loadReportConfig(auth.http, props.id))
    loadState.value = 'ready'
  } catch (e) {
    loadState.value = e instanceof HttpError && (e.status === 404 || e.status === 403) ? 'notFound' : 'error'
  }
}

watch(() => props.id, load, { immediate: true })

/** a newer version from the server: own unsaved changes are kept */
function rebase(c: ReportConfig) {
  const server = reportForm(c)
  const merged = initial.value && form.value ? mergeReportForm(initial.value, form.value, server) : server
  current.value = c
  initial.value = server
  form.value = merged
}

/* ---------- Allgemein ---------- */

const formatTime = (ms: number) => formatDateTime(ms, locale.value)
const scheduleOptions = computed(() => {
  const list: string[] = [...RUN_SCHEDULES]
  if (current.value?.general?.customSchedule || form.value?.schedule === CUSTOM_SCHEDULE) list.push(CUSTOM_SCHEDULE)
  return optionsWith(list, form.value?.schedule)
})
const scheduleText = (s: string) =>
  s === CUSTOM_SCHEDULE
    ? current.value?.general?.customSchedule
      ? t('reportEdit.general.customNamed', { name: current.value.general.customSchedule.name })
      : t('reportEdit.general.custom')
    : te('reports.schedule.' + s)
      ? t('reports.schedule.' + s)
      : s
const zoneOptions = computed(() => timeZones(form.value?.timeZone ?? ''))
const statusKind = computed(() => runStatusKind(current.value?.status))
const statusDetail = computed(() => runStatusDetail(current.value?.status, formatTime, (k, v) => t(k, v ?? {})))
const lastReport = computed(() => {
  const ms = Date.parse(current.value?.lastReport?.ts ?? '')
  return Number.isNaN(ms) ? '' : formatTime(ms)
})

/* ---------- Datenreihen ---------- */

const picking = ref<'add' | string | null>(null)

function addRows(picked: PickedRow[]) {
  if (!form.value) return
  const schedule = form.value.schedule
  form.value.rows = [...form.value.rows, ...picked.map((p) => newRowForm(p.node, p.attribute, schedule))]
  picking.value = null
  clearProblem('rows')
}

function replaceRow(key: string, picked: PickedRow[]) {
  const p = picked[0]
  if (!form.value || !p) return
  form.value.rows = form.value.rows.map((r) => {
    if (r.key !== key) return r
    const title = !r.title.trim() || r.title === r.objectName ? p.node.name.slice(0, TITLE_MAX) : r.title
    return { ...r, object: p.node.id, objectName: p.node.name, attribute: p.attribute || 'Value', title }
  })
  picking.value = null
  clearRowProblem(key)
}

function onPicked(picked: PickedRow[]) {
  if (picking.value === 'add') addRows(picked)
  else if (picking.value) replaceRow(picking.value, picked)
}

function move(index: number, delta: number) {
  if (!form.value) return
  form.value.rows = moveRow(form.value.rows, index, delta)
}

async function remove(index: number) {
  if (!form.value) return
  const rows = [...form.value.rows]
  const [row] = rows.splice(index, 1)
  form.value.rows = rows
  clearRowProblem(row?.key ?? '')
  await nextTick()
  document.getElementById(rows.length ? fid('row-title-' + rows[Math.min(index, rows.length - 1)].key) : fid('add-rows'))?.focus()
}

function setPeriodMode(row: RowForm, mode: string) {
  row.period = joinPeriod(mode, splitPeriod(row.period).fixed)
}

function setFixed(row: RowForm, fixed: string) {
  row.period = joinPeriod(splitPeriod(row.period).mode, fixed)
}

const needsFixed = (row: RowForm) => PERIOD_NEEDS_FIXED.includes(splitPeriod(row.period).mode)
const label = (group: string, value: string) => (te(`${group}.${value}`) ? t(`${group}.${value}`) : value)
const objectText = (row: RowForm) => row.objectName || `#${row.object}`
const objectLabel = (row: RowForm) => (row.attribute && row.attribute !== 'Value' ? `${objectText(row)} (${row.attribute})` : objectText(row))

/* ---------- Empfänger ---------- */

const people = computed(() => current.value?.people ?? [])
const knownLists = computed(() => ({
  users: (current.value?.recipients?.users ?? []).map((p) => ({ ...p, kind: 'USER' })),
  groups: (current.value?.recipients?.groups ?? []).map((p) => ({ ...p, kind: 'GROUP' })),
}))
const knownPeople = computed(() => [...knownLists.value.users, ...knownLists.value.groups])
const moreOpen = ref(false)
watch(
  () => current.value?.id,
  () => {
    moreOpen.value = !!(form.value?.recipients.cc || form.value?.recipients.bcc)
  },
)

/* ---------- problems ---------- */

const problemText = (p: Problem | undefined | null) => (p ? t(p.key, p.params ?? {}) : '')

function clearProblem(key: Exclude<keyof ReportProblems, 'row'>) {
  if (problems.value[key]) problems.value = { ...problems.value, [key]: undefined }
}

function clearRowProblem(key: string) {
  if (problems.value.row[key]) {
    const row = { ...problems.value.row }
    delete row[key]
    problems.value = { ...problems.value, row }
  }
}

async function focusFirstProblem() {
  await nextTick()
  document.querySelector<HTMLElement>(`#${uid}-form [aria-invalid="true"]`)?.focus()
}

/* ---------- save, discard, conflict ---------- */

async function save() {
  if (!form.value || !initial.value || !current.value || busy.value) return
  error.value = null
  messages.value = []
  info.value = null
  const c = current.value
  problems.value = checkReport(form.value, { customSchedule: !!c.general?.customSchedule })
  if (hasProblems(problems.value)) {
    await focusFirstProblem()
    return
  }
  const body = reportBody(initial.value, form.value, {
    version: c.version ?? '',
    customSchedule: c.general?.customSchedule?.id ?? null,
    people: people.value,
    known: knownLists.value,
  })
  if (!body) {
    info.value = t('registerEdit.nothingChanged')
    return
  }
  await run(async () => {
    try {
      const answer = await saveReportConfig(auth.http, c.id, body)
      take(answer && Array.isArray(answer.rows) ? answer : await loadReportConfig(auth.http, c.id))
      info.value = t('reportEdit.saved')
    } catch (e) {
      await handle(e)
    }
  })
}

async function handle(e: unknown) {
  const kind = writeErrorKind(e)
  if (kind === 'conflict') {
    try {
      conflict.value = await loadReportConfig(auth.http, props.id)
    } catch {
      error.value = t('registerEdit.conflict.noRow')
    }
    return
  }
  if (kind === 'invalid') {
    const list = serverMessages(e)
    if (list.length) {
      messages.value = list
      return
    }
  }
  error.value = writeErrorText(e, t)
}

function reloadFromConflict() {
  if (conflict.value) take(conflict.value)
  conflict.value = null
  problems.value = { row: {} }
  info.value = t('registerEdit.reloaded')
}

function keepEditing() {
  const c = conflict.value
  conflict.value = null
  if (c) rebase(c)
}

function discard() {
  if (!initial.value) return
  form.value = cloneReportForm(initial.value)
  problems.value = { row: {} }
  error.value = null
  messages.value = []
  info.value = t('reportEdit.discarded')
}

/* ---------- delete ---------- */

const deleting = ref(false)
const deleteError = ref<string | null>(null)

async function confirmDelete() {
  const c = current.value
  if (!c) return
  await run(async () => {
    try {
      await deleteReport(auth.http, c.id, c.version ?? '')
      deleting.value = false
      /* nothing to keep: leave without the question */
      initial.value = form.value
      await router.push({ name: 'reports' })
    } catch (e) {
      deleteError.value = writeErrorKind(e) === 'conflict' ? t('registerEdit.conflictDelete', { name: c.name }) : writeErrorText(e, t)
    }
  })
}

/* ---------- Vorlage ---------- */

const templateMode = ref<'standard' | 'own'>('standard')
const template = computed<ReportTemplate | null>(() => current.value?.template ?? null)
const templateError = ref<string | null>(null)
const templateInfo = ref<string | null>(null)
const restoring = ref(false)
const check = computed(() => template.value?.check ?? null)
const checkOk = computed(() => !!check.value && !check.value.unknown?.length && !check.value.unused?.length)

/** after a template action: the template block of the answer, then the new version (own changes kept) */
async function afterTemplate(answer: ReportTemplate | void | null, message: string) {
  const c = current.value
  if (!c) return
  if (answer && typeof answer === 'object' && 'standard' in answer) current.value = { ...c, template: answer }
  try {
    rebase(await loadReportConfig(auth.http, c.id))
  } catch {
    /* the template is shown from the answer; the version is fetched again on a conflict */
  }
  templateMode.value = current.value?.template?.standard === false ? 'own' : 'standard'
  templateInfo.value = message
}

async function templateAction(action: () => Promise<ReportTemplate | void>, message: string) {
  templateError.value = null
  templateInfo.value = null
  await run(async () => {
    try {
      await afterTemplate(await action(), message)
    } catch (e) {
      templateError.value = writeErrorText(e, t)
    }
  })
}

function upload(kind: TemplateKind, e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || !current.value) return
  if (!file.name.toLowerCase().endsWith('.' + kind)) {
    templateError.value = t('reportEdit.template.wrongType', { type: kind.toUpperCase() })
    return
  }
  const id = current.value.id
  void templateAction(() => uploadReportTemplate(auth.http, id, kind, file), t('reportEdit.template.uploaded', { name: file.name }))
}

function removeWord() {
  const c = current.value
  if (c) void templateAction(() => deleteWordTemplate(auth.http, c.id), t('reportEdit.template.wordRemoved'))
}

async function restoreStandard() {
  const c = current.value
  if (!c) return
  await templateAction(() => restoreStandardTemplate(auth.http, c.id), t('reportEdit.template.restored'))
  if (!templateError.value) restoring.value = false
}

function chooseStandard() {
  templateMode.value = 'standard'
  /* an uploaded template is only replaced after the question */
  if (template.value?.standard === false) restoring.value = true
}

function cancelRestore() {
  if (busy.value) return
  restoring.value = false
  templateError.value = null
  templateMode.value = template.value?.standard === false ? 'own' : 'standard'
}

async function download(kind: TemplateKind) {
  const c = current.value
  if (!c) return
  templateError.value = null
  try {
    const blob = await loadReportTemplate(auth.http, c.id, kind)
    saveBlob(blob, templateFileName(template.value?.[kind]?.name, c.name, kind))
  } catch (e) {
    templateError.value = e instanceof HttpError && e.status === 404 ? t('reports.download.notFound') : t('reports.download.error')
  }
}

const fileTime = (ts: string | null | undefined) => {
  const ms = Date.parse(ts ?? '')
  return Number.isNaN(ms) ? '' : formatTime(ms)
}

/* ---------- page ---------- */

const stateText = computed(() => (dirty.value ? t('registerEdit.unsaved') : t('registerEdit.noChanges')))
const runnable = computed(() => canRunNow(form.value?.schedule))
const title = computed(() => current.value?.name ?? '')
/* design system 6 (detail page): "Auswertungen › Berichte" above the report name; the link opens the report in the list */
const breadcrumb = computed(() => [{ label: t('nav.groups.analytics') }, { label: t('modules.reports'), to: { name: 'reports', query: { id: String(props.id) } } }])
</script>

<template>
  <section class="iso reports rep-editor" :aria-labelledby="fid('title')">
    <PageHeader :title="title || t('reportEdit.titlePlain')" :title-id="fid('title')" :breadcrumb="breadcrumb" :description="t('reportEdit.description')" />

    <LoadingState v-if="loadState === 'loading'" />
    <ErrorState v-else-if="loadState === 'notFound'" :retry="false">{{ t('reports.notFound') }}</ErrorState>
    <ErrorState v-else-if="loadState === 'error'" @retry="load">{{ t('modules.loadError') }}</ErrorState>

    <form v-else-if="form && current" :id="uid + '-form'" class="rep-edit-form" novalidate @submit.prevent="save">
      <InfoStrip v-if="!canWrite" class="read-only">{{ t('reportEdit.readOnly') }}</InfoStrip>

      <!-- Allgemein -->
      <section class="iso-edit-section rep-edit-section" :aria-labelledby="fid('general')">
        <h2 :id="fid('general')">{{ t('reportEdit.section.general') }}</h2>
        <div class="iso-edit-grid">
          <div class="edit-field iso-edit-wide">
            <label :for="fid('name')">{{ t('reportEdit.general.name') }}</label>
            <input
              :id="fid('name')"
              v-model="form.name"
              type="text"
              autocomplete="off"
              :disabled="!canWrite || busy"
              :aria-invalid="problems.name ? 'true' : undefined"
              :aria-describedby="problems.name ? fid('name-err') : undefined"
              @input="clearProblem('name')"
            />
            <p v-if="problems.name" :id="fid('name-err')" class="iso-field-error">{{ problemText(problems.name) }}</p>
          </div>
          <div class="edit-field">
            <label :for="fid('schedule')">{{ t('reportEdit.general.schedule') }}</label>
            <select
              :id="fid('schedule')"
              v-model="form.schedule"
              :disabled="!canWrite || busy"
              :aria-invalid="problems.schedule ? 'true' : undefined"
              :aria-describedby="problems.schedule ? fid('schedule-err') : fid('schedule-hint')"
              @change="clearProblem('schedule')"
            >
              <option v-for="s in scheduleOptions" :key="s" :value="s">{{ scheduleText(s) }}</option>
            </select>
            <p :id="fid('schedule-hint')" class="edit-hint">{{ t('reportEdit.general.scheduleHint') }}</p>
            <p v-if="problems.schedule" :id="fid('schedule-err')" class="iso-field-error">{{ problemText(problems.schedule) }}</p>
          </div>
          <div class="edit-field">
            <label :for="fid('start')">{{ t('reportEdit.general.startRecord') }}</label>
            <input
              :id="fid('start')"
              v-model="form.startRecord"
              type="datetime-local"
              :disabled="!canWrite || busy"
              :aria-invalid="problems.startRecord ? 'true' : undefined"
              :aria-describedby="problems.startRecord ? fid('start-err') : fid('start-hint')"
              @input="clearProblem('startRecord')"
            />
            <p :id="fid('start-hint')" class="edit-hint">{{ t('reportEdit.general.startRecordHint', { zone: form.timeZone }) }}</p>
            <p v-if="problems.startRecord" :id="fid('start-err')" class="iso-field-error">{{ problemText(problems.startRecord) }}</p>
          </div>
          <div class="edit-field">
            <label :for="fid('zone')">{{ t('reportEdit.general.timeZone') }}</label>
            <select :id="fid('zone')" v-model="form.timeZone" :disabled="!canWrite || busy">
              <option v-for="z in zoneOptions" :key="z" :value="z">{{ z }}</option>
            </select>
          </div>
          <div class="edit-field iso-edit-checks">
            <label class="iso-edit-check">
              <input v-model="form.enabled" type="checkbox" class="rep-edit-enabled" :disabled="!canWrite || busy" />
              <span>{{ t('reportEdit.general.enabled') }}</span>
            </label>
            <label class="iso-edit-check">
              <input v-model="form.pdf" type="checkbox" class="rep-edit-pdf" :disabled="!canWrite || busy" />
              <span>{{ t('reportEdit.general.pdf') }}</span>
            </label>
          </div>
        </div>
        <dl class="mod-dl rep-meta">
          <dt>{{ t('reports.detail.lastRun') }}</dt>
          <dd class="rep-run">
            <template v-if="statusKind">
              <StatusBadge class="rep-status" :class="'is-' + statusKind" :variant="runStatusVariant(statusKind)">{{ t('reports.status.' + statusKind) }}</StatusBadge>
              <span v-if="statusDetail" class="muted rep-run-detail">{{ statusDetail }}</span>
            </template>
            <span v-else class="muted">{{ t('reports.status.none') }}</span>
          </dd>
          <template v-if="lastReport">
            <dt>{{ t('reportEdit.general.lastReport') }}</dt>
            <dd>{{ lastReport }}</dd>
          </template>
        </dl>
        <p v-if="!runnable && form.schedule !== CUSTOM_SCHEDULE" class="muted edit-hint">{{ t('reports.runNow.noSchedule') }}</p>
      </section>

      <!-- Datenreihen -->
      <section class="iso-edit-section rep-edit-section" :aria-labelledby="fid('rows')">
        <h2 :id="fid('rows')">{{ t('reportEdit.section.rows') }}</h2>
        <p class="edit-hint">{{ t('reportEdit.rows.hint') }}</p>
        <p v-if="!form.rows.length" class="muted rep-rows-empty">{{ t('reportEdit.rows.empty') }}</p>
        <div v-else class="rep-rows-wrap">
          <table class="rep-rows">
            <thead>
              <tr>
                <th scope="col">{{ t('reportEdit.rows.title') }}</th>
                <th scope="col">{{ t('reportEdit.rows.object') }}</th>
                <th scope="col">{{ t('reportEdit.rows.aggregation') }}</th>
                <th scope="col">{{ t('reportEdit.rows.manipulation') }}</th>
                <th scope="col">{{ t('reportEdit.rows.period') }}</th>
                <th scope="col">{{ t('reportEdit.rows.previousYear') }}</th>
                <th scope="col">{{ t('reportEdit.rows.optional') }}</th>
                <th scope="col"><span class="visually-hidden">{{ t('reportEdit.rows.actions') }}</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, i) in form.rows" :key="row.key" class="rep-row" :data-key="row.key">
                <td>
                  <input
                    :id="fid('row-title-' + row.key)"
                    v-model="row.title"
                    type="text"
                    class="rep-row-title"
                    autocomplete="off"
                    :maxlength="TITLE_MAX + 20"
                    :disabled="!canWrite || busy"
                    :aria-label="t('reportEdit.rows.titleLabel', { n: i + 1 })"
                    :aria-invalid="problems.row[row.key] ? 'true' : undefined"
                    :aria-describedby="problems.row[row.key] ? fid('row-err-' + row.key) : undefined"
                    @input="clearRowProblem(row.key)"
                  />
                  <span v-if="row.variable" class="muted rep-row-var">{{ t('reportEdit.rows.variable', { name: row.variable }) }}</span>
                  <p v-if="problems.row[row.key]" :id="fid('row-err-' + row.key)" class="iso-field-error">{{ problemText(problems.row[row.key]) }}</p>
                </td>
                <td>
                  <button
                    type="button"
                    class="btn-link rep-row-object"
                    :disabled="!canWrite || busy"
                    :aria-label="t('reportEdit.rows.changeObject', { name: objectLabel(row) })"
                    @click="picking = row.key"
                  >
                    {{ objectLabel(row) }}
                  </button>
                </td>
                <td>
                  <select v-model="row.aggregation" class="rep-row-agg" :disabled="!canWrite || busy" :aria-label="t('reportEdit.rows.aggregationLabel', { n: i + 1 })">
                    <option v-for="a in optionsWith(AGGREGATIONS, row.aggregation)" :key="a" :value="a">{{ label('analysis.aggregations', a) }}</option>
                  </select>
                </td>
                <td>
                  <select v-model="row.manipulation" class="rep-row-man" :disabled="!canWrite || busy" :aria-label="t('reportEdit.rows.manipulationLabel', { n: i + 1 })">
                    <option v-for="m in optionsWith(MANIPULATIONS, row.manipulation)" :key="m" :value="m">{{ label('dashboardEdit.manipulations', m) }}</option>
                  </select>
                </td>
                <td class="rep-row-period">
                  <select
                    class="rep-row-mode"
                    :value="splitPeriod(row.period).mode"
                    :disabled="!canWrite || busy"
                    :aria-label="t('reportEdit.rows.periodLabel', { n: i + 1 })"
                    @change="setPeriodMode(row, ($event.target as HTMLSelectElement).value)"
                  >
                    <option v-for="p in optionsWith(PERIOD_MODES, splitPeriod(row.period).mode)" :key="p" :value="p">{{ label('reportEdit.periods', p) }}</option>
                  </select>
                  <select
                    v-if="needsFixed(row)"
                    class="rep-row-fixed"
                    :value="splitPeriod(row.period).fixed || 'YEAR'"
                    :disabled="!canWrite || busy"
                    :aria-label="t('reportEdit.rows.fixedLabel', { n: i + 1 })"
                    @change="setFixed(row, ($event.target as HTMLSelectElement).value)"
                  >
                    <option v-for="f in optionsWith(FIXED_PERIODS, splitPeriod(row.period).fixed)" :key="f" :value="f">{{ label('reportEdit.fixed', f) }}</option>
                  </select>
                </td>
                <td class="rep-row-check">
                  <input
                    v-model="row.previousYear"
                    type="checkbox"
                    class="rep-row-vj"
                    :disabled="!canWrite || busy"
                    :aria-label="t('reportEdit.rows.previousYearLabel', { name: row.title || objectText(row) })"
                  />
                </td>
                <td class="rep-row-check">
                  <input
                    v-model="row.optional"
                    type="checkbox"
                    class="rep-row-optional"
                    :disabled="!canWrite || busy"
                    :aria-label="t('reportEdit.rows.optionalLabel', { name: row.title || objectText(row) })"
                  />
                </td>
                <td class="rep-row-actions">
                  <button
                    type="button"
                    class="btn btn-secondary rep-row-up"
                    :disabled="!canWrite || busy || i === 0"
                    :aria-label="t('reportEdit.rows.up', { name: row.title || objectText(row) })"
                    @click="move(i, -1)"
                  >
                    ↑
                  </button>
                  <button
                    type="button"
                    class="btn btn-secondary rep-row-down"
                    :disabled="!canWrite || busy || i === form.rows.length - 1"
                    :aria-label="t('reportEdit.rows.down', { name: row.title || objectText(row) })"
                    @click="move(i, 1)"
                  >
                    ↓
                  </button>
                  <button
                    type="button"
                    class="btn btn-secondary is-danger rep-row-remove"
                    :disabled="!canWrite || busy"
                    :aria-label="t('reportEdit.rows.remove', { name: row.title || objectText(row) })"
                    @click="remove(i)"
                  >
                    ×
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="problems.rows" class="iso-field-error" role="alert">{{ problemText(problems.rows) }}</p>
        <div v-if="canWrite" class="edit-actions rep-rows-add">
          <button :id="fid('add-rows')" type="button" class="notes-btn rep-add-rows" :disabled="busy || form.rows.length >= MAX_ROWS" @click="picking = 'add'">
            + {{ t('reportEdit.rows.add') }}
          </button>
        </div>
      </section>

      <!-- Empfänger -->
      <section class="iso-edit-section rep-edit-section" :aria-labelledby="fid('mail')">
        <h2 :id="fid('mail')">{{ t('reportEdit.section.recipients') }}</h2>
        <div class="edit-field">
          <label class="iso-edit-check">
            <input v-model="form.recipients.enabled" type="checkbox" class="rep-mail-on" :disabled="!canWrite || busy" />
            <span>{{ t('reportEdit.recipients.enabled') }}</span>
          </label>
        </div>
        <PeoplePicker
          v-model="form.recipients.people"
          :people="people"
          :known="knownPeople"
          :input-id="fid('people')"
          :label="t('alarmSettings.field.people')"
          :hint="people.length ? undefined : t('reportEdit.recipients.noPeople')"
          :disabled="!canWrite || busy"
          no-email-key="alarmSettings.noEmail"
        />
        <div class="edit-field">
          <label :for="fid('addresses')">{{ t('alarmSettings.field.recipients') }}</label>
          <textarea
            :id="fid('addresses')"
            v-model="form.recipients.addresses"
            class="rep-mail-addresses"
            rows="2"
            autocomplete="off"
            :disabled="!canWrite || busy"
            :aria-invalid="problems.addresses ? 'true' : undefined"
            :aria-describedby="problems.addresses ? fid('addresses-err') : fid('addresses-hint')"
            @input="clearProblem('addresses')"
          />
          <p :id="fid('addresses-hint')" class="edit-hint">{{ t('alarmSettings.hint.mails') }}</p>
          <p v-if="problems.addresses" :id="fid('addresses-err')" class="iso-field-error">{{ problemText(problems.addresses) }}</p>
        </div>
        <details class="alm-more" :open="moreOpen" @toggle="moreOpen = ($event.target as HTMLDetailsElement).open">
          <summary>{{ t('alarmSettings.field.ccBcc') }}</summary>
          <div v-for="k in ['cc', 'bcc'] as const" :key="k" class="edit-field">
            <label :for="fid(k)">{{ t('alarmSettings.field.' + k) }}</label>
            <textarea
              :id="fid(k)"
              v-model="form.recipients[k]"
              rows="2"
              autocomplete="off"
              :disabled="!canWrite || busy"
              :aria-invalid="problems[k] ? 'true' : undefined"
              :aria-describedby="problems[k] ? fid(k + '-err') : undefined"
              @input="clearProblem(k)"
            />
            <p v-if="problems[k]" :id="fid(k + '-err')" class="iso-field-error">{{ problemText(problems[k]) }}</p>
          </div>
        </details>
        <div class="edit-field">
          <label :for="fid('subject')">{{ t('alarmSettings.field.subject') }}</label>
          <input
            :id="fid('subject')"
            v-model="form.recipients.subject"
            type="text"
            class="rep-mail-subject"
            autocomplete="off"
            :disabled="!canWrite || busy"
            :aria-invalid="problems.subject ? 'true' : undefined"
            @input="clearProblem('subject')"
          />
          <p v-if="problems.subject" class="iso-field-error">{{ problemText(problems.subject) }}</p>
        </div>
        <div class="edit-field">
          <label :for="fid('message')">{{ t('alarmSettings.field.message') }}</label>
          <textarea
            :id="fid('message')"
            v-model="form.recipients.message"
            rows="4"
            :disabled="!canWrite || busy"
            :aria-invalid="problems.message ? 'true' : undefined"
            @input="clearProblem('message')"
          />
          <p v-if="problems.message" class="iso-field-error">{{ problemText(problems.message) }}</p>
        </div>
      </section>

      <!-- Vorlage -->
      <section class="iso-edit-section rep-edit-section rep-template" :aria-labelledby="fid('template')">
        <h2 :id="fid('template')">{{ t('reportEdit.section.template') }}</h2>
        <fieldset class="rep-template-mode" :disabled="!canWrite || busy">
          <legend class="visually-hidden">{{ t('reportEdit.template.mode') }}</legend>
          <label class="iso-edit-check">
            <input type="radio" class="rep-tpl-standard" :name="fid('tpl')" value="standard" :checked="templateMode === 'standard'" @change="chooseStandard" />
            <span>{{ t('reportEdit.template.standard') }}</span>
          </label>
          <label class="iso-edit-check">
            <input type="radio" class="rep-tpl-own" :name="fid('tpl')" value="own" :checked="templateMode === 'own'" @change="templateMode = 'own'" />
            <span>{{ t('reportEdit.template.own') }}</span>
          </label>
        </fieldset>
        <p v-if="templateMode === 'standard'" class="edit-hint rep-tpl-hint">{{ t('reportEdit.template.standardHint') }}</p>
        <template v-else>
          <p class="edit-hint">{{ t('reportEdit.template.ownHint') }}</p>
          <div v-if="canWrite" class="edit-field">
            <label :for="fid('xlsx')">{{ t('reportEdit.template.uploadXlsx') }}</label>
            <input :id="fid('xlsx')" type="file" class="rep-tpl-xlsx" accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" :disabled="busy" @change="upload('xlsx', $event)" />
          </div>
        </template>

        <dl class="mod-dl rep-tpl-files">
          <dt>{{ t('reportEdit.template.xlsx') }}</dt>
          <dd>
            <template v-if="template?.xlsx">
              <span class="rep-tpl-name">{{ template.xlsx.name }}</span>
              <span v-if="fileTime(template.xlsx.ts)" class="muted"> · {{ fileTime(template.xlsx.ts) }}</span>
              <button type="button" class="btn-link rep-tpl-download" data-kind="xlsx" :disabled="busy" @click="download('xlsx')">{{ t('reportEdit.template.download') }}</button>
            </template>
            <span v-else class="muted">{{ t('reportEdit.template.noXlsx') }}</span>
          </dd>
          <dt>{{ t('reportEdit.template.docx') }}</dt>
          <dd>
            <template v-if="template?.docx">
              <span class="rep-tpl-name">{{ template.docx.name }}</span>
              <span v-if="fileTime(template.docx.ts)" class="muted"> · {{ fileTime(template.docx.ts) }}</span>
              <button type="button" class="btn-link rep-tpl-download" data-kind="docx" :disabled="busy" @click="download('docx')">{{ t('reportEdit.template.download') }}</button>
              <button v-if="canWrite" type="button" class="btn-link rep-tpl-docx-remove" :disabled="busy" @click="removeWord">{{ t('reportEdit.template.removeDocx') }}</button>
            </template>
            <span v-else class="muted">{{ t('reportEdit.template.noDocx') }}</span>
          </dd>
        </dl>
        <div v-if="canWrite" class="edit-field">
          <label :for="fid('docx')">{{ t('reportEdit.template.uploadDocx') }}</label>
          <input :id="fid('docx')" type="file" class="rep-tpl-docx" accept=".docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document" :disabled="busy" @change="upload('docx', $event)" />
          <p class="edit-hint">{{ t('reportEdit.template.docxHint') }}</p>
        </div>

        <div v-if="check" class="rep-tpl-check" :class="{ 'is-ok': checkOk }">
          <h3>{{ t('reportEdit.template.check') }}</h3>
          <p v-if="rowsDirty" class="muted edit-hint">{{ t('reportEdit.template.checkSaved') }}</p>
          <p v-if="checkOk" class="rep-tpl-check-ok">{{ t('reportEdit.template.checkOk') }}</p>
          <template v-else>
            <div v-if="check.unknown?.length" class="rep-tpl-unknown">
              <p>{{ t('reportEdit.template.unknown') }}</p>
              <ul>
                <li v-for="v in check.unknown" :key="v"><code>{{ v }}</code></li>
              </ul>
            </div>
            <div v-if="check.unused?.length" class="rep-tpl-unused">
              <p>{{ t('reportEdit.template.unused') }}</p>
              <ul>
                <li v-for="v in check.unused" :key="v"><code>{{ v }}</code></li>
              </ul>
            </div>
          </template>
        </div>
        <p v-if="templateInfo" class="muted rep-tpl-info" role="status">{{ templateInfo }}</p>
        <p v-if="templateError" class="alert alert-error rep-tpl-error" role="alert">{{ templateError }}</p>
      </section>

      <div v-if="messages.length" class="alert alert-error iso-messages" role="alert">
        <strong>{{ t('registerEdit.invalidTitle') }}</strong>
        <ul class="edit-warnings">
          <li v-for="(m, i) in messages" :key="i">{{ m }}</li>
        </ul>
      </div>
      <div v-if="conflict" class="alert alert-error reg-conflict" role="alert">
        <strong>{{ t('registerEdit.conflict.title') }}</strong>
        <p>{{ t('registerEdit.conflict.message') }}</p>
        <div class="edit-actions">
          <button type="button" class="btn btn-secondary reg-conflict-reload" @click="reloadFromConflict">{{ t('registerEdit.conflict.reload') }}</button>
          <button type="button" class="btn btn-secondary reg-conflict-keep" @click="keepEditing">{{ t('registerEdit.conflict.keep') }}</button>
        </div>
      </div>
      <p v-if="info" class="muted iso-edit-info rep-edit-info" role="status">{{ info }}</p>
      <p v-if="error" class="alert alert-error edit-error rep-edit-error" role="alert">{{ error }}</p>

      <div class="rep-edit-bar">
        <button v-if="canDelete" type="button" class="btn btn-secondary is-danger rep-edit-delete" :disabled="busy" @click="(deleteError = null), (deleting = true)">
          {{ t('registerEdit.delete') }}
        </button>
        <span v-if="canWrite" class="reg-edit-state" :class="{ 'is-dirty': dirty }" role="status">{{ stateText }}</span>
        <button v-if="canWrite" type="button" class="btn btn-secondary rep-edit-discard" :disabled="busy || !dirty" @click="discard">{{ t('reportEdit.discard') }}</button>
        <button v-if="canWrite" type="submit" class="btn btn-primary edit-submit rep-edit-save" :disabled="busy || !!conflict">
          {{ busy ? t('edit.saving') : t('edit.save') }}
        </button>
      </div>
    </form>

    <RowPickerDialog
      v-if="picking"
      :present="[]"
      :single="picking !== 'add'"
      :title="picking === 'add' ? t('reportEdit.rows.pickTitle') : t('reportEdit.rows.changeTitle')"
      @close="picking = null"
      @add="onPicked"
    />
    <ConfirmDialog
      v-if="deleting"
      :title="t('reportEdit.deleteTitle')"
      :message="t('registerEdit.deleteQuestion', { name: current?.name ?? '' })"
      :confirm-label="t('registerEdit.delete')"
      :busy="busy"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="!busy && (deleting = false)"
    />
    <ConfirmDialog
      v-if="restoring"
      :title="t('reportEdit.template.restoreTitle')"
      :message="t('reportEdit.template.restoreQuestion')"
      :confirm-label="t('reportEdit.template.restoreConfirm')"
      :busy="busy"
      :error="templateError"
      danger
      @confirm="restoreStandard"
      @cancel="cancelRestore"
    />
    <ConfirmDialog
      v-if="leaveAsk"
      :title="t('registerEdit.leave.title')"
      :message="t('registerEdit.leave.message')"
      :confirm-label="t('registerEdit.leave.confirm')"
      danger
      @confirm="leaveAsk?.(true)"
      @cancel="leaveAsk?.(false)"
    />
  </section>
</template>
