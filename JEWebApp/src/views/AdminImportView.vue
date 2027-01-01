<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'
import { parseImportFile, previewImport, runImport, uploadImportFile, type ImportPreview, type ImportRequest, type ImportResult, type UploadedFile } from '../api/datasources'
import { loadObject, setObjectsLanguage } from '../api/objects'
import {
  browserTimezone,
  columnName,
  COLUMN_ROLES,
  DATE_FORMATS,
  DATE_TIME_FORMATS,
  defaultFormat,
  DELIMITERS,
  fileProblem,
  formatProblem,
  IMPORT_ACCEPT,
  IMPORT_STEPS,
  importRequest,
  importTargetPath,
  importTargetText,
  initialColumns,
  initialFormat,
  isXlsx,
  mergeColumns,
  needsFormat,
  parseRequest,
  resultTotals,
  TIME_FORMATS,
  type ColumnRole,
  type ColumnSetting,
  type FormatSettings,
  type ImportStep,
} from '../admin/csvImport'
import { dataSourceErrorText, errorCode } from '../admin/datasources'
import { nodeName, timeZones, tsText } from '../admin/objects'
import { useBusy } from '../edit/edit'
import { HttpError } from '../api/http'
import { importApplyExtras, importRowWarnings, reasonOk } from '../corrections/corrections'
import CorrectionReason from '../components/corrections/CorrectionReason.vue'
import ObjectPickerDialog from '../components/objects/ObjectPickerDialog.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import { useNavigationStore } from '../stores/navigation'
import { useAdminStore } from '../stores/admin'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/isoEdit.css'
import '../styles/admin.css'
import '../styles/objects.css'
import '../styles/corrections.css'

/*
 * "Verwaltung → CSV-Import" (E10.4): a CSV or XLSX file is uploaded once and parsed by the server; the wizard then
 * sends only settings. Steps: 1 Datei, 2 Format (delimiter, quote, header rows, decimal separator, sheet, time zone,
 * with the raw first rows, read anew by the server (POST import/parse) when a setting changes), 3 Spalten (Zeitstempel, Datum, Uhrzeit, Wert → Datenreihe or Ignorieren, with the
 * format), 4 Vorschau (per row values, period, conflicts and errors; "Vorhandene Werte behalten" or "Überschreiben";
 * "Abhängige Datenreihen neu berechnen") and 5 Ergebnis. `?row=<id>` (from a data row's form) preselects the row of
 * the first value column. R11: the preview lists the plausibility warnings per row (count and the first five); with
 * warnings the import needs the box "Warnungen geprüft", and overwritten conflicts need "Grund der Korrektur".
 */

const { t, n, locale } = useI18n()
setObjectsLanguage(locale.value)
watch(locale, (l) => setObjectsLanguage(l))
const auth = useAuthStore()
const nav = useNavigationStore()
const admin = useAdminStore()
const route = useRoute()
const { busy, run } = useBusy()
const uid = 'csv-imp'
const id = (s: string) => `${uid}-${s}`

const step = ref<ImportStep>('file')
const file = shallowRef<UploadedFile | null>(null)
const format = ref<FormatSettings>(initialFormat({ detected: { columns: [] } }, browserTimezone()))
const columns = ref<ColumnSetting[]>([])
const preview = shallowRef<ImportPreview | null>(null)
const previewKey = ref<string | null>(null)
const conflict = ref<'keep' | 'overwrite'>('keep')
const recalculate = ref(false)
const note = ref('')
/* R11: warnings checked, reason of overwritten conflicts, warnings the import answered (409) */
const warningsChecked = ref(false)
const importReason = ref('')
const applyWarnings = ref<string[]>([])
const result = shallowRef<ImportResult | null>(null)
const problem = ref<string | null>(null)
const error = ref<string | null>(null)
const expired = ref(false)
const over = ref(false)
/** the data row given with ?row= */
const presetRow = shallowRef<ColumnSetting['target']>(null)
const picking = ref<number | null>(null)
const heading = ref<HTMLElement | null>(null)

const xlsx = computed(() => isXlsx(file.value?.fileName))
const zones = computed(() => timeZones())
const stepIndex = computed(() => IMPORT_STEPS.indexOf(step.value))

onMounted(async () => {
  void admin.load()
  const raw = route?.query?.row
  const rowId = Number(Array.isArray(raw) ? raw[0] : raw)
  if (Number.isInteger(rowId) && rowId > 0) {
    try {
      const d = await loadObject(auth.http, rowId)
      presetRow.value = { id: rowId, name: nodeName(d.object), attribute: 'Value' }
    } catch {
      presetRow.value = { id: rowId, name: String(rowId), attribute: 'Value' }
    }
  }
})
/* finer site roles: also for "Konfiguration" (edit) users, actions follow their rights */
const forbidden = computed(() => admin.loaded && !admin.visible && !nav.configures)

async function go(s: ImportStep) {
  step.value = s
  problem.value = null
  error.value = null
  await nextTick()
  heading.value?.focus()
}

/* ---------- step 1: file ---------- */
async function upload(f: File | null | undefined) {
  if (!f) return
  problem.value = null
  error.value = null
  const p = fileProblem(f)
  if (p) {
    problem.value = t(p)
    return
  }
  await run(async () => {
    try {
      const answer = await uploadImportFile(auth.http, f)
      file.value = { ...answer, rows: Array.isArray(answer.rows) ? answer.rows : [], detected: answer.detected ?? { columns: [] } }
      format.value = initialFormat(file.value, format.value.timezone || browserTimezone())
      columns.value = initialColumns(file.value.detected.columns ?? [], presetRow.value)
      const body = parseRequest(file.value.token, format.value, isXlsx(file.value.fileName))
      readKey = body ? JSON.stringify(body) : null
      preview.value = null
      result.value = null
      expired.value = false
      await go('format')
    } catch (e) {
      error.value = dataSourceErrorText(e, t)
    }
  })
}

function picked(e: Event) {
  const input = e.target as HTMLInputElement
  void upload(input.files?.[0])
  input.value = ''
}

function dropped(e: DragEvent) {
  over.value = false
  void upload(e.dataTransfer?.files?.[0])
}

/* ---------- step 2: format ---------- */
/* a changed setting reads the file anew (debounced; an older answer is dropped) */
const reading = ref(false)
let parseTimer: ReturnType<typeof setTimeout> | null = null
let parseSeq = 0
const parseKey = computed(() => {
  if (!file.value || step.value !== 'format') return null
  const body = parseRequest(file.value.token, format.value, xlsx.value)
  return body ? JSON.stringify(body) : null
})
/** the settings the shown rows were read with */
let readKey: string | null = null

watch(parseKey, (key) => {
  if (parseTimer) clearTimeout(parseTimer)
  if (!key || key === readKey) return
  parseTimer = setTimeout(() => void reparse(key), 400)
})
onBeforeUnmount(() => {
  if (parseTimer) clearTimeout(parseTimer)
})

async function reparse(key: string) {
  const seq = ++parseSeq
  reading.value = true
  error.value = null
  try {
    const answer = await parseImportFile(auth.http, JSON.parse(key))
    if (seq !== parseSeq || !file.value) return
    file.value = { ...file.value, ...answer, rows: Array.isArray(answer.rows) ? answer.rows : [], detected: answer.detected ?? { columns: [] } }
    columns.value = mergeColumns(columns.value, file.value.detected.columns ?? [], presetRow.value)
    readKey = key
  } catch (e) {
    if (seq === parseSeq) failed(e)
  } finally {
    if (seq === parseSeq) reading.value = false
  }
}

const rawRows = computed(() => (file.value?.rows ?? []).slice(0, 20))
const rawWidth = computed(() => Math.max(file.value?.detected.columns?.length ?? 0, ...rawRows.value.map((r) => r.length), 0))

async function toColumns() {
  if (reading.value) return
  const p = formatProblem(format.value, xlsx.value)
  if (p) {
    problem.value = t(p.problem, p.values ?? {})
    return
  }
  /* a change not read yet: read it first, so the columns match the settings */
  const key = parseKey.value
  if (key && key !== readKey) {
    if (parseTimer) clearTimeout(parseTimer)
    await reparse(key)
    if (key !== readKey) return
  }
  void go('columns')
}

/* ---------- step 3: columns ---------- */
function setRole(c: ColumnSetting, role: ColumnRole) {
  c.role = role
  if (needsFormat(role) && !c.format) c.format = defaultFormat(role)
  if (role === 'value' && !c.target && presetRow.value && !columns.value.some((x) => x.target?.id === presetRow.value!.id)) c.target = presetRow.value
}

function onPick(target: { id: number; name: string }) {
  const c = columns.value.find((x) => x.index === picking.value)
  picking.value = null
  if (c) c.target = { id: target.id, name: target.name, attribute: 'Value' }
}

const examples = (c: ColumnSetting) =>
  (file.value?.rows ?? [])
    .slice(0, 3)
    .map((r) => r[c.index] ?? '')
    .filter((v) => v !== '')
    .join(' · ')

/* ---------- step 4: preview ---------- */
const request = computed(() => (file.value ? importRequest(file.value.token, format.value, columns.value, { conflict: conflict.value, recalculate: recalculate.value, note: note.value, xlsx: xlsx.value }) : null))
/** the settings the preview was made for (conflict, recalculation and note do not change it) */
const settingsKey = computed(() => {
  const r = request.value
  if (!r || 'problem' in r) return null
  const { conflict: _c, recalculate: _r, note: _n, ...rest } = r.request
  void _c
  void _r
  void _n
  return JSON.stringify(rest)
})

function failed(e: unknown) {
  if (errorCode(e) === 'IMPORT_EXPIRED') expired.value = true
  error.value = dataSourceErrorText(e, t)
}

async function toPreview() {
  problem.value = null
  error.value = null
  const r = request.value
  if (!r) return
  if ('problem' in r) {
    problem.value = t(r.problem, r.values ?? {})
    return
  }
  await run(async () => {
    try {
      const answer = await previewImport(auth.http, r.request)
      preview.value = { ...answer, rows: Array.isArray(answer?.rows) ? answer.rows : [], errors: Array.isArray(answer?.errors) ? answer.errors : [] }
      previewKey.value = settingsKey.value
      warningsChecked.value = false
      applyWarnings.value = []
      await go('preview')
    } catch (e) {
      failed(e)
    }
  })
}

const allowedRows = computed(() => (preview.value?.rows ?? []).filter((r) => r.allowed))
const totalValues = computed(() => allowedRows.value.reduce((s, r) => s + (Number(r.values) || 0), 0))
const totalConflicts = computed(() => allowedRows.value.reduce((s, r) => s + (Number(r.conflicts) || 0), 0))
/* R11 */
const rowWarnings = (r: Parameters<typeof importRowWarnings>[0]) => importRowWarnings(r)
const totalWarnings = computed(() => allowedRows.value.reduce((s, r) => s + rowWarnings(r).count, 0) + applyWarnings.value.length)
const reasonNeeded = computed(() => conflict.value === 'overwrite' && totalConflicts.value > 0)
const applyBlocked = computed(() => (totalWarnings.value > 0 && !warningsChecked.value) || (reasonNeeded.value && !reasonOk(importReason.value)))

const headerOf = (column: number) => {
  const c = columns.value.find((x) => x.index === column)
  return c ? columnName(c, t) : t('csvImport.columnN', { n: column + 1 })
}
const reasonText = (reason: string | null | undefined) => (reason === 'NO_RIGHT' ? t('csvImport.noRight') : reason || t('csvImport.skipped'))

async function doImport() {
  const r = request.value
  if (!r || 'problem' in r || previewKey.value !== settingsKey.value) return
  error.value = null
  problem.value = null
  const extras = importApplyExtras({
    conflict: conflict.value,
    conflicts: totalConflicts.value,
    warnings: totalWarnings.value,
    confirmed: warningsChecked.value,
    reason: importReason.value,
  })
  if ('problem' in extras) {
    problem.value = t(extras.problem, { max: 1000 })
    return
  }
  const body: ImportRequest = { ...r.request, ...extras.extras }
  await run(async () => {
    try {
      const answer = await runImport(auth.http, body)
      result.value = { ...answer, rows: Array.isArray(answer?.rows) ? answer.rows : [] }
      await go('result')
    } catch (e) {
      /* R11: the import found warnings the preview did not list: show them, they must be confirmed */
      const warned = e instanceof HttpError && e.status === 409 ? e.json<{ warnings?: unknown }>()?.warnings : null
      if (Array.isArray(warned)) {
        /* per target row `{column, target, count, first: [{timestamp, value, text}]}` */
        applyWarnings.value = warned.flatMap((w) =>
          typeof w === 'string' ? [w] : w && typeof w === 'object' ? importRowWarnings(w as Record<string, unknown>).first.map((x) => x.text) : [],
        ).filter((w) => !!w)
        if (!applyWarnings.value.length) applyWarnings.value = [t('entry.warningUnknown')]
        warningsChecked.value = false
        problem.value = t('corrections.import.confirmMissing')
        return
      }
      failed(e)
    }
  })
}

/* ---------- step 5: result ---------- */
const totals = computed(() => resultTotals(result.value?.rows ?? []))

function again() {
  file.value = null
  columns.value = []
  preview.value = null
  result.value = null
  conflict.value = 'keep'
  recalculate.value = false
  note.value = ''
  warningsChecked.value = false
  importReason.value = ''
  applyWarnings.value = []
  expired.value = false
  void go('file')
}

function uploadAgain() {
  /* the token expired: the file has to be uploaded again (the settings are taken anew from it) */
  expired.value = false
  void go('file')
}

const delimiterLabel = (key: string) => t('csvImport.delimiter.' + key)
</script>

<template>
  <section class="admin-page csv-page" aria-labelledby="csv-title">
    <PageHeader :title="t('admin.nav.adminImport')" title-id="csv-title" :description="t('csvImport.description')" />
    <ErrorState v-if="forbidden" :retry="false">{{ t('admin.forbidden') }}</ErrorState>

    <ol class="csv-steps" :aria-label="t('csvImport.steps')">
      <li v-for="(s, i) in IMPORT_STEPS" :key="s" :class="{ 'is-current': s === step, 'is-done': i < stepIndex }" :aria-current="s === step ? 'step' : undefined">
        <span class="csv-step-n" aria-hidden="true">{{ i + 1 }}</span> {{ t('csvImport.step.' + s) }}
      </li>
    </ol>

    <h2 ref="heading" class="adm-subtitle csv-step-title" tabindex="-1">{{ t('csvImport.stepTitle', { n: stepIndex + 1, name: t('csvImport.step.' + step) }) }}</h2>

    <!-- 1 file -->
    <template v-if="step === 'file'">
      <p v-if="presetRow" class="edit-hint" role="note">{{ t('csvImport.presetRow', { name: presetRow.name }) }}</p>
      <div class="iso-upload csv-drop" :class="{ 'is-over': over }" @dragenter.prevent="over = true" @dragover.prevent="over = true" @dragleave.prevent="over = false" @drop.prevent="dropped">
        <input :id="id('file')" type="file" :accept="IMPORT_ACCEPT" :disabled="busy" :aria-describedby="id('drop')" @change="picked" />
        <label :for="id('file')" class="btn btn-secondary" :aria-disabled="busy ? 'true' : undefined">{{ t('csvImport.choose') }}</label>
        <p :id="id('drop')" class="edit-hint">{{ t('csvImport.drop') }}</p>
      </div>
      <LoadingState v-if="busy" :rows="1" />
    </template>

    <!-- 2 format -->
    <template v-else-if="step === 'format' && file">
      <p class="csv-file" role="status">
        {{ t('csvImport.file', { name: file.fileName }) }}<template v-if="file.totalRows != null"> · {{ t('csvImport.totalRows', { n: n(file.totalRows) }) }}</template>
      </p>
      <form :id="id('format')" class="obj-clean-grid csv-format" novalidate @submit.prevent="toColumns">
        <span v-if="xlsx && file.sheets?.length" class="edit-field">
          <label :for="id('sheet')">{{ t('csvImport.sheet') }}</label>
          <select :id="id('sheet')" v-model="format.sheet">
            <option v-for="s in file.sheets" :key="s" :value="s">{{ s }}</option>
          </select>
        </span>
        <template v-if="!xlsx">
          <span class="edit-field">
            <label :for="id('delim')">{{ t('csvImport.delimiterLabel') }}</label>
            <select :id="id('delim')" v-model="format.delimiter">
              <option v-for="d in DELIMITERS" :key="d.key" :value="d.value">{{ delimiterLabel(d.key) }}</option>
              <option v-if="!DELIMITERS.some((d) => d.value === format.delimiter)" :value="format.delimiter">{{ format.delimiter }}</option>
            </select>
          </span>
          <span class="edit-field">
            <label :for="id('quote')">{{ t('csvImport.quote') }}</label>
            <select :id="id('quote')" v-model="format.quote">
              <option value='"'>"</option>
              <option value="'">'</option>
              <option value="">{{ t('csvImport.noQuote') }}</option>
            </select>
          </span>
          <span class="edit-field">
            <label :for="id('charset')">{{ t('csvImport.charset') }}</label>
            <input :id="id('charset')" v-model="format.charset" type="text" :list="id('charsets')" />
            <datalist :id="id('charsets')">
              <option value="UTF-8" />
              <option value="ISO-8859-1" />
              <option value="windows-1252" />
            </datalist>
          </span>
        </template>
        <span class="edit-field">
          <label :for="id('header')">{{ t('csvImport.headerRows') }}</label>
          <input :id="id('header')" v-model="format.headerRows" type="number" min="0" step="1" inputmode="numeric" />
        </span>
        <span class="edit-field">
          <label :for="id('dec')">{{ t('csvImport.decimalSeparator') }}</label>
          <select :id="id('dec')" v-model="format.decimalSeparator">
            <option value=",">{{ t('csvImport.decimalComma') }}</option>
            <option value=".">{{ t('csvImport.decimalPoint') }}</option>
          </select>
        </span>
        <span class="edit-field">
          <label :for="id('thousand')">{{ t('csvImport.thousandSeparator') }}</label>
          <select :id="id('thousand')" v-model="format.thousandSeparator">
            <option value="">{{ t('csvImport.none') }}</option>
            <option value=".">.</option>
            <option value=",">,</option>
            <option value=" ">{{ t('csvImport.delimiter.space') }}</option>
            <option value="'">'</option>
          </select>
        </span>
        <span class="edit-field">
          <label :for="id('tz')">{{ t('csvImport.timezone') }}</label>
          <input :id="id('tz')" v-model="format.timezone" type="text" :list="id('zones')" />
          <datalist :id="id('zones')">
            <option v-for="z in zones" :key="z" :value="z" />
          </datalist>
        </span>
      </form>

      <h3 class="adm-subtitle">{{ t('csvImport.rawTitle') }}</h3>
      <p class="edit-hint">{{ t('csvImport.rawHint') }}</p>
      <LoadingState v-if="reading" :rows="3" />
      <EmptyState v-if="!rawRows.length">{{ t('csvImport.noRows') }}</EmptyState>
      <div v-else class="obj-inputs-wrap csv-raw-wrap">
        <table class="mod-table obj-bulk-table csv-raw">
          <caption class="visually-hidden">{{ t('csvImport.rawTitle') }}</caption>
          <thead>
            <tr>
              <th v-for="i in rawWidth" :key="i" scope="col">{{ file.detected.columns?.[i - 1]?.header || t('csvImport.columnN', { n: i }) }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(r, k) in rawRows" :key="k">
              <td v-for="i in rawWidth" :key="i">{{ r[i - 1] ?? '' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>

    <!-- 3 columns -->
    <template v-else-if="step === 'columns' && file">
      <p class="edit-hint">{{ t('csvImport.columnsHint') }}</p>
      <div class="obj-inputs-wrap">
        <table class="mod-table obj-bulk-table csv-columns">
          <caption class="visually-hidden">{{ t('csvImport.step.columns') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('csvImport.col.column') }}</th>
              <th scope="col">{{ t('csvImport.col.examples') }}</th>
              <th scope="col">{{ t('csvImport.col.role') }}</th>
              <th scope="col">{{ t('csvImport.col.formatOrRow') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="c in columns" :key="c.index" :data-column="c.index" :class="{ 'is-skipped': c.role === 'ignore' }">
              <th scope="row">{{ columnName(c, t) }}</th>
              <td class="csv-examples">{{ examples(c) || '–' }}</td>
              <td>
                <select :value="c.role" :aria-label="t('csvImport.roleOf', { name: columnName(c, t) })" @change="setRole(c, ($event.target as HTMLSelectElement).value as ColumnRole)">
                  <option v-for="r in COLUMN_ROLES" :key="r" :value="r">{{ t('csvImport.role.' + r) }}</option>
                </select>
              </td>
              <td>
                <template v-if="needsFormat(c.role)">
                  <input v-model="c.format" type="text" :list="id('fmt-' + c.role)" :aria-label="t('csvImport.formatOf', { name: columnName(c, t) })" />
                </template>
                <span v-else-if="c.role === 'value'" class="obj-inline csv-row">
                  <span v-if="c.target" class="csv-target">{{ c.target.name }} <span class="muted">({{ c.target.id }})</span></span>
                  <span v-else class="muted">{{ t('csvImport.noRow') }}</span>
                  <button type="button" class="btn btn-secondary btn-sm" data-action="row" :aria-label="t('csvImport.chooseRowOf', { name: columnName(c, t) })" @click="picking = c.index">
                    {{ t('csvImport.chooseRow') }}
                  </button>
                </span>
                <span v-else class="muted">–</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <datalist :id="id('fmt-dateTime')"><option v-for="f in DATE_TIME_FORMATS" :key="f" :value="f" /></datalist>
      <datalist :id="id('fmt-date')"><option v-for="f in DATE_FORMATS" :key="f" :value="f" /></datalist>
      <datalist :id="id('fmt-time')"><option v-for="f in TIME_FORMATS" :key="f" :value="f" /></datalist>
      <p class="edit-hint">{{ t('csvImport.formatHint') }}</p>
    </template>

    <!-- 4 preview -->
    <template v-else-if="step === 'preview' && preview">
      <p role="status">{{ t('csvImport.previewSummary', { rows: allowedRows.length, values: n(totalValues), conflicts: n(totalConflicts) }) }}</p>
      <div class="obj-inputs-wrap">
        <table class="mod-table obj-recalc-table csv-preview">
          <caption class="visually-hidden">{{ t('csvImport.step.preview') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('csvImport.col.row') }}</th>
              <th scope="col">{{ t('csvImport.col.column') }}</th>
              <th scope="col" class="obj-num">{{ t('csvImport.col.values') }}</th>
              <th scope="col">{{ t('csvImport.col.period') }}</th>
              <th scope="col" class="obj-num">{{ t('csvImport.col.conflicts') }}</th>
              <th scope="col" class="obj-num">{{ t('csvImport.col.errors') }}</th>
              <th scope="col">{{ t('corrections.import.col') }}</th>
              <th scope="col">{{ t('csvImport.col.state') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in preview.rows" :key="r.column" :class="{ 'is-skipped': !r.allowed }" :data-column="r.column">
              <th scope="row">
                {{ importTargetText(r.target) }}<span v-if="r.target?.unit" class="muted"> [{{ r.target.unit }}]</span>
                <span v-if="importTargetPath(r.target)" class="muted obj-recalc-path">{{ importTargetPath(r.target) }}</span>
              </th>
              <td>{{ headerOf(r.column) }}</td>
              <td class="obj-num">{{ n(Number(r.values) || 0) }}</td>
              <td class="obj-recalc-span">{{ r.first ? tsText(r.first, locale) + ' – ' + tsText(r.last, locale) : '–' }}</td>
              <td class="obj-num">{{ n(Number(r.conflicts) || 0) }}</td>
              <td class="obj-num" :class="{ 'iso-field-error': r.errors > 0 }">{{ n(Number(r.errors) || 0) }}</td>
              <td class="csv-warnings">
                <template v-if="rowWarnings(r).count">
                  <strong>{{ t('corrections.import.count', { n: n(rowWarnings(r).count) }, rowWarnings(r).count) }}</strong>
                  <ul class="corr-import-warnings">
                    <li v-for="(w, i) in rowWarnings(r).first" :key="i">
                      <template v-if="w.timestamp">{{ tsText(w.timestamp, locale) }}<template v-if="w.value != null"> · {{ w.value }}</template>: </template>{{ w.text }}
                    </li>
                  </ul>
                  <span v-if="rowWarnings(r).count > rowWarnings(r).first.length" class="muted">{{ t('corrections.import.more', { n: n(rowWarnings(r).count - rowWarnings(r).first.length) }) }}</span>
                </template>
                <template v-else>–</template>
              </td>
              <td>{{ r.allowed ? t('csvImport.willImport') : reasonText(r.reason) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="preview.skippedLines" class="edit-hint">{{ t('csvImport.skippedLines', { n: preview.skippedLines }, preview.skippedLines) }}</p>
      <template v-if="preview.errors?.length">
        <h3 class="adm-subtitle">{{ t('csvImport.parseErrors') }}</h3>
        <ul class="obj-job-errors csv-errors">
          <li v-for="(e, i) in preview.errors" :key="i" class="iso-field-error">
            {{ t('csvImport.errorLine', { line: e.line, column: e.column != null ? headerOf(e.column) : '–', message: e.message }) }}
          </li>
        </ul>
      </template>

      <fieldset class="edit-field csv-conflict">
        <legend>{{ t('csvImport.conflictLegend') }}</legend>
        <label class="adm-check"><input v-model="conflict" type="radio" value="keep" :name="id('conflict')" :disabled="busy" /> {{ t('csvImport.keep') }}</label>
        <label class="adm-check"><input v-model="conflict" type="radio" value="overwrite" :name="id('conflict')" :disabled="busy" /> {{ t('csvImport.overwrite') }}</label>
      </fieldset>
      <CorrectionReason v-if="reasonNeeded" v-model="importReason" :disabled="busy" />
      <div v-if="applyWarnings.length" class="alert alert-error csv-apply-warnings" role="alert">
        <strong>{{ t('entry.warningsTitle') }}</strong>
        <ul class="corr-import-warnings">
          <li v-for="(w, i) in applyWarnings.slice(0, 5)" :key="i">{{ w }}</li>
        </ul>
      </div>
      <label v-if="totalWarnings > 0" class="adm-check csv-warnings-checked">
        <input v-model="warningsChecked" type="checkbox" :disabled="busy" /> {{ t('corrections.import.checked', { n: n(totalWarnings) }) }}
      </label>
      <label class="adm-check"><input v-model="recalculate" type="checkbox" :disabled="busy" /> {{ t('csvImport.recalculate') }}</label>
      <div class="edit-field">
        <label :for="id('note')">{{ t('csvImport.note') }}</label>
        <input :id="id('note')" v-model="note" type="text" maxlength="200" :disabled="busy" />
      </div>
    </template>

    <!-- 5 result -->
    <template v-else-if="step === 'result' && result">
      <p class="alert alert-ok edit-result" role="status">{{ t('csvImport.resultSummary', { written: n(totals.written), kept: n(totals.kept), failed: n(totals.failed) }) }}</p>
      <div class="obj-inputs-wrap">
        <table class="mod-table obj-recalc-table csv-result">
          <caption class="visually-hidden">{{ t('csvImport.step.result') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('csvImport.col.row') }}</th>
              <th scope="col">{{ t('csvImport.col.column') }}</th>
              <th scope="col" class="obj-num">{{ t('csvImport.col.written') }}</th>
              <th scope="col" class="obj-num">{{ t('csvImport.col.kept') }}</th>
              <th scope="col" class="obj-num">{{ t('csvImport.col.failed') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in result.rows" :key="r.column" :class="{ 'is-skipped': r.allowed === false }">
              <th scope="row">
                {{ importTargetText(r.target) }}
                <span v-if="r.allowed === false" class="muted adm-reason-line">{{ reasonText(r.reason) }}</span>
              </th>
              <td>{{ headerOf(r.column) }}</td>
              <td class="obj-num">{{ n(Number(r.written) || 0) }}</td>
              <td class="obj-num">{{ n(Number(r.kept) || 0) }}</td>
              <td class="obj-num" :class="{ 'iso-field-error': r.failed > 0 }">{{ n(Number(r.failed) || 0) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="result.dependents" class="edit-hint">{{ t('csvImport.dependents', { rows: n(result.dependents.rows), samples: n(result.dependents.samples) }) }}</p>
    </template>

    <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
    <p v-if="error" class="alert alert-error edit-error" role="alert">
      {{ error }}
      <button v-if="expired" type="button" class="btn-link" data-action="upload-again" @click="uploadAgain">{{ t('csvImport.uploadAgain') }}</button>
    </p>

    <div class="edit-actions csv-nav">
      <template v-if="step === 'format'">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="again">{{ t('csvImport.otherFile') }}</button>
        <button type="submit" :form="id('format')" class="btn btn-primary" data-action="next" :disabled="busy || reading">{{ t('csvImport.next') }}</button>
      </template>
      <template v-else-if="step === 'columns'">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="go('format')">{{ t('csvImport.back') }}</button>
        <button type="button" class="btn btn-primary" data-action="next" :disabled="busy" @click="toPreview">{{ busy ? t('admin.loading') : t('csvImport.toPreview') }}</button>
      </template>
      <template v-else-if="step === 'preview'">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="go('columns')">{{ t('csvImport.back') }}</button>
        <button type="button" class="btn btn-primary" data-action="import" :disabled="busy || !allowedRows.length || previewKey !== settingsKey || applyBlocked" @click="doImport">
          {{ busy ? t('csvImport.importing') : t('csvImport.import') }}
        </button>
      </template>
      <template v-else-if="step === 'result'">
        <button type="button" class="btn btn-primary" data-action="again" @click="again">{{ t('csvImport.again') }}</button>
      </template>
    </div>

    <ObjectPickerDialog v-if="picking != null" :title="t('csvImport.pickRow')" :hint="t('csvImport.pickRowHint')" @pick="onPick" @close="picking = null" />
  </section>
</template>
