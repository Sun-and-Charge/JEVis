<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatNumber } from '../analysis/format'
import { deleteMerge, downloadMergeShares, loadMerge, loadMergeShares, loadMerges, type Merge, type MergeShares, type MergeSummary, type ShareBy } from '../api/merges'
import { co2ErrorText } from '../co2/co2'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import MergeWizard from '../components/merges/MergeWizard.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import SiteSelect from '../components/page/SiteSelect.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import type { BadgeVariant } from '../components/page/badge'
import { saveBlob } from '../iso/download'
import { sourceColor } from '../merges/chart'
import { percent } from '../merges/merges'
import { useSingleSite } from '../nav/useSingleSite'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/iso.css'
import '../styles/notes.css'
import '../styles/reports.css'
import '../styles/edit.css'
import '../styles/allocations.css'

/*
 * "Analysen und Kennzahlen → Zusammengeführte Reihen" (R07, docs/CANONICAL-SERIES.md section 7): the merged series of
 * a site with their status, the detail with the sources in priority order, the share of each source per month or year
 * ("Herkunft", CSV/XLSX), links to the output row in the analysis, and the wizard to create, edit and delete.
 * Single-site page (design system 5) and list and detail (section 7: the first series is selected).
 */

const { t, locale } = useI18n()
const auth = useAuthStore()

const { site, options: sites } = useSingleSite()
const siteId = computed(() => (site.value != null ? String(site.value) : ''))

/* ---------- list ---------- */
const list = shallowRef<MergeSummary[] | null>(null)
const listState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const listError = ref<string | null>(null)
let listSeq = 0

async function loadList() {
  const id = Number(siteId.value)
  if (!id) {
    list.value = null
    listState.value = 'idle'
    return
  }
  const current = ++listSeq
  listState.value = 'loading'
  try {
    const answer = await loadMerges(auth.http, id, locale.value)
    if (current !== listSeq) return
    list.value = answer
    listState.value = 'ready'
    if (selectedId.value !== null && !answer.some((m) => m.id === selectedId.value)) void select(null)
    /* list and detail: the first series is shown, the right side is never empty */
    if ((selectedId.value === null || !answer.some((m) => m.id === selectedId.value)) && answer.length) void select(answer[0].id)
  } catch (e) {
    if (current !== listSeq) return
    listError.value = co2ErrorText(e, t)
    listState.value = 'error'
  }
}

/* ---------- detail and source shares ---------- */
const selectedId = ref<number | null>(null)
const detail = shallowRef<Merge | null>(null)
const detailState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const detailError = ref<string | null>(null)
const by = ref<ShareBy>('MONTH')
const shares = shallowRef<MergeShares | null>(null)
const sharesState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
let detailSeq = 0

async function select(id: number | null) {
  selectedId.value = id
  detail.value = null
  shares.value = null
  if (id === null) {
    detailState.value = 'idle'
    return
  }
  const current = ++detailSeq
  detailState.value = 'loading'
  try {
    const answer = await loadMerge(auth.http, id, locale.value)
    if (current !== detailSeq) return
    detail.value = answer
    detailState.value = 'ready'
    void loadShares()
  } catch (e) {
    if (current !== detailSeq) return
    detailError.value = co2ErrorText(e, t)
    detailState.value = 'error'
  }
}

async function loadShares() {
  const m = detail.value
  if (!m || m.output === null) return
  const current = detailSeq
  sharesState.value = 'loading'
  try {
    const from = by.value === 'YEAR' ? `${new Date().getFullYear() - 4}-01-01T00:00:00` : null
    const answer = await loadMergeShares(auth.http, m.id, by.value, locale.value, from)
    if (current !== detailSeq) return
    shares.value = answer
    sharesState.value = 'ready'
  } catch {
    if (current !== detailSeq) return
    sharesState.value = 'error'
  }
}
watch(by, () => void loadShares())

watch(
  [siteId, locale],
  () => {
    void select(null)
    void loadList()
  },
  { immediate: true },
)

const downloading = ref(false)
async function download(format: 'csv' | 'xlsx') {
  const m = detail.value
  if (!m) return
  downloading.value = true
  try {
    const from = by.value === 'YEAR' ? `${new Date().getFullYear() - 4}-01-01T00:00:00` : null
    const blob = await downloadMergeShares(auth.http, m.id, by.value, format, locale.value, from)
    saveBlob(blob, `${t('merges.shares.fileName')}_${m.id}.${format}`)
  } catch (e) {
    message.value = { ok: false, text: co2ErrorText(e, t) }
  } finally {
    downloading.value = false
  }
}

const sourceIndex = (key: string) => Math.max(0, detail.value?.sources.findIndex((s) => s.key === key) ?? 0)
const fmt = (v: number) => formatNumber(v, locale.value, { min: 0, max: 2 })
const outputRow = computed(() => (detail.value ? (detail.value.outputClean ?? detail.value.output) : null))
const statusOk = (s: string | null) => !!s && s.startsWith('OK')
const statusVariant = (s: string | null): BadgeVariant => (statusOk(s) ? 'ok' : s?.startsWith('ERROR') ? 'error' : s?.startsWith('PENDING') ? 'info' : 'neutral')
const statusLabel = (s: string | null) => (!s ? t('merges.status.none') : s.startsWith('OK') ? t('merges.status.ok') : s.startsWith('PENDING') ? t('merges.status.pending') : s.startsWith('ERROR') ? t('merges.status.error') : s)

/* ---------- wizard and delete ---------- */
const wizard = ref<null | 'new' | 'edit'>(null)
const message = ref<{ ok: boolean; text: string } | null>(null)

function onSaved(saved: Merge) {
  const created = wizard.value === 'new'
  wizard.value = null
  message.value = { ok: true, text: t(created ? 'merges.created' : 'merges.saved', { name: saved.name }) }
  void loadList().then(() => select(saved.id))
}

function onConflict() {
  if (detail.value) void select(detail.value.id)
}

const deleting = ref(false)
const deleteBusy = ref(false)
const deleteError = ref<string | null>(null)

async function confirmDelete() {
  const m = detail.value
  if (!m) return
  deleteBusy.value = true
  deleteError.value = null
  try {
    await deleteMerge(auth.http, m.id, m.version, locale.value)
    deleting.value = false
    message.value = { ok: true, text: t('merges.deleted', { name: m.name }) }
    void select(null)
    void loadList()
  } catch (e) {
    deleteError.value = co2ErrorText(e, t)
  } finally {
    deleteBusy.value = false
  }
}
</script>

<template>
  <section class="iso reports merges-page" aria-labelledby="merges-title">
    <PageHeader :title="t('modules.merges')" title-id="merges-title" :description="t('merges.description')">
      <template v-if="siteId" #primary>
        <button type="button" class="btn btn-primary merge-new" @click="((message = null), (wizard = 'new'))">{{ t('merges.newButton') }}</button>
      </template>
    </PageHeader>

    <PageToolbar v-if="site != null" :label="t('modules.filters')">
      <SiteSelect id="merges-site" v-model="site" :options="sites" />
    </PageToolbar>
    <p v-if="message" class="alert edit-result" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">{{ message.text }}</p>

    <EmptyState v-if="!siteId">{{ t('merges.noSites') }}</EmptyState>
    <LoadingState v-else-if="listState === 'loading' && !list" />
    <ErrorState v-else-if="listState === 'error'" @retry="loadList">{{ listError || t('modules.loadError') }}</ErrorState>
    <EmptyState v-else-if="list && !list.length" class="merge-empty">
      {{ t('merges.empty') }}
      <template #action><button type="button" class="btn btn-primary" @click="((message = null), (wizard = 'new'))">{{ t('merges.newButton') }}</button></template>
    </EmptyState>

    <div v-else-if="list" class="rep-layout alloc-layout">
      <nav class="rep-side" :aria-label="t('merges.listLabel')">
        <ul class="rep-list">
          <li v-for="m in list" :key="m.id">
            <button type="button" class="rep-item merge-item" :class="{ 'is-selected': m.id === selectedId }" :aria-current="m.id === selectedId ? 'true' : undefined" @click="select(m.id)">
              <span class="rep-item-name">{{ m.name }}</span>
              <span class="rep-item-meta">{{ m.parentName ?? '' }} · {{ m.period ? t('merges.period.' + m.period) : '' }} · {{ t('merges.sourcesCount', { n: m.sources }) }}</span>
              <StatusBadge v-if="!m.enabled" variant="neutral">{{ t('merges.disabled') }}</StatusBadge>
              <StatusBadge v-else-if="!statusOk(m.status)" :variant="statusVariant(m.status)">{{ statusLabel(m.status) }}</StatusBadge>
            </button>
          </li>
        </ul>
      </nav>

      <div class="rep-main alloc-main">
        <LoadingState v-if="selectedId === null || detailState === 'loading'" :rows="3" />
        <ErrorState v-else-if="detailState === 'error'" @retry="select(selectedId)">{{ detailError || t('modules.loadError') }}</ErrorState>
        <template v-else-if="detail">
          <div class="alloc-head">
            <h2>{{ detail.name }}</h2>
            <StatusBadge :variant="statusVariant(detail.status)">{{ statusLabel(detail.status) }}</StatusBadge>
            <span class="alloc-actions">
              <button v-if="detail.canWrite" type="button" class="btn btn-secondary btn-sm merge-edit" @click="((message = null), (wizard = 'edit'))">{{ t('merges.edit') }}</button>
              <button v-if="detail.canDelete" type="button" class="btn btn-secondary btn-sm merge-delete" @click="((deleteError = null), (deleting = true))">{{ t('merges.delete') }}</button>
            </span>
          </div>
          <p v-if="detail.status" class="edit-hint merge-status-text">{{ detail.status }}</p>
          <dl class="mod-dl alloc-facts">
            <dt>{{ t('merges.field.parent') }}</dt>
            <dd>{{ detail.parentName ?? '–' }}</dd>
            <dt>{{ t('merges.field.period') }}</dt>
            <dd>{{ detail.period ? t('merges.period.' + detail.period) : '–' }}<span v-if="detail.unit"> · {{ detail.unit }}</span></dd>
            <dt>{{ t('merges.field.start') }}</dt>
            <dd>{{ detail.start ?? t('merges.field.noStart') }}</dd>
            <dt>{{ t('merges.field.wait') }}</dt>
            <dd>{{ detail.waitHours }} h</dd>
          </dl>

          <h3>{{ t('merges.sourcesTitle') }}</h3>
          <div class="mod-table-wrap">
            <table class="mod-table merge-sources-table">
              <thead>
                <tr>
                  <th scope="col">#</th>
                  <th scope="col">{{ t('merges.shares.source') }}</th>
                  <th scope="col">{{ t('merges.field.key') }}</th>
                  <th scope="col">{{ t('merges.field.from') }}</th>
                  <th scope="col">{{ t('merges.field.until') }}</th>
                  <th scope="col" class="num">{{ t('merges.field.factor') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(s, i) in detail.sources" :key="s.key">
                  <td>{{ i + 1 }}</td>
                  <th scope="row" :title="s.path ?? undefined">
                    <span class="merge-dot" :style="{ background: sourceColor(i) }" aria-hidden="true"></span>
                    {{ s.label || s.name || s.key }}
                    <span class="muted merge-source-sub">{{ s.type === 'INVOICE' ? (s.name ?? '') + ' · ' + t('merges.sources.meterPoint') + ' ' + (s.meterPoint ?? '') : (s.name ?? '') }}</span>
                    <StatusBadge v-if="s.missing" variant="warn">{{ t('merges.sources.missing') }}</StatusBadge>
                  </th>
                  <td>{{ s.key }}</td>
                  <td>{{ s.from ?? '–' }}</td>
                  <td>{{ s.until ?? '–' }}</td>
                  <td class="num">{{ s.factor ?? t('merges.field.factorAuto') }}</td>
                </tr>
              </tbody>
            </table>
          </div>

          <section class="merge-origin" aria-labelledby="merge-origin-title">
            <div class="alloc-head">
              <h3 id="merge-origin-title">{{ t('merges.shares.title') }}</h3>
              <span class="alloc-actions">
                <select v-model="by" :aria-label="t('merges.shares.by')">
                  <option value="MONTH">{{ t('merges.shares.MONTH') }}</option>
                  <option value="YEAR">{{ t('merges.shares.YEAR') }}</option>
                </select>
                <button type="button" class="btn btn-secondary btn-sm merge-csv" :disabled="downloading" @click="download('csv')">CSV</button>
                <button type="button" class="btn btn-secondary btn-sm merge-xlsx" :disabled="downloading" @click="download('xlsx')">XLSX</button>
              </span>
            </div>
            <LoadingState v-if="sharesState === 'loading'" :rows="3" />
            <ErrorState v-else-if="sharesState === 'error'" @retry="loadShares">{{ t('modules.loadError') }}</ErrorState>
            <EmptyState v-else-if="shares && !shares.lines.length">{{ t('merges.shares.none') }}</EmptyState>
            <div v-else-if="shares" class="mod-table-wrap">
              <table class="mod-table merge-origin-table">
                <thead>
                  <tr>
                    <th scope="col">{{ t('merges.shares.period') }}</th>
                    <th scope="col" class="num">{{ t('merges.shares.total') }}<span v-if="shares.unit"> [{{ shares.unit }}]</span></th>
                    <th v-for="s in shares.sources" :key="s.key" scope="col" class="num">
                      <span class="merge-dot" :style="{ background: sourceColor(sourceIndex(s.key)) }" aria-hidden="true"></span> {{ s.label }}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="l in shares.lines" :key="String(l.period)">
                    <th scope="row">{{ l.period }}</th>
                    <td class="num">{{ fmt(l.total) }}</td>
                    <td v-for="s in shares.sources" :key="s.key" class="num" :title="fmt(l.amounts[s.key] ?? 0)">{{ percent(l.shares[s.key], locale) }}</td>
                  </tr>
                </tbody>
                <tfoot>
                  <tr>
                    <th scope="row">{{ t('merges.shares.all') }}</th>
                    <td class="num">{{ fmt(shares.total.total) }}</td>
                    <td v-for="s in shares.sources" :key="s.key" class="num">{{ percent(shares.total.shares[s.key], locale) }}</td>
                  </tr>
                </tfoot>
              </table>
            </div>
            <p class="edit-hint">{{ t('merges.shares.hint') }}</p>
          </section>

          <p v-if="outputRow !== null" class="merge-links">
            <RouterLink :to="{ name: 'rowAnalysis', params: { row: outputRow } }">{{ t('merges.openAnalysis') }}</RouterLink>
          </p>
        </template>
      </div>
    </div>

    <MergeWizard
      v-if="wizard && siteId"
      :merge="wizard === 'edit' ? detail : null"
      @saved="onSaved"
      @conflict="onConflict"
      @close="wizard = null"
    />
    <ConfirmDialog
      v-if="deleting && detail"
      :title="t('merges.deleteTitle')"
      :message="t('merges.deleteQuestion', { name: detail.name })"
      :confirm-label="t('merges.delete')"
      :busy="deleteBusy"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="deleting = false"
    />
  </section>
</template>

<style scoped>
.merge-dot { display: inline-block; width: 0.625rem; height: 0.625rem; border-radius: 50%; margin-right: var(--space-1); }
.merge-origin { margin-top: var(--space-4); }
.merge-status-text { font-family: monospace; white-space: pre-wrap; }
.merge-source-sub {
  display: block;
  font-weight: normal;
  font-size: var(--font-xs);
  white-space: normal;
  overflow-wrap: anywhere;
}
</style>
