<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createExport, deleteExport, exportLink, loadJobs, type ExportJob, type PartsAnswer, type ScopesAnswer } from '../../api/exports'
import {
  anyActive,
  browserTimeZone,
  emptyExportForm,
  exportBody,
  exportErrorText,
  exportProblems,
  isActive,
  jobBadge,
  partChoices,
  POLL_MS,
  matchingPreset,
  presetSelection,
  progressPercent,
  scopeById,
  shortSha,
  stateVariant,
  upsertJob,
  usesAggregation,
  usesPeriod,
  withoutLocked,
} from '../../admin/exports'
import { bytesText } from '../../admin/services'
import { tsText } from '../../admin/objects'
import { openDownload } from '../../iso/download'
import { useAuthStore } from '../../stores/auth'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import PartPicker from './PartPicker.vue'
import LoadingState from '../page/LoadingState.vue'
import ErrorState from '../page/ErrorState.vue'
import EmptyState from '../page/EmptyState.vue'
import StatusBadge from '../page/StatusBadge.vue'

/*
 * "Export" tab (tender point 16): scope (organisation or building, optionally a subtree by object id), the parts with
 * their descriptions and presets, period, aggregation and Excel; "Export starten" queues a server job. Below the jobs
 * with state, size, SHA-256, download and delete. While a job waits or runs the list is reloaded every few seconds
 * (stops when none is active or the page is left).
 */

/**
 * `site`: the scope chosen by the page's site select (design system 5, single-site page); when given, the form has no
 * scope select of its own and follows it.
 */
const props = defineProps<{ catalog: PartsAnswer; scopes: ScopesAnswer; initialScope?: number | null; initialPreset?: string | null; site?: number | null }>()
const { t, locale } = useI18n()
const auth = useAuthStore()

const known = (id: number | null | undefined): id is number => id != null && !!scopeById(props.scopes.scopes, id)
const firstScope = known(props.site) ? props.site : known(props.initialScope) ? props.initialScope : (props.scopes.scopes[0]?.id ?? null)
const form = ref(emptyExportForm(firstScope))
const siteControlled = computed(() => props.site !== undefined)
watch(
  () => props.site,
  (id) => {
    if (known(id)) form.value.scope = id
  },
)
const scope = computed(() => scopeById(props.scopes.scopes, form.value.scope))
const canManage = computed(() => props.scopes.sysAdmin || scope.value?.canManage === true)
const parts = computed(() => partChoices(props.catalog.parts ?? [], canManage.value))
const presets = computed(() => props.catalog.presets ?? [])
const aggregations = computed(() => (props.catalog.aggregations?.length ? props.catalog.aggregations : ['NONE']))
const withPeriod = computed(() => usesPeriod(form.value.parts, parts.value))
const withAggregation = computed(() => usesAggregation(form.value.parts, parts.value))
const keepDays = computed(() => props.catalog.limits?.keepDays ?? 7)

if (props.initialPreset) {
  const preset = presets.value.find((p) => p.id === props.initialPreset)
  if (preset) form.value.parts = presetSelection(preset, parts.value)
}

/* the handover package hands over everything: choosing it switches to the whole period */
watch(
  () => matchingPreset(form.value.parts, presets.value),
  (preset) => {
    if (preset === 'handover') form.value.allTime = true
  },
  { immediate: true },
)

/* a scope the user does not manage: handover parts drop out */
watch(parts, (list) => {
  form.value.parts = withoutLocked(form.value.parts, list)
})

const submitted = ref(false)
const problems = computed(() => exportProblems(form.value, parts.value, props.catalog.limits?.maxYears ?? 20))
const shown = computed(() => (submitted.value ? problems.value : []))
const starting = ref(false)
const startError = ref<string | null>(null)
const message = ref<string | null>(null)

/* ---------------------------------------------------------------- jobs */

const jobs = shallowRef<ExportJob[]>([])
const jobsState = ref<'loading' | 'ready' | 'error'>('loading')
const all = ref(false)
const pending = ref<Record<string, boolean>>({})
const rowNotes = ref<Record<string, string>>({})
const deleting = shallowRef<ExportJob | null>(null)
const deleteError = ref<string | null>(null)
let timer: ReturnType<typeof setTimeout> | null = null
let seq = 0
let alive = true

function stopPolling() {
  if (timer) clearTimeout(timer)
  timer = null
}

function schedulePoll() {
  stopPolling()
  if (alive && anyActive(jobs.value)) timer = setTimeout(() => void fetchJobs(true), POLL_MS)
}

async function fetchJobs(quiet = false) {
  const mine = ++seq
  if (!quiet) jobsState.value = 'loading'
  try {
    const answer = await loadJobs(auth.http, all.value)
    if (mine !== seq || !alive) return
    jobs.value = Array.isArray(answer?.jobs) ? answer.jobs.filter((j) => j && typeof j.id === 'string') : []
    jobsState.value = 'ready'
  } catch {
    if (mine !== seq || !alive) return
    if (!quiet) jobsState.value = 'error'
  }
  schedulePoll()
}

watch(all, () => void fetchJobs())
onMounted(() => void fetchJobs())
onBeforeUnmount(() => {
  alive = false
  stopPolling()
})

async function start() {
  submitted.value = true
  message.value = null
  startError.value = null
  if (problems.value.length || starting.value) return
  starting.value = true
  try {
    const job = await createExport(auth.http, exportBody(form.value, parts.value, browserTimeZone(), locale.value))
    if (job && typeof job.id === 'string') jobs.value = upsertJob(jobs.value, job)
    message.value = t('exports.started', { name: job?.name ?? scope.value?.name ?? '' })
    submitted.value = false
    schedulePoll()
  } catch (e) {
    startError.value = exportErrorText(e, t)
    if (e && typeof e === 'object') void fetchJobs(true)
  } finally {
    starting.value = false
  }
}

async function download(job: ExportJob) {
  if (pending.value[job.id]) return
  pending.value = { ...pending.value, [job.id]: true }
  rowNotes.value = { ...rowNotes.value, [job.id]: '' }
  try {
    const link = await exportLink(auth.http, job.id)
    openDownload(link.url, job.fileName || job.name + '.zip')
  } catch (e) {
    rowNotes.value = { ...rowNotes.value, [job.id]: exportErrorText(e, t) }
    void fetchJobs(true)
  } finally {
    pending.value = { ...pending.value, [job.id]: false }
  }
}

function askDelete(job: ExportJob) {
  deleteError.value = null
  deleting.value = job
}

async function confirmDelete() {
  const job = deleting.value
  if (!job || pending.value[job.id]) return
  pending.value = { ...pending.value, [job.id]: true }
  try {
    await deleteExport(auth.http, job.id)
    deleting.value = null
    message.value = isActive(job) ? t('exports.jobs.cancelled', { name: job.name }) : t('exports.jobs.deleted', { name: job.name })
    await fetchJobs(true)
  } catch (e) {
    deleteError.value = exportErrorText(e, t)
  } finally {
    pending.value = { ...pending.value, [job.id]: false }
  }
}

const ts = (v: string | null | undefined) => tsText(v, locale.value)
const size = (n: number | null | undefined) => bytesText(n, locale.value)
const partName = (id: string) => props.catalog.parts?.find((p) => p.id === id)?.name ?? id
const partsText = (job: ExportJob) => (job.parts ?? []).map(partName).join(', ')
const periodText = (job: ExportJob) => (job.allTime ? t('exports.jobs.allTime') : job.from && job.until ? t('exports.jobs.period', { from: job.from.slice(0, 10), until: job.until.slice(0, 10) }) : '')
function progressText(job: ExportJob): string {
  const pct = progressPercent(job)
  const part = job.progress?.part ? partName(job.progress.part) : ''
  if (pct == null) return part
  return part ? t('exports.jobs.progress', { part, pct }) : pct + ' %'
}
const FAILURES = ['TOO_LARGE', 'DISK_FULL', 'INTERRUPTED', 'PART_RIGHTS', 'SCOPE']
function failureText(job: ExportJob): string {
  const code = job.error?.code
  if (code && FAILURES.includes(code)) return t('exports.failure.' + code)
  return job.error?.message || code || ''
}
defineExpose({ fetchJobs })
</script>

<template>
  <div>
    <section class="exp-section" aria-labelledby="exp-new-title">
      <h2 id="exp-new-title" class="adm-subtitle">{{ t('exports.new.title') }}</h2>
      <p class="muted adm-hint">{{ t('exports.new.hint', { days: keepDays }) }}</p>
      <p v-if="!scopes.scopes.length" class="muted">{{ t('exports.new.noScopes') }}</p>
      <form v-else class="exp-form" novalidate @submit.prevent="start">
        <div class="exp-row">
          <div v-if="!siteControlled" class="edit-field is-wide">
            <label for="exp-scope">{{ t('exports.new.scope') }}<span class="iso-req" aria-hidden="true"> *</span></label>
            <select id="exp-scope" v-model="form.scope" :disabled="starting" aria-describedby="exp-scope-hint">
              <option v-for="s in scopes.scopes" :key="s.id" :value="s.id">{{ s.path || s.name }}</option>
            </select>
            <p id="exp-scope-hint" class="edit-hint">{{ canManage ? t('exports.new.scopeManager') : t('exports.new.scopeReader') }}</p>
          </div>
          <p v-else class="edit-hint exp-scope-hint is-wide">{{ canManage ? t('exports.new.scopeManager') : t('exports.new.scopeReader') }}</p>
          <div class="edit-field">
            <label for="exp-subtree">{{ t('exports.new.subtree') }}</label>
            <input id="exp-subtree" v-model="form.subtree" type="text" inputmode="numeric" autocomplete="off" :disabled="starting" :aria-invalid="shown.includes('subtree') ? 'true' : undefined" aria-describedby="exp-subtree-hint" />
            <p id="exp-subtree-hint" class="edit-hint">{{ t('exports.new.subtreeHint') }}</p>
            <p v-if="shown.includes('subtree')" class="iso-field-error">{{ t('exports.problem.subtree') }}</p>
          </div>
        </div>

        <PartPicker v-model="form.parts" :parts="parts" :presets="presets" :can-manage="canManage" id-prefix="exp" :disabled="starting" :invalid="shown.includes('parts')" />

        <div v-if="withPeriod" class="edit-field">
          <label class="iso-edit-check"><input v-model="form.allTime" type="checkbox" data-action="all-time" :disabled="starting" aria-describedby="exp-alltime-hint" /> {{ t('exports.new.allTime') }}</label>
          <p id="exp-alltime-hint" class="edit-hint">{{ t('exports.new.allTimeHint') }}</p>
        </div>
        <div class="exp-row">
          <template v-if="withPeriod && !form.allTime">
            <div class="edit-field">
              <label for="exp-from">{{ t('exports.new.from') }}<span class="iso-req" aria-hidden="true"> *</span></label>
              <input id="exp-from" v-model="form.from" type="date" :disabled="starting" :aria-invalid="shown.includes('from') || shown.includes('order') ? 'true' : undefined" />
            </div>
            <div class="edit-field">
              <label for="exp-until">{{ t('exports.new.until') }}<span class="iso-req" aria-hidden="true"> *</span></label>
              <input id="exp-until" v-model="form.until" type="date" :disabled="starting" :aria-invalid="shown.includes('until') || shown.includes('order') ? 'true' : undefined" />
            </div>
          </template>
          <div v-if="withAggregation" class="edit-field">
            <label for="exp-aggregation">{{ t('exports.new.aggregation') }}</label>
            <select id="exp-aggregation" v-model="form.aggregation" :disabled="starting" aria-describedby="exp-aggregation-hint">
              <option v-for="a in aggregations" :key="a" :value="a">{{ t('exports.aggregation.' + a) }}</option>
            </select>
            <p id="exp-aggregation-hint" class="edit-hint">{{ t('exports.new.aggregationHint') }}</p>
          </div>
          <div class="edit-field">
            <label class="iso-edit-check"><input v-model="form.xlsx" type="checkbox" :disabled="starting" /> {{ t('exports.new.xlsx') }}</label>
          </div>
        </div>
        <p v-if="!withPeriod && form.parts.length" class="muted">{{ t('exports.new.noPeriod') }}</p>
        <p v-if="shown.includes('from') || shown.includes('until')" class="iso-field-error">{{ t('exports.problem.period') }}</p>
        <p v-if="shown.includes('order')" class="iso-field-error">{{ t('exports.problem.order') }}</p>
        <p v-if="shown.includes('years')" class="iso-field-error">{{ t('exports.problem.years', { n: catalog.limits?.maxYears ?? 20 }) }}</p>
        <p v-if="shown.includes('scope')" class="iso-field-error">{{ t('exports.problem.scope') }}</p>

        <div class="exp-row">
          <div class="edit-field is-wide">
            <label for="exp-name">{{ t('exports.new.name') }}</label>
            <input id="exp-name" v-model="form.name" type="text" maxlength="120" autocomplete="off" :placeholder="scope?.name ?? ''" :disabled="starting" />
          </div>
          <div class="edit-field">
            <button type="submit" class="btn btn-primary" data-action="start" :disabled="starting">{{ starting ? t('exports.new.starting') : t('exports.new.start') }}</button>
          </div>
        </div>
        <p v-if="startError" class="alert alert-error" role="alert">{{ startError }}</p>
      </form>
      <div role="status" aria-live="polite">
        <p v-if="message" class="alert alert-ok">{{ message }}</p>
      </div>
    </section>

    <section class="exp-section" aria-labelledby="exp-jobs-title">
      <div class="mod-head">
        <h2 id="exp-jobs-title" class="adm-subtitle">{{ t('exports.jobs.title') }}</h2>
        <span class="adm-actions">
          <label v-if="scopes.sysAdmin" class="iso-edit-check"><input v-model="all" type="checkbox" data-action="all" /> {{ t('exports.jobs.all') }}</label>
          <button type="button" class="btn btn-secondary btn-sm" data-action="reload" :disabled="jobsState === 'loading'" @click="fetchJobs()">{{ t('services.refresh') }}</button>
        </span>
      </div>
      <p class="muted adm-hint">{{ t('exports.jobs.hint', { days: keepDays }) }}</p>
      <LoadingState v-if="jobsState === 'loading' && !jobs.length" />
      <ErrorState v-else-if="jobsState === 'error'" @retry="fetchJobs()">{{ t('exports.jobs.loadError') }}</ErrorState>
      <EmptyState v-else-if="!jobs.length">{{ t('exports.jobs.empty') }}</EmptyState>
      <div v-else class="mod-table-wrap">
        <table class="mod-table exp-jobs">
          <caption class="visually-hidden">{{ t('exports.jobs.title') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('exports.jobs.col.name') }}</th>
              <th scope="col">{{ t('exports.jobs.col.state') }}</th>
              <th scope="col">{{ t('exports.jobs.col.created') }}</th>
              <th scope="col">{{ t('exports.jobs.col.size') }}</th>
              <th scope="col">{{ t('exports.jobs.col.sha') }}</th>
              <th scope="col"><span class="visually-hidden">{{ t('exports.jobs.col.actions') }}</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="j in jobs" :key="j.id" class="mod-row" :data-job="j.id">
              <th scope="row">
                <span class="adm-name">{{ j.name }}</span>
                <span class="muted adm-reason-line">{{ j.scope?.path || j.scope?.name }}</span>
                <span class="muted adm-reason-line">{{ partsText(j) }}</span>
                <span v-if="periodText(j)" class="muted adm-reason-line">{{ periodText(j) }}</span>
                <span v-if="all && j.createdBy?.account" class="muted adm-reason-line">{{ t('exports.jobs.by', { user: j.createdBy.account }) }}</span>
                <span v-if="j.schedule" class="muted adm-reason-line">{{ t('exports.jobs.scheduled') }}</span>
              </th>
              <td>
                <StatusBadge :variant="stateVariant(jobBadge(j.state).cls)" :data-state="jobBadge(j.state).key">{{ t('exports.state.' + jobBadge(j.state).key) }}</StatusBadge>
                <span v-if="j.state === 'running' && progressText(j)" class="exp-progress">{{ progressText(j) }}</span>
                <span v-if="j.state === 'done' && j.expires" class="exp-progress">{{ t('exports.jobs.expires', { time: ts(j.expires) }) }}</span>
                <span v-if="failureText(j)" class="exp-error-line">{{ failureText(j) }}</span>
              </td>
              <td class="nowrap">{{ ts(j.created) }}</td>
              <td class="adm-num nowrap">{{ j.bytes != null ? size(j.bytes) : '–' }}</td>
              <td><span class="exp-sha" :title="j.sha256 || undefined">{{ shortSha(j.sha256) }}</span></td>
              <td>
                <div class="exp-actions">
                  <button v-if="j.state === 'done'" type="button" class="btn btn-secondary btn-sm" data-action="download" :disabled="pending[j.id]" :aria-label="t('exports.jobs.downloadOf', { name: j.name })" @click="download(j)">
                    {{ pending[j.id] ? t('exports.jobs.downloading') : t('exports.jobs.download') }}
                  </button>
                  <button v-if="isActive(j) || j.state === 'done'" type="button" class="btn btn-secondary btn-sm" data-action="delete" :disabled="pending[j.id]" :aria-label="(isActive(j) ? t('exports.jobs.cancel') : t('exports.jobs.delete')) + ': ' + j.name" @click="askDelete(j)">
                    {{ isActive(j) ? t('exports.jobs.cancel') : t('exports.jobs.delete') }}
                  </button>
                </div>
                <span v-if="rowNotes[j.id]" class="exp-error-line" role="alert">{{ rowNotes[j.id] }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <ConfirmDialog
      v-if="deleting"
      :title="isActive(deleting) ? t('exports.jobs.cancelTitle') : t('exports.jobs.deleteTitle')"
      :message="isActive(deleting) ? t('exports.jobs.cancelQuestion', { name: deleting.name }) : t('exports.jobs.deleteQuestion', { name: deleting.name })"
      :confirm-label="isActive(deleting) ? t('exports.jobs.cancelConfirm') : t('exports.jobs.delete')"
      :busy="!!pending[deleting.id]"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="deleting = null"
    />
  </div>
</template>
