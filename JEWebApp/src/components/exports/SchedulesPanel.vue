<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createSchedule, deleteSchedule, loadSchedules, runSchedule, updateSchedule, type ExportSchedule, type PartsAnswer, type ScopesAnswer } from '../../api/exports'
import {
  browserTimeZone,
  expandParts,
  exportErrorText,
  jobBadge,
  newScheduleForm,
  partChoices,
  PERIODS,
  RHYTHMS,
  scheduleBody,
  scheduleForm,
  scheduleProblems,
  scopeById,
  statusOf,
  TARGETS,
  usesAggregation,
  withoutLocked,
  stateVariant,
  type ScheduleForm,
} from '../../admin/exports'
import { tsText } from '../../admin/objects'
import { bytesText } from '../../admin/services'
import { useAuthStore } from '../../stores/auth'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EditDialog from '../edit/EditDialog.vue'

/* design system 8: the panel asks before unsaved entries are discarded */
const editDialog = ref<InstanceType<typeof EditDialog> | null>(null)
import PartPicker from './PartPicker.vue'
import LoadingState from '../page/LoadingState.vue'
import ErrorState from '../page/ErrorState.vue'
import EmptyState from '../page/EmptyState.vue'
import MoreMenu from '../page/MoreMenu.vue'
import StatusBadge from '../page/StatusBadge.vue'

/*
 * "Geplante Exporte" (tender point 16): the "Data Export Job" objects the user may read with rhythm, target, last run
 * and next run; create and change them (parts with descriptions, period rule, rhythm, target folder / SFTP / e-mail),
 * "Jetzt ausführen" and delete (recycle bin). The export runs with the rights of the user who saved it last. SFTP
 * password and private key are write-only: the form only says whether one is stored and offers to keep, replace or
 * remove it.
 */

const props = defineProps<{ catalog: PartsAnswer; scopes: ScopesAnswer }>()
const emit = defineEmits<{ started: [] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()

const manageable = computed(() => props.scopes.scopes.filter((s) => props.scopes.sysAdmin || s.canManage))
const folderTarget = computed(() => props.catalog.limits?.folderTarget === true)
const enabledOnServer = computed(() => props.catalog.limits?.schedules !== false)
const targets = computed(() => TARGETS.filter((x) => x !== 'FOLDER' || folderTarget.value))
const aggregations = computed(() => (props.catalog.aggregations?.length ? props.catalog.aggregations : ['NONE']))

const list = shallowRef<ExportSchedule[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const message = ref<string | null>(null)
const rowNotes = ref<Record<number, string>>({})
const pending = ref<Record<number, boolean>>({})

async function fetchList() {
  state.value = 'loading'
  try {
    const answer = await loadSchedules(auth.http)
    list.value = Array.isArray(answer?.schedules) ? answer.schedules.filter((s) => s && typeof s.id === 'number') : []
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}
onMounted(() => void fetchList())

/* ---------------------------------------------------------------- dialog */

const form = ref<ScheduleForm | null>(null)
const submitted = ref(false)
const saving = ref(false)
const saveError = ref<string | null>(null)
const formScope = computed(() => (form.value ? scopeById(props.scopes.scopes, form.value.scope) : null))
const canManageForm = computed(() => props.scopes.sysAdmin || formScope.value?.canManage === true)
const parts = computed(() => partChoices(props.catalog.parts ?? [], canManageForm.value))
const problems = computed(() => (form.value ? scheduleProblems(form.value) : []))
const shown = computed(() => (submitted.value ? problems.value : []))
const withAggregation = computed(() => (form.value ? usesAggregation(form.value.parts, parts.value) : false))

watch(parts, (p) => {
  if (form.value) form.value.parts = withoutLocked(form.value.parts, p)
})

function openNew() {
  message.value = null
  saveError.value = null
  submitted.value = false
  const f = newScheduleForm(manageable.value[0]?.id ?? null, locale.value === 'en' ? 'en' : 'de', browserTimeZone())
  if (!folderTarget.value && f.target === 'FOLDER') f.target = 'EMAIL'
  form.value = f
}

function openEdit(s: ExportSchedule) {
  message.value = null
  saveError.value = null
  submitted.value = false
  const f = scheduleForm(s, browserTimeZone())
  f.parts = expandParts(f.parts, props.catalog.presets ?? [])
  form.value = f
}

async function save() {
  const f = form.value
  if (!f) return
  submitted.value = true
  saveError.value = null
  if (problems.value.length || saving.value) return
  saving.value = true
  try {
    const body = scheduleBody(f)
    const saved = f.id == null ? await createSchedule(auth.http, body) : await updateSchedule(auth.http, f.id, body)
    form.value = null
    message.value = t('exports.schedules.saved', { name: saved?.name ?? body.name })
    await fetchList()
  } catch (e) {
    saveError.value = exportErrorText(e, t)
  } finally {
    saving.value = false
  }
}

/* ---------------------------------------------------------------- run now, delete */

async function runNow(s: ExportSchedule) {
  if (pending.value[s.id]) return
  pending.value = { ...pending.value, [s.id]: true }
  rowNotes.value = { ...rowNotes.value, [s.id]: '' }
  message.value = null
  try {
    await runSchedule(auth.http, s.id)
    message.value = t('exports.schedules.runStarted', { name: s.name })
    emit('started')
    await fetchList()
  } catch (e) {
    rowNotes.value = { ...rowNotes.value, [s.id]: exportErrorText(e, t) }
  } finally {
    pending.value = { ...pending.value, [s.id]: false }
  }
}

const deleting = shallowRef<ExportSchedule | null>(null)
const deleteError = ref<string | null>(null)

async function confirmDelete() {
  const s = deleting.value
  if (!s || pending.value[s.id]) return
  pending.value = { ...pending.value, [s.id]: true }
  deleteError.value = null
  try {
    await deleteSchedule(auth.http, s.id)
    deleting.value = null
    message.value = t('exports.schedules.deleted', { name: s.name })
    await fetchList()
  } catch (e) {
    deleteError.value = exportErrorText(e, t)
  } finally {
    pending.value = { ...pending.value, [s.id]: false }
  }
}

/* ---------------------------------------------------------------- texts */

const ts = (v: string | null | undefined) => tsText(v, locale.value)
const scopeText = (id: number | null) => {
  const s = scopeById(props.scopes.scopes, id)
  return s ? s.path || s.name : id != null ? '#' + id : '–'
}
const partName = (id: string) => props.catalog.parts?.find((p) => p.id === id)?.name ?? props.catalog.presets?.find((p) => p.id === id)?.name ?? id
const weekday = (d: number) => t('exports.weekday.' + d)

function rhythmText(s: Pick<ExportSchedule, 'schedule' | 'time' | 'day'>): string {
  const time = s.time ?? ''
  const rhythm = String(s.schedule ?? '').toUpperCase()
  if (rhythm === 'WEEKLY') return t('exports.schedules.weekly', { day: weekday(Number(s.day)), time })
  if (rhythm === 'MONTHLY') return t('exports.schedules.monthly', { day: s.day ?? '', time })
  if (rhythm === 'DAILY') return t('exports.schedules.daily', { time })
  return '–'
}

function targetText(s: ExportSchedule): string {
  const target = String(s.target ?? '').toUpperCase()
  if (target === 'FOLDER') return t('exports.target.FOLDER') + (s.folder ? ': ' + s.folder : '')
  if (target === 'SFTP') return t('exports.target.SFTP') + (s.sftp?.host ? ': ' + (s.sftp.user ? s.sftp.user + '@' : '') + s.sftp.host + (s.sftp.directory ? ':' + s.sftp.directory : '') : '')
  if (target === 'EMAIL') return t('exports.target.EMAIL') + (s.recipients?.length ? ': ' + s.recipients.join(', ') : '')
  return '–'
}

/** "Last Run" is the planned slot of the rhythm; a run started by hand only leaves its time in the status */
function lastRunOf(s: ExportSchedule): string | null {
  return statusOf(s)?.time ?? s.lastRun
}
function statusText(s: ExportSchedule): { key: string; cls: string; detail: string } | null {
  const st = statusOf(s)
  if (!st) return null
  const badge = jobBadge(st.state ?? null)
  const detail = st.error?.code === 'RUN_AS' ? t('exports.schedules.runAsError') : (st.error?.message ?? (st.bytes != null ? bytesText(st.bytes, locale.value) : ''))
  return { key: badge.key, cls: badge.cls, detail }
}
const days = computed(() => (form.value?.schedule === 'WEEKLY' ? [1, 2, 3, 4, 5, 6, 7] : Array.from({ length: 28 }, (_, i) => i + 1)))
</script>

<template>
  <div>
    <div class="mod-head">
      <h2 class="adm-subtitle">{{ t('exports.schedules.title') }}</h2>
      <span class="adm-actions">
        <button v-if="manageable.length && enabledOnServer" type="button" class="btn btn-primary" data-action="new-schedule" @click="openNew">{{ t('exports.schedules.new') }}</button>
      </span>
    </div>
    <p class="muted adm-hint">{{ t('exports.schedules.hint') }}</p>
    <p v-if="!enabledOnServer" class="alert alert-error" role="alert">{{ t('exports.schedules.off') }}</p>
    <div role="status" aria-live="polite">
      <p v-if="message" class="alert alert-ok">{{ message }}</p>
    </div>

    <LoadingState v-if="state === 'loading'" />
    <ErrorState v-else-if="state === 'error'" @retry="fetchList">{{ t('exports.schedules.loadError') }}</ErrorState>
    <EmptyState v-else-if="!list.length">{{ t('exports.schedules.empty') }}</EmptyState>
    <div v-else class="mod-table-wrap">
      <table class="mod-table exp-schedules">
        <caption class="visually-hidden">{{ t('exports.schedules.title') }}</caption>
        <thead>
          <tr>
            <th scope="col">{{ t('exports.schedules.col.name') }}</th>
            <th scope="col">{{ t('exports.schedules.col.rhythm') }}</th>
            <th scope="col">{{ t('exports.schedules.col.target') }}</th>
            <th scope="col">{{ t('exports.schedules.col.lastRun') }}</th>
            <th scope="col">{{ t('exports.schedules.col.nextRun') }}</th>
            <th scope="col"><span class="visually-hidden">{{ t('exports.jobs.col.actions') }}</span></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="s in list" :key="s.id" class="mod-row" :class="{ 'adm-disabled': !s.enabled }" :data-schedule="s.id">
            <th scope="row">
              <span class="adm-name">{{ s.name }}</span>
              <span class="muted adm-reason-line">{{ scopeText(s.scope) }}</span>
              <span class="muted adm-reason-line">{{ (s.parts ?? []).map(partName).join(', ') }} · {{ t('exports.period.' + (s.period || 'LAST_DAY')) }}</span>
              <StatusBadge v-if="!s.enabled" variant="neutral">{{ t('exports.schedules.disabled') }}</StatusBadge>
              <span v-if="!s.runAsValid" class="exp-error-line">{{ t('exports.schedules.runAsMissing') }}</span>
              <span v-else-if="s.runAs?.account" class="muted adm-reason-line">{{ t('exports.schedules.runAs', { user: s.runAs.account }) }}</span>
            </th>
            <td>{{ rhythmText(s) }}</td>
            <td>{{ targetText(s) }}</td>
            <td>
              <span class="nowrap">{{ ts(lastRunOf(s)) }}</span>
              <template v-if="statusText(s)">
                <br />
                <StatusBadge :variant="stateVariant(statusText(s)!.cls)" :data-state="statusText(s)!.key">{{ t('exports.state.' + statusText(s)!.key) }}</StatusBadge>
                <span v-if="statusText(s)!.detail" class="exp-progress">{{ statusText(s)!.detail }}</span>
              </template>
            </td>
            <td class="nowrap">{{ s.enabled ? ts(s.nextRun) : '–' }}</td>
            <td>
              <div class="exp-actions">
                <button v-if="s.canWrite" type="button" class="btn btn-secondary btn-sm" data-action="edit" :aria-label="t('exports.schedules.editOf', { name: s.name })" @click="openEdit(s)">{{ t('exports.schedules.edit') }}</button>
                <button type="button" class="btn btn-secondary btn-sm" data-action="run" :disabled="pending[s.id] || !s.runAsValid" :title="s.runAsValid ? undefined : t('exports.schedules.runAsMissing')" @click="runNow(s)">{{ t('exports.schedules.run') }}</button>
                <MoreMenu v-if="s.canWrite" small :label="t('exports.schedules.moreOf', { name: s.name })">
                  <button type="button" role="menuitem" data-action="delete" :disabled="pending[s.id]" @click="(deleteError = null), (deleting = s)">{{ t('exports.schedules.delete') }}</button>
                </MoreMenu>
              </div>
              <span v-if="rowNotes[s.id]" class="exp-error-line" role="alert">{{ rowNotes[s.id] }}</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <EditDialog ref="editDialog" panel guard v-if="form" :title="form.id == null ? t('exports.schedules.newTitle') : t('exports.schedules.editTitle', { name: form.name })" :busy="saving" wide @close="form = null">
      <form id="exp-schedule-form" class="exp-form" novalidate @submit.prevent="save">
        <div class="exp-row">
          <div class="edit-field is-wide">
            <label for="exs-name">{{ t('exports.schedules.col.name') }}<span class="iso-req" aria-hidden="true"> *</span></label>
            <input id="exs-name" v-model="form.name" type="text" maxlength="120" autocomplete="off" :disabled="saving" :aria-invalid="shown.includes('name') ? 'true' : undefined" />
            <p v-if="shown.includes('name')" class="iso-field-error">{{ t('exports.problem.name') }}</p>
          </div>
          <div class="edit-field">
            <label class="iso-edit-check"><input v-model="form.enabled" type="checkbox" :disabled="saving" /> {{ t('exports.schedules.enabled') }}</label>
          </div>
        </div>
        <div class="edit-field">
          <label for="exs-scope">{{ t('exports.new.scope') }}<span class="iso-req" aria-hidden="true"> *</span></label>
          <select id="exs-scope" v-model="form.scope" :disabled="saving || form.id != null" aria-describedby="exs-scope-hint">
            <option v-if="form.scope != null && !manageable.some((s) => s.id === form!.scope)" :value="form.scope">{{ scopeText(form.scope) }}</option>
            <option v-for="s in manageable" :key="s.id" :value="s.id">{{ s.path || s.name }}</option>
          </select>
          <p id="exs-scope-hint" class="edit-hint">{{ form.id == null ? t('exports.schedules.scopeHint') : t('exports.schedules.scopeFixed') }}</p>
        </div>

        <PartPicker v-model="form.parts" :parts="parts" :presets="catalog.presets ?? []" :can-manage="canManageForm" id-prefix="exs" :disabled="saving" :invalid="shown.includes('parts')" />

        <div class="exp-row">
          <div class="edit-field">
            <label for="exs-period">{{ t('exports.schedules.period') }}</label>
            <select id="exs-period" v-model="form.period" :disabled="saving" aria-describedby="exs-period-hint">
              <option v-for="p in PERIODS" :key="p" :value="p">{{ t('exports.period.' + p) }}</option>
            </select>
            <p id="exs-period-hint" class="edit-hint">{{ t('exports.schedules.periodHint') }}</p>
          </div>
          <div v-if="withAggregation" class="edit-field">
            <label for="exs-aggregation">{{ t('exports.new.aggregation') }}</label>
            <select id="exs-aggregation" v-model="form.aggregation" :disabled="saving">
              <option v-for="a in aggregations" :key="a" :value="a">{{ t('exports.aggregation.' + a) }}</option>
            </select>
          </div>
          <div class="edit-field">
            <label for="exs-language">{{ t('exports.schedules.language') }}</label>
            <select id="exs-language" v-model="form.language" :disabled="saving">
              <option value="de">Deutsch</option>
              <option value="en">English</option>
            </select>
          </div>
          <div class="edit-field">
            <label class="iso-edit-check"><input v-model="form.xlsx" type="checkbox" :disabled="saving" /> {{ t('exports.new.xlsx') }}</label>
          </div>
        </div>

        <div class="exp-row">
          <div class="edit-field">
            <label for="exs-rhythm">{{ t('exports.schedules.col.rhythm') }}</label>
            <select id="exs-rhythm" v-model="form.schedule" :disabled="saving">
              <option v-for="r in RHYTHMS" :key="r" :value="r">{{ t('exports.rhythm.' + r) }}</option>
            </select>
          </div>
          <div v-if="form.schedule !== 'DAILY'" class="edit-field">
            <label for="exs-day">{{ form.schedule === 'WEEKLY' ? t('exports.schedules.weekday') : t('exports.schedules.dayOfMonth') }}</label>
            <select id="exs-day" v-model="form.day" :disabled="saving" :aria-invalid="shown.includes('day') ? 'true' : undefined">
              <option v-for="d in days" :key="d" :value="String(d)">{{ form.schedule === 'WEEKLY' ? weekday(d) : d + '.' }}</option>
            </select>
            <p v-if="shown.includes('day')" class="iso-field-error">{{ t('exports.problem.day') }}</p>
          </div>
          <div class="edit-field">
            <label for="exs-time">{{ t('exports.schedules.time') }}</label>
            <input id="exs-time" v-model="form.time" type="time" :disabled="saving" :aria-invalid="shown.includes('time') ? 'true' : undefined" aria-describedby="exs-time-hint" />
            <p id="exs-time-hint" class="edit-hint">{{ t('exports.schedules.timeZone', { zone: form.timeZone }) }}</p>
            <p v-if="shown.includes('time')" class="iso-field-error">{{ t('exports.problem.time') }}</p>
          </div>
        </div>

        <fieldset class="exp-parts">
          <legend>{{ t('exports.schedules.col.target') }}</legend>
          <div class="mod-seg exp-targets" role="radiogroup" :aria-label="t('exports.schedules.col.target')">
            <label v-for="x in targets" :key="x"><input v-model="form.target" type="radio" name="exs-target" :value="x" :disabled="saving" /> {{ t('exports.target.' + x) }}</label>
          </div>
          <p v-if="!folderTarget" class="edit-hint">{{ t('exports.schedules.folderOff') }}</p>

          <div v-if="form.target === 'FOLDER'" class="edit-field">
            <label for="exs-folder">{{ t('exports.schedules.folder') }}<span class="iso-req" aria-hidden="true"> *</span></label>
            <input id="exs-folder" v-model="form.folder" type="text" autocomplete="off" :disabled="saving" :aria-invalid="shown.includes('folder') ? 'true' : undefined" aria-describedby="exs-folder-hint" />
            <p id="exs-folder-hint" class="edit-hint">{{ t('exports.schedules.folderHint') }}</p>
            <p v-if="shown.includes('folder')" class="iso-field-error">{{ t('exports.problem.folder') }}</p>
          </div>

          <template v-else-if="form.target === 'SFTP'">
            <div class="exp-row">
              <div class="edit-field is-wide">
                <label for="exs-host">{{ t('exports.schedules.sftpHost') }}<span class="iso-req" aria-hidden="true"> *</span></label>
                <input id="exs-host" v-model="form.sftpHost" type="text" autocomplete="off" :disabled="saving" :aria-invalid="shown.includes('sftpHost') ? 'true' : undefined" />
                <p v-if="shown.includes('sftpHost')" class="iso-field-error">{{ t('exports.problem.sftpHost') }}</p>
              </div>
              <div class="edit-field">
                <label for="exs-port">{{ t('exports.schedules.sftpPort') }}</label>
                <input id="exs-port" v-model="form.sftpPort" type="text" inputmode="numeric" autocomplete="off" :disabled="saving" :aria-invalid="shown.includes('sftpPort') ? 'true' : undefined" />
                <p v-if="shown.includes('sftpPort')" class="iso-field-error">{{ t('exports.problem.sftpPort') }}</p>
              </div>
            </div>
            <div class="exp-row">
              <div class="edit-field">
                <label for="exs-user">{{ t('exports.schedules.sftpUser') }}<span class="iso-req" aria-hidden="true"> *</span></label>
                <input id="exs-user" v-model="form.sftpUser" type="text" autocomplete="off" :disabled="saving" :aria-invalid="shown.includes('sftpUser') ? 'true' : undefined" />
                <p v-if="shown.includes('sftpUser')" class="iso-field-error">{{ t('exports.problem.sftpUser') }}</p>
              </div>
              <div class="edit-field is-wide">
                <label for="exs-dir">{{ t('exports.schedules.sftpDirectory') }}</label>
                <input id="exs-dir" v-model="form.sftpDirectory" type="text" autocomplete="off" :disabled="saving" />
              </div>
            </div>
            <div class="edit-field exp-secret">
              <span class="adm-seg-label">{{ t('exports.schedules.sftpPassword') }}</span>
              <div v-if="form.hasPassword" class="mod-seg" role="radiogroup" :aria-label="t('exports.schedules.sftpPassword')">
                <label><input v-model="form.passwordMode" type="radio" name="exs-pw-mode" value="keep" :disabled="saving" /> {{ t('exports.schedules.secretKeep') }}</label>
                <label><input v-model="form.passwordMode" type="radio" name="exs-pw-mode" value="set" :disabled="saving" /> {{ t('exports.schedules.secretSet') }}</label>
                <label><input v-model="form.passwordMode" type="radio" name="exs-pw-mode" value="remove" :disabled="saving" /> {{ t('exports.schedules.secretRemove') }}</label>
              </div>
              <input
                v-if="form.passwordMode === 'set'"
                id="exs-password"
                v-model="form.password"
                type="password"
                autocomplete="new-password"
                :aria-label="t('exports.schedules.sftpPassword')"
                :disabled="saving"
              />
              <p class="edit-hint">{{ t('exports.schedules.secretHint') }}</p>
            </div>
            <div class="edit-field exp-secret">
              <span class="adm-seg-label">{{ t('exports.schedules.sftpKey') }}</span>
              <div v-if="form.hasKey" class="mod-seg" role="radiogroup" :aria-label="t('exports.schedules.sftpKey')">
                <label><input v-model="form.keyMode" type="radio" name="exs-key-mode" value="keep" :disabled="saving" /> {{ t('exports.schedules.secretKeep') }}</label>
                <label><input v-model="form.keyMode" type="radio" name="exs-key-mode" value="set" :disabled="saving" /> {{ t('exports.schedules.secretSet') }}</label>
                <label><input v-model="form.keyMode" type="radio" name="exs-key-mode" value="remove" :disabled="saving" /> {{ t('exports.schedules.secretRemove') }}</label>
              </div>
              <textarea
                v-if="form.keyMode === 'set'"
                id="exs-key"
                v-model="form.privateKey"
                rows="4"
                spellcheck="false"
                autocomplete="off"
                :placeholder="'-----BEGIN OPENSSH PRIVATE KEY-----'"
                :aria-label="t('exports.schedules.sftpKey')"
                :disabled="saving"
              />
            </div>
            <p v-if="shown.includes('sftpSecret')" class="iso-field-error">{{ t('exports.problem.sftpSecret') }}</p>
            <div class="edit-field">
              <span class="adm-seg-label">{{ t('exports.schedules.hostKey') }}</span>
              <p v-if="form.sftpHostKey && !form.resetHostKey" class="exp-fingerprint">{{ form.sftpHostKey }}</p>
              <p v-else class="edit-hint">{{ t('exports.schedules.hostKeyFirst') }}</p>
              <label v-if="form.sftpHostKey" class="iso-edit-check"><input v-model="form.resetHostKey" type="checkbox" :disabled="saving" /> {{ t('exports.schedules.hostKeyReset') }}</label>
            </div>
          </template>

          <div v-else class="edit-field">
            <label for="exs-recipients">{{ t('exports.schedules.recipients') }}<span class="iso-req" aria-hidden="true"> *</span></label>
            <textarea id="exs-recipients" v-model="form.recipients" rows="2" autocomplete="off" :disabled="saving" :aria-invalid="shown.includes('recipients') ? 'true' : undefined" aria-describedby="exs-recipients-hint" />
            <p id="exs-recipients-hint" class="edit-hint">{{ t('exports.schedules.recipientsHint') }}</p>
            <p v-if="shown.includes('recipients')" class="iso-field-error">{{ t('exports.problem.recipients') }}</p>
          </div>
        </fieldset>
        <p class="muted">{{ t('exports.schedules.runAsHint') }}</p>
        <p v-if="saveError" class="alert alert-error edit-error" role="alert">{{ saveError }}</p>
      </form>
      <template #footer>
        <button type="button" class="btn btn-secondary" :disabled="saving" @click="editDialog?.requestClose()">{{ t('edit.cancel') }}</button>
        <button type="submit" form="exp-schedule-form" class="btn btn-primary edit-submit" :disabled="saving">{{ saving ? t('edit.saving') : t('edit.save') }}</button>
      </template>
    </EditDialog>

    <ConfirmDialog
      v-if="deleting"
      :title="t('exports.schedules.deleteTitle')"
      :message="t('exports.schedules.deleteQuestion', { name: deleting.name })"
      :confirm-label="t('exports.schedules.delete')"
      :busy="!!pending[deleting.id]"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="deleting = null"
    />
  </div>
</template>
