<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { downloadPurgePdf, loadPurgePreview, loadPurges, purgeOrganisation, type PurgeCounts, type PurgePreview, type PurgeRecord, type PurgeResult, type ScopesAnswer } from '../../api/exports'
import { HttpError } from '../../api/http'
import { canPurge, confirmMatches, exportErrorText, organisations } from '../../admin/exports'
import { tsText } from '../../admin/objects'
import { bytesText } from '../../admin/services'
import { saveBlob } from '../../iso/download'
import { useAuthStore } from '../../stores/auth'
import LoadingState from '../page/LoadingState.vue'
import ErrorState from '../page/ErrorState.vue'
import EmptyState from '../page/EmptyState.vue'

/*
 * "Organisation löschen" (tender point 16, Sys Admins only): choose an organisation, look at the preview (what is
 * deleted, which users and groups go, blockers, the latest handover package), give a reason and type the
 * organisation's name; only then the button is enabled. The deletion is permanent (no recycle bin). Afterwards the
 * deletion record (PDF) can be downloaded; the list below shows all past deletions.
 */

const props = defineProps<{ scopes: ScopesAnswer }>()
const emit = defineEmits<{ handover: [organisation: number]; deleted: [] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()

const orgs = computed(() => organisations(props.scopes.scopes))
const choice = ref<number | null>(null)
const preview = shallowRef<PurgePreview | null>(null)
const previewState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const previewError = ref<string | null>(null)
const reason = ref('')
const typed = ref('')
const purging = ref(false)
const purgeError = ref<string | null>(null)
const result = shallowRef<PurgeResult | null>(null)
const resultName = ref('')

const records = shallowRef<PurgeRecord[]>([])
const recordsState = ref<'loading' | 'ready' | 'error'>('loading')
const pdfPending = ref<Record<string, boolean>>({})
const pdfError = ref<string | null>(null)

async function fetchRecords() {
  recordsState.value = 'loading'
  try {
    const answer = await loadPurges(auth.http)
    records.value = Array.isArray(answer?.records) ? answer.records.filter((r) => r && typeof r.id === 'string') : []
    recordsState.value = 'ready'
  } catch {
    recordsState.value = 'error'
  }
}
onMounted(() => void fetchRecords())

let seq = 0
async function fetchPreview() {
  const id = choice.value
  preview.value = null
  previewError.value = null
  purgeError.value = null
  typed.value = ''
  reason.value = ''
  if (id == null) {
    previewState.value = 'idle'
    return
  }
  const mine = ++seq
  previewState.value = 'loading'
  try {
    const p = await loadPurgePreview(auth.http, id)
    if (mine !== seq) return
    preview.value = p
    previewState.value = 'ready'
  } catch (e) {
    if (mine !== seq) return
    previewError.value = exportErrorText(e, t)
    previewState.value = 'error'
  }
}
watch(choice, (id) => {
  /* the result of a deletion stays until another organisation is chosen */
  if (id != null) result.value = null
  void fetchPreview()
})

const name = computed(() => preview.value?.confirmName ?? preview.value?.organisation?.name ?? '')
const matches = computed(() => confirmMatches(typed.value, name.value))
const enabled = computed(() => !purging.value && canPurge(preview.value, typed.value, reason.value))
const deletedUsers = computed(() => (preview.value?.users ?? []).filter((u) => u.action === 'delete'))
const keptUsers = computed(() => (preview.value?.users ?? []).filter((u) => u.action !== 'delete'))

async function purge() {
  const p = preview.value
  if (!p || !enabled.value) return
  purging.value = true
  purgeError.value = null
  try {
    const answer = await purgeOrganisation(auth.http, p.organisation.id, typed.value.trim(), reason.value.trim())
    resultName.value = name.value
    result.value = answer
    preview.value = null
    previewState.value = 'idle'
    choice.value = null
    emit('deleted')
    await fetchRecords()
  } catch (e) {
    purgeError.value = exportErrorText(e, t)
    /* blockers may have changed: show the fresh preview */
    const body = e instanceof HttpError ? e.json<{ blockers?: PurgePreview['blockers'] }>() : null
    if (body?.blockers && preview.value) preview.value = { ...preview.value, blockers: body.blockers }
  } finally {
    purging.value = false
  }
}

async function pdf(id: string) {
  if (pdfPending.value[id]) return
  pdfPending.value = { ...pdfPending.value, [id]: true }
  pdfError.value = null
  try {
    saveBlob(await downloadPurgePdf(auth.http, id), `Loeschprotokoll_${id}.pdf`)
  } catch (e) {
    pdfError.value = exportErrorText(e, t)
  } finally {
    pdfPending.value = { ...pdfPending.value, [id]: false }
  }
}

const ts = (v: string | null | undefined) => tsText(v, locale.value)
const num = (n: number | null | undefined) => (typeof n === 'number' ? n.toLocaleString(locale.value) : '–')
const COUNT_KEYS: (keyof PurgeCounts)[] = ['objects', 'rows', 'values', 'files', 'notes', 'alarmConfigurations', 'corrections', 'users', 'groups']
const countText = (counts: PurgeCounts, key: keyof PurgeCounts) => (key === 'files' ? `${num(counts.files)} (${bytesText(counts.fileBytes, locale.value)})` : num(counts[key]))
const blockerText = (code: string, n: string) => (['SHARED_USER', 'SELF', 'SYS_ADMIN', 'NOT_ORGANISATION', 'ROOT', 'NOT_FOUND'].includes(code) ? t('exports.purge.blocker.' + code, { name: n }) : `${code}: ${n}`)
</script>

<template>
  <div>
    <div class="exp-danger" role="note">
      <h2>{{ t('exports.purge.title') }}</h2>
      <p>{{ t('exports.purge.warning') }}</p>
      <p>{{ t('exports.purge.warningExport') }}</p>
    </div>

    <div role="status" aria-live="polite">
      <div v-if="result" class="alert alert-ok exp-record" data-result="purged">
        <p>{{ t('exports.purge.done', { name: resultName, n: num(result.counts?.objectsDeleted ?? result.counts?.objects) }) }}</p>
        <p v-if="result.record?.sha256" class="exp-sha">SHA-256: {{ result.record.sha256 }}</p>
        <button type="button" class="btn btn-secondary" data-action="record-pdf" :disabled="pdfPending[result.record.id]" @click="pdf(result.record.id)">{{ t('exports.purge.recordPdf') }}</button>
      </div>
    </div>

    <div class="edit-field exp-section">
      <label for="exp-purge-org">{{ t('exports.purge.organisation') }}</label>
      <select id="exp-purge-org" v-model="choice" :disabled="purging">
        <option :value="null">–</option>
        <option v-for="o in orgs" :key="o.id" :value="o.id">{{ o.path || o.name }} (ID {{ o.id }})</option>
      </select>
    </div>

    <p v-if="previewState === 'loading'" class="muted" role="status">{{ t('exports.purge.loadingPreview') }}</p>
    <p v-else-if="previewState === 'error'" class="alert alert-error" role="alert">{{ previewError }}</p>

    <section v-if="preview" class="exp-section" aria-labelledby="exp-purge-preview">
      <h3 id="exp-purge-preview" class="adm-subtitle">{{ t('exports.purge.preview', { name }) }}</h3>
      <p v-if="preview.organisation.path" class="muted">{{ preview.organisation.path }} · ID {{ preview.organisation.id }}</p>

      <ul class="exp-counts" :aria-label="t('exports.purge.countsLabel')">
        <li v-for="k in COUNT_KEYS" :key="k" :data-count="k">
          <span class="exp-count-value">{{ countText(preview.counts ?? {}, k) }}</span>
          <span class="exp-count-label">{{ t('exports.purge.count.' + k) }}</span>
        </li>
      </ul>

      <div v-if="preview.blockers?.length" class="alert alert-error" role="alert" data-blockers>
        <p>{{ t('exports.purge.blocked') }}</p>
        <ul>
          <li v-for="(b, i) in preview.blockers" :key="i">{{ blockerText(b.code, b.name ?? String(b.id ?? '')) }}</li>
        </ul>
      </div>

      <h4 class="adm-subtitle">{{ t('exports.purge.usersDeleted', { n: deletedUsers.length }) }}</h4>
      <p v-if="!deletedUsers.length" class="muted">{{ t('exports.purge.none') }}</p>
      <ul v-else data-list="users-deleted">
        <li v-for="u in deletedUsers" :key="u.id">{{ u.account }}<template v-if="u.name && u.name !== u.account"> ({{ u.name }})</template><span v-if="!u.inside" class="muted"> – {{ t('exports.purge.userOutside') }}</span></li>
      </ul>
      <template v-if="keptUsers.length">
        <h4 class="adm-subtitle">{{ t('exports.purge.usersKept', { n: keptUsers.length }) }}</h4>
        <ul data-list="users-kept">
          <li v-for="u in keptUsers" :key="u.id">{{ u.account }}<template v-if="u.name && u.name !== u.account"> ({{ u.name }})</template></li>
        </ul>
      </template>
      <h4 class="adm-subtitle">{{ t('exports.purge.groups', { n: preview.groups?.length ?? 0 }) }}</h4>
      <p v-if="!preview.groups?.length" class="muted">{{ t('exports.purge.none') }}</p>
      <ul v-else data-list="groups">
        <li v-for="g in preview.groups" :key="g.id">{{ g.name }}<span v-if="g.membersOutside" class="muted"> – {{ t('exports.purge.membersOutside', { n: g.membersOutside }, g.membersOutside) }}</span></li>
      </ul>

      <div class="exp-section">
        <h4 class="adm-subtitle">{{ t('exports.purge.handover') }}</h4>
        <p v-if="preview.latestHandover" data-handover="present">
          {{ t('exports.purge.handoverFound', { time: ts(preview.latestHandover.finished) }) }}
          <span v-if="preview.latestHandover.sha256" class="exp-sha" :title="preview.latestHandover.sha256">SHA-256 {{ preview.latestHandover.sha256.slice(0, 16) }}…</span>
        </p>
        <p v-else class="alert alert-error" data-handover="missing">{{ t('exports.purge.handoverMissing') }}</p>
        <button type="button" class="btn btn-secondary" data-action="handover" @click="emit('handover', preview.organisation.id)">{{ t('exports.purge.createHandover') }}</button>
      </div>

      <form class="exp-danger exp-form" novalidate @submit.prevent="purge">
        <h3>{{ t('exports.purge.confirmTitle') }}</h3>
        <p>{{ t('exports.purge.confirmWarning') }}</p>
        <div class="edit-field">
          <label for="exp-purge-reason">{{ t('exports.purge.reason') }}<span class="iso-req" aria-hidden="true"> *</span></label>
          <textarea id="exp-purge-reason" v-model="reason" rows="2" maxlength="1000" :disabled="purging" aria-describedby="exp-purge-reason-hint" />
          <p id="exp-purge-reason-hint" class="edit-hint">{{ t('exports.purge.reasonHint') }}</p>
        </div>
        <div class="edit-field">
          <label for="exp-purge-confirm">
            {{ t('exports.purge.typeName') }} <span class="exp-confirm-name">{{ name }}</span>
          </label>
          <input id="exp-purge-confirm" v-model="typed" type="text" autocomplete="off" spellcheck="false" :disabled="purging" :aria-invalid="typed && !matches ? 'true' : undefined" />
          <p v-if="typed && !matches" class="iso-field-error">{{ t('exports.purge.nameMismatch') }}</p>
        </div>
        <p v-if="purgeError" class="alert alert-error" role="alert">{{ purgeError }}</p>
        <div>
          <button type="submit" class="btn btn-danger" data-action="purge" :disabled="!enabled">
            {{ purging ? t('exports.purge.deleting') : t('exports.purge.deleteButton', { name }) }}
          </button>
        </div>
      </form>
    </section>

    <section class="exp-section" aria-labelledby="exp-purge-records">
      <h3 id="exp-purge-records" class="adm-subtitle">{{ t('exports.purge.records') }}</h3>
      <p v-if="pdfError" class="alert alert-error" role="alert">{{ pdfError }}</p>
      <LoadingState v-if="recordsState === 'loading'" />
      <ErrorState v-else-if="recordsState === 'error'" @retry="fetchRecords">{{ t('exports.purge.recordsError') }}</ErrorState>
      <EmptyState v-else-if="!records.length">{{ t('exports.purge.noRecords') }}</EmptyState>
      <div v-else class="mod-table-wrap">
        <table class="mod-table exp-purges">
          <caption class="visually-hidden">{{ t('exports.purge.records') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('exports.purge.col.organisation') }}</th>
              <th scope="col">{{ t('exports.purge.col.time') }}</th>
              <th scope="col">{{ t('exports.purge.col.by') }}</th>
              <th scope="col">{{ t('exports.jobs.col.sha') }}</th>
              <th scope="col"><span class="visually-hidden">{{ t('exports.purge.recordPdf') }}</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in records" :key="r.id" class="mod-row" :data-record="r.id">
              <th scope="row">
                {{ r.organisation?.name ?? '–' }}
                <span class="muted adm-reason-line">{{ r.organisation?.path }}<template v-if="r.organisation?.id"> · ID {{ r.organisation.id }}</template></span>
              </th>
              <td class="nowrap">{{ ts(r.time) }}</td>
              <td>{{ r.by?.name || r.by?.account || '–' }}</td>
              <td><span class="exp-sha" :title="r.sha256 || undefined">{{ r.sha256 ? r.sha256.slice(0, 12) + '…' : '–' }}</span></td>
              <td>
                <button type="button" class="btn btn-secondary btn-sm" data-action="pdf" :disabled="pdfPending[r.id]" @click="pdf(r.id)">{{ t('exports.purge.recordPdf') }}</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>
