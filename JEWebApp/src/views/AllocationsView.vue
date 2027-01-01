<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { deleteAllocation, loadAllocation, loadAllocations, type Allocation, type AllocationSummary } from '../api/allocations'
import { allocationSeries, dateHead, percentText, shareTable } from '../allocations/allocations'
import { co2ErrorText } from '../co2/co2'
import AllocationWizard from '../components/allocations/AllocationWizard.vue'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import SiteSelect from '../components/page/SiteSelect.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import type { BadgeVariant } from '../components/page/badge'
import { useSingleSite } from '../nav/useSingleSite'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/iso.css'
import '../styles/notes.css'
import '../styles/reports.css'
import '../styles/edit.css'
import '../styles/allocations.css'

/*
 * "Analysen und Kennzahlen → Umlagen" (R19 part 1, docs/R19-ALLOCATION-GROUPS-SAVINGS.md 1.4): the allocations of a
 * site (status OK / CHANGED / BROKEN), the detail with the share table over the valid-from dates of the area rows,
 * links to the analysis of the source and the output rows, and the wizard to create, edit and delete.
 * Single-site page (design system 5) and list and detail (section 7: the first allocation is selected).
 */

const { t, locale } = useI18n()
const auth = useAuthStore()

const { site, options: sites } = useSingleSite()
const siteId = computed(() => (site.value != null ? String(site.value) : ''))

/* ---------- list ---------- */
const list = shallowRef<AllocationSummary[] | null>(null)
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
    const answer = await loadAllocations(auth.http, id, locale.value)
    if (current !== listSeq) return
    list.value = answer
    listState.value = 'ready'
    if (selectedId.value !== null && !answer.some((a) => a.id === selectedId.value)) void select(null)
    /* list and detail: the first allocation is shown, the right side is never empty */
    if ((selectedId.value === null || !answer.some((a) => a.id === selectedId.value)) && answer.length) void select(answer[0].id)
  } catch (e) {
    if (current !== listSeq) return
    listError.value = co2ErrorText(e, t)
    listState.value = 'error'
  }
}

/* ---------- detail ---------- */
const selectedId = ref<number | null>(null)
const detail = shallowRef<Allocation | null>(null)
const detailState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const detailError = ref<string | null>(null)
let detailSeq = 0

async function select(id: number | null) {
  selectedId.value = id
  detail.value = null
  if (id === null) {
    detailState.value = 'idle'
    return
  }
  const current = ++detailSeq
  detailState.value = 'loading'
  try {
    const answer = await loadAllocation(auth.http, id, locale.value)
    if (current !== detailSeq) return
    detail.value = answer
    detailState.value = 'ready'
  } catch (e) {
    if (current !== detailSeq) return
    detailError.value = co2ErrorText(e, t)
    detailState.value = 'error'
  }
}

watch(
  [siteId, locale],
  () => {
    void select(null)
    void loadList()
  },
  { immediate: true },
)

const table = computed(() => (detail.value ? shareTable(allocationSeries(detail.value)) : null))
/** the rows that can be opened in an analysis: the source, then the outputs (clean data) */
const rowLinks = computed(() => {
  const a = detail.value
  if (!a) return []
  const links: { id: number; name: string }[] = []
  if (a.source) links.push({ id: a.source.id, name: a.source.name ?? '#' + a.source.id })
  for (const tg of a.targets) {
    const id = tg.outputClean ?? tg.output
    if (id !== null) links.push({ id, name: tg.name })
  }
  if (a.rest) {
    const id = a.rest.outputClean ?? a.rest.output
    if (id !== null) links.push({ id, name: a.rest.name })
  }
  return links
})

/* ---------- wizard and delete ---------- */
const wizard = ref<null | 'new' | 'edit'>(null)
const message = ref<{ ok: boolean; text: string } | null>(null)

function onSaved(saved: Allocation) {
  const created = wizard.value === 'new'
  wizard.value = null
  message.value = { ok: true, text: t(created ? 'allocations.created' : 'allocations.saved', { name: saved.name }) }
  void loadList().then(() => select(saved.id))
}

const deleting = ref(false)
const deleteRows = ref(false)
const deleteBusy = ref(false)
const deleteError = ref<string | null>(null)

function askDelete() {
  deleteRows.value = false
  deleteError.value = null
  deleting.value = true
}

async function confirmDelete() {
  const a = detail.value
  if (!a) return
  deleteBusy.value = true
  deleteError.value = null
  try {
    await deleteAllocation(auth.http, a.id, a.version ?? '', deleteRows.value, locale.value)
    deleting.value = false
    message.value = { ok: true, text: t('allocations.deleted', { name: a.name }) }
    select(null)
    void loadList()
  } catch (e) {
    deleteError.value = co2ErrorText(e, t)
  } finally {
    deleteBusy.value = false
  }
}

/* design system 11: aktuell ok, geändert warn, fehlerhaft error */
const STATUS: Record<string, BadgeVariant> = { OK: 'ok', CHANGED: 'warn', BROKEN: 'error' }
const statusVariant = (s: string) => STATUS[s] ?? 'neutral'
</script>

<template>
  <section class="iso reports allocations-page" aria-labelledby="alloc-title">
    <PageHeader :title="t('modules.allocations')" title-id="alloc-title" :description="t('allocations.description')">
      <template v-if="siteId" #primary>
        <button type="button" class="btn btn-primary alloc-new" @click="((message = null), (wizard = 'new'))">{{ t('allocations.new') }}</button>
      </template>
    </PageHeader>

    <PageToolbar v-if="site != null" :label="t('modules.filters')">
      <SiteSelect id="alloc-site" v-model="site" :options="sites" />
    </PageToolbar>
    <p v-if="message" class="alert edit-result" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">{{ message.text }}</p>

    <EmptyState v-if="!siteId">{{ t('allocations.noSites') }}</EmptyState>
    <LoadingState v-else-if="listState === 'loading' && !list" />
    <ErrorState v-else-if="listState === 'error'" @retry="loadList">{{ listError || t('modules.loadError') }}</ErrorState>
    <EmptyState v-else-if="list && !list.length" class="alloc-empty">
      {{ t('allocations.empty') }}
      <template #action><button type="button" class="btn btn-primary" @click="((message = null), (wizard = 'new'))">{{ t('allocations.new') }}</button></template>
    </EmptyState>

    <div v-else-if="list" class="rep-layout alloc-layout">
      <nav class="rep-side" :aria-label="t('allocations.listLabel')">
        <ul class="rep-list">
          <li v-for="a in list" :key="a.id">
            <button
              type="button"
              class="rep-item alloc-item"
              :class="{ 'is-selected': a.id === selectedId }"
              :aria-current="a.id === selectedId ? 'true' : undefined"
              @click="select(a.id)"
            >
              <span class="rep-item-name">{{ a.name }}</span>
              <span class="rep-item-meta">
                {{ a.source?.name ?? '' }} · {{ t('allocations.basis.' + a.basis) }} · {{ t('allocations.targetsCount', { n: a.targets }) }}<template v-if="a.rest"> + {{ t('allocations.rest') }}</template>
              </span>
              <StatusBadge v-if="a.status !== 'OK'" :variant="statusVariant(a.status)">{{ t('allocations.status.' + a.status) }}</StatusBadge>
            </button>
          </li>
        </ul>
      </nav>

      <div class="rep-main alloc-main">
        <LoadingState v-if="selectedId === null || detailState === 'loading'" :rows="3" />
        <ErrorState v-else-if="detailState === 'error'" @retry="select(selectedId)">{{ detailError || t('modules.loadError') }}</ErrorState>
        <template v-else-if="detail">
          <div class="alloc-head">
            <h2 id="alloc-detail-title">{{ detail.name }}</h2>
            <StatusBadge :variant="statusVariant(detail.status)">{{ t('allocations.status.' + detail.status) }}</StatusBadge>
            <span class="alloc-actions">
              <button v-if="detail.canWrite" type="button" class="btn btn-secondary btn-sm alloc-edit" @click="((message = null), (wizard = 'edit'))">{{ t('allocations.edit') }}</button>
              <button v-if="detail.canDelete" type="button" class="btn btn-secondary btn-sm alloc-delete" @click="askDelete">{{ t('allocations.delete') }}</button>
            </span>
          </div>
          <InfoStrip v-if="detail.status !== 'OK'" variant="warn" class="alloc-status-hint">{{ t('allocations.statusHint.' + detail.status) }}</InfoStrip>
          <dl class="mod-dl alloc-facts">
            <dt>{{ t('allocations.field.source') }}</dt>
            <dd>{{ detail.source?.name ?? '–' }}<span v-if="detail.source?.unit" class="muted"> [{{ detail.source.unit }}]</span></dd>
            <dt>{{ t('allocations.field.basis') }}</dt>
            <dd>{{ t('allocations.basis.' + detail.basis) }}</dd>
            <template v-if="detail.basis === 'AREA'">
              <dt>{{ t('allocations.field.total') }}</dt>
              <dd>{{ detail.total?.name ?? t('allocations.field.noTotal') }}</dd>
            </template>
          </dl>

          <h3 v-if="table && table.dates.length" id="alloc-share-title" class="alloc-share-title">{{ t('allocations.share.caption') }}</h3>
          <div v-if="table && table.dates.length" class="mod-table-wrap">
            <table class="mod-table alloc-share-table" aria-labelledby="alloc-share-title">
              <thead>
                <tr>
                  <th scope="col">{{ t('allocations.share.target') }}</th>
                  <th v-if="detail.basis === 'AREA'" scope="col">{{ t('allocations.field.area') }}</th>
                  <th v-for="d in table.dates" :key="String(d)" scope="col" class="num">{{ dateHead(d, locale, t) }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(r, i) in table.rows" :key="r.key" :class="{ 'is-rest': r.rest }">
                  <th scope="row">{{ r.name }}</th>
                  <td v-if="detail.basis === 'AREA'">{{ r.rest ? '' : (detail.targets[i]?.area?.name ?? '') }}</td>
                  <td v-for="(p, j) in r.percents" :key="j" class="num">{{ percentText(p, locale) || '–' }}</td>
                </tr>
              </tbody>
              <tfoot>
                <tr>
                  <th scope="row">{{ t('allocations.share.sum') }}</th>
                  <td v-if="detail.basis === 'AREA'"></td>
                  <td v-for="(p, i) in table.sums" :key="i" class="num">{{ percentText(p, locale) || '–' }}</td>
                </tr>
              </tfoot>
            </table>
          </div>
          <EmptyState v-else>{{ t('allocations.share.none') }}</EmptyState>
          <p class="edit-hint">{{ t('allocations.share.hint') }}</p>

          <section class="alloc-links" aria-labelledby="alloc-links-title">
            <h3 id="alloc-links-title">{{ t('allocations.links') }}</h3>
            <ul>
              <li v-for="l in rowLinks" :key="l.id">
                <RouterLink :to="{ name: 'rowAnalysis', params: { row: l.id } }">{{ l.name }}</RouterLink>
              </li>
            </ul>
          </section>
        </template>
      </div>
    </div>

    <AllocationWizard v-if="wizard && siteId" :site-id="Number(siteId)" :allocation="wizard === 'edit' ? detail : null" @saved="onSaved" @close="wizard = null" />
    <ConfirmDialog
      v-if="deleting && detail"
      :title="t('allocations.deleteTitle')"
      :message="t('allocations.deleteQuestion', { name: detail.name })"
      :confirm-label="t('allocations.delete')"
      :busy="deleteBusy"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="deleting = false"
    >
      <label class="alloc-delete-rows"><input v-model="deleteRows" type="checkbox" /> {{ t('allocations.deleteRows') }}</label>
    </ConfirmDialog>
  </section>
</template>
