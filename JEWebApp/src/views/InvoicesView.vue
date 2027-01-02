<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { matchesSite } from '../modules/search'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import KpiTile from '../components/page/KpiTile.vue'
import KpiTiles from '../components/page/KpiTiles.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import TableCount from '../components/page/TableCount.vue'
import type { BadgeVariant } from '../components/page/badge'
import SiteFilterSelect from '../components/nav/SiteFilterSelect.vue'
import { useLinkedSiteFilter } from '../nav/useLinkedSite'
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'
import VChart from 'vue-echarts'
import {
  checkInvoiceRange,
  defaultInvoiceFilter,
  defaultInvoiceRange,
  filterInvoices,
  formatAmount,
  formatConsumption,
  invoiceDate,
  invoiceMedium,
  invoicePeriod,
  invoiceSummaries,
  invoicesCsv,
  mediumOptions,
  monthLabel,
  monthlyChartOption,
  monthlySeries,
  type Amount,
  type InvoiceFilter,
  checkOptions,
  checkStatus,
} from '../accounting/invoices'
import { echartsLocale } from '../analysis/echarts'
import { formatNumber } from '../analysis/format'
import { browserTimeZone } from '../analysis/settings'
import { deleteInvoice, loadInvoices, type Invoice, type InvoiceMedium } from '../api/invoices'
import InvoiceDetails from '../components/accounting/InvoiceDetails.vue'
import InvoiceImportDialog from '../components/accounting/InvoiceImportDialog.vue'
import ManualInvoiceDialog from '../components/accounting/ManualInvoiceDialog.vue'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import { useBusy, writeErrorKind, writeErrorText } from '../edit/edit'
import { saveBlob } from '../iso/download'
import { useLoader } from '../iso/useLoader'
import { useNarrow } from '../modules/useNarrow'
import { notesCsvName, toggleTag } from '../notes/notes'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/iso.css'
import '../styles/notes.css'
import '../styles/reports.css'
import '../styles/edit.css'
import '../styles/accounting.css'

/*
 * Energy invoices (W4.7): the imported invoices of a time frame (by period start), medium chips, search
 * and site filter, totals and a monthly column chart per medium, the table (cards on phone width) with a detail
 * panel (line items, original file) and CSV export.
 * E6.1: "Rechnungen importieren" (with canImport) and "Löschen" in the details (with canDelete; version → 409).
 * Design system 6: page header ("Neue Rechnung" = R01 manual invoice as the primary action, import and CSV as
 * secondary actions), KPI tiles per medium, status badges of the invoice check, empty/loading/error states.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const narrow = useNarrow()

const range = reactive(defaultInvoiceRange())
const rangeCheck = computed(() => checkInvoiceRange(range.from, range.to))

let requested = { ...range }
const { data, state, reload } = useLoader(() => {
  requested = { ...range }
  return loadInvoices(auth.http, { from: range.from, to: range.to, timeZone: browserTimeZone() })
})

/* a valid new time frame loads again; an invalid one keeps the shown invoices */
watch([() => range.from, () => range.to], () => {
  if (rangeCheck.value === 'ok') reload()
})

function resetRange() {
  Object.assign(range, defaultInvoiceRange())
}

const filter = reactive<InvoiceFilter>(defaultInvoiceFilter())
useLinkedSiteFilter(filter)
const selected = ref<number | null>(null)

/* links of the start page: ?check=DEVIATION filters the check status, ?id= opens one invoice */
const route = useRoute()
const CHECK_QUERY = ['OK', 'DEVIATION', 'NOT_CHECKABLE', 'NONE'] as const
const queryCheck = route.query.check
if (typeof queryCheck === 'string' && (CHECK_QUERY as readonly string[]).includes(queryCheck)) {
  filter.check = queryCheck as InvoiceFilter['check']
}
const queryId = Number(route.query.id)
if (Number.isInteger(queryId) && queryId > 0) selected.value = queryId

const all = computed<Invoice[]>(() => data.value?.invoices ?? [])
const rows = computed(() => filterInvoices(all.value, filter, locale.value))
/* chip counts of the chosen site (the site filter is linked with the picker in the top bar) */
const atSite = computed(() => all.value.filter((x) => matchesSite(x.site ? { id: x.site.id, name: '', names: {} } : null, filter.site)))
const media = computed(() => mediumOptions(atSite.value, filter.media))
const withoutSite = computed(() => all.value.some((inv) => !inv.site))
const summaries = computed(() => invoiceSummaries(rows.value))
const series = computed(() => monthlySeries(rows.value))

watch(data, () => {
  const known = new Set(mediumOptions(all.value).map((m) => m.id))
  filter.media = filter.media.filter((m) => known.has(m))
  if (selected.value != null && !all.value.some((inv) => inv.id === selected.value)) selected.value = null
})

/* R03: invoice check */
const checks = computed(() => checkOptions(atSite.value))
const CHECK_VARIANT: Record<ReturnType<typeof checkStatus>, BadgeVariant> = { OK: 'ok', DEVIATION: 'warn', NOT_CHECKABLE: 'neutral', NONE: 'accent' }
const checkVariant = (inv: Invoice) => CHECK_VARIANT[checkStatus(inv)]

function toggleMedium(m: InvoiceMedium) {
  filter.media = toggleTag(filter.media, m) as InvoiceMedium[]
}

const filtered = computed(() => !!filter.text.trim() || filter.media.length > 0 || filter.check !== 'all')
/* the site stays: it is the context of the top bar */
function resetFilter() {
  Object.assign(filter, { ...defaultInvoiceFilter(), site: filter.site })
}

function toggle(id: number) {
  selected.value = selected.value === id ? null : id
}

const mediumName = (m: InvoiceMedium) => t('invoices.medium.' + m)
const medium = (inv: Invoice) => mediumName(invoiceMedium(inv))
const period = (inv: Invoice) => invoicePeriod(inv, locale.value)
const date = (inv: Invoice) => invoiceDate(inv, locale.value)
const amount = (v: number | null) => formatAmount(v, locale.value)
const consumption = (inv: Invoice) => formatConsumption(inv.consumption, inv.consumptionUnit, locale.value)
const negative = (v: number | null | undefined) => typeof v === 'number' && v < 0
const showDetails = (inv: Invoice) => t('modules.showDetails', { title: [inv.number, inv.seller].filter(Boolean).join(' – ') || '#' + inv.id })
const domId = (inv: Invoice, suffix: string) => `invoice-${inv.id}-${suffix}`

const sumText = (list: Amount[], kind: 'unit' | 'currency') =>
  list.length
    ? list
        .map((a) => {
          const value = kind === 'unit' ? formatNumber(a.value, locale.value, { min: 0, max: 2 }) : formatAmount(a.value, locale.value)
          return a.key ? `${value} ${a.key}` : value
        })
        .join(' · ')
    : t('modules.none')

const tileNote = (s: (typeof summaries.value)[number]) =>
  [
    t('invoices.summary.invoices', s.count) + (s.credits ? ', ' + t('invoices.summary.credits', s.credits) : ''),
    t('invoices.summary.net') + ' ' + sumText(s.net, 'currency'),
    t('invoices.summary.gross') + ' ' + sumText(s.gross, 'currency'),
  ].join(' · ')

const chartLabels = computed(() => ({
  consumption: t('invoices.chart.consumption'),
  cost: t('invoices.chart.cost'),
  month: (key: string) => monthLabel(key, locale.value),
}))
const charts = computed(() => series.value.map((s) => ({ s, option: monthlyChartOption(s, chartLabels.value, locale.value) })))
const initOptions = computed(() => ({ locale: echartsLocale(locale.value) }))

function exportCsv() {
  const h = (id: string) => t('invoices.col.' + id)
  const csv = invoicesCsv(
    rows.value,
    {
      periodStart: h('periodStart'),
      periodEnd: h('periodEnd'),
      number: h('number'),
      date: h('date'),
      seller: h('seller'),
      medium: h('medium'),
      meterPoint: h('meterPoint'),
      consumption: h('consumption'),
      unit: h('unit'),
      net: h('net'),
      tax: h('tax'),
      gross: h('gross'),
      currency: h('currency'),
      credit: h('credit'),
      site: h('site'),
      path: h('path'),
    },
    { mediumName, yes: t('invoices.yes') },
    locale.value,
  )
  saveBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), notesCsvName(t('invoices.title'), requested.from, requested.to))
}

/* ---------- E6.1: import and delete ---------- */

const canImport = computed(() => data.value?.canImport === true)
const writable = computed(() => canImport.value || all.value.some((inv) => inv.canDelete === true))
const importOpen = ref(false)
const message = ref<{ ok: boolean; text: string } | null>(null)

function openImport() {
  message.value = null
  importOpen.value = true
}

/* R01: an invoice without e-invoice file */
const manualOpen = ref(false)
function openManual() {
  message.value = null
  manualOpen.value = true
}
async function manualSaved() {
  manualOpen.value = false
  message.value = { ok: true, text: t('invoiceEdit.manual.saved') }
  await reload()
}

const deleting = ref<Invoice | null>(null)
const deleteError = ref<string | null>(null)
const { busy: deleteBusy, run } = useBusy()
const invoiceName = (inv: Invoice) => inv.number || '#' + inv.id

function askDelete(inv: Invoice) {
  if (!inv.canDelete) return
  message.value = null
  deleteError.value = null
  deleting.value = inv
}

async function confirmDelete() {
  const inv = deleting.value
  if (!inv) return
  await run(async () => {
    try {
      await deleteInvoice(auth.http, inv.id, inv.version ?? '')
      deleting.value = null
      if (selected.value === inv.id) selected.value = null
      message.value = { ok: true, text: t('invoiceEdit.deleted', { number: invoiceName(inv) }) }
      await reload()
    } catch (e) {
      const kind = writeErrorKind(e)
      if (kind === 'conflict' || kind === 'notFound') {
        deleting.value = null
        message.value = { ok: false, text: kind === 'conflict' ? t('invoiceEdit.conflictDelete', { number: invoiceName(inv) }) : writeErrorText(e, t) }
        await reload()
        return
      }
      deleteError.value = writeErrorText(e, t)
    }
  })
}

function cancelDelete() {
  if (!deleteBusy.value) deleting.value = null
}

const tableColumns = ['period', 'number', 'date', 'seller', 'medium', 'meterPoint', 'consumption', 'net', 'tax', 'gross', 'currency', 'check'] as const
const numericColumns = new Set(['consumption', 'net', 'tax', 'gross'])
</script>

<template>
  <section class="iso notes invoices" aria-labelledby="invoices-title">
    <PageHeader :title="t('modules.invoices')" title-id="invoices-title" :description="t('invoices.description')">
      <template v-if="canImport || data" #actions>
        <button v-if="canImport" type="button" class="btn btn-secondary inv-import" @click="openImport">{{ t('invoiceEdit.importAction') }}</button>
        <button v-if="data" type="button" class="btn btn-secondary inv-csv" :disabled="!rows.length" :aria-label="t('invoices.export.csvLabel')" @click="exportCsv">
          {{ t('invoices.export.csv') }}
        </button>
      </template>
      <template v-if="canImport" #primary>
        <button type="button" class="btn btn-primary inv-manual" @click="openManual">{{ t('invoices.new') }}</button>
      </template>
    </PageHeader>
    <InfoStrip v-if="data && !writable" class="read-only">{{ t('invoices.readOnly') }}</InfoStrip>
    <p v-if="message" class="alert edit-result inv-message" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">
      {{ message.text }}
    </p>

    <fieldset class="page-toolbar mod-filters notes-range">
      <legend class="visually-hidden">{{ t('invoices.range.label') }}</legend>
      <div class="control">
        <label for="invoices-from">{{ t('invoices.range.from') }}</label>
        <input
          id="invoices-from"
          v-model="range.from"
          type="date"
          :max="range.to || undefined"
          :aria-invalid="rangeCheck !== 'ok'"
          aria-describedby="invoices-range-hint invoices-range-msg"
        />
      </div>
      <div class="control">
        <label for="invoices-to">{{ t('invoices.range.to') }}</label>
        <input
          id="invoices-to"
          v-model="range.to"
          type="date"
          :min="range.from || undefined"
          :aria-invalid="rangeCheck !== 'ok'"
          aria-describedby="invoices-range-hint invoices-range-msg"
        />
      </div>
      <div class="control">
        <button type="button" class="btn btn-secondary notes-reset" @click="resetRange">{{ t('invoices.range.reset') }}</button>
      </div>
      <p id="invoices-range-hint" class="muted inv-hint">{{ t('invoices.rangeHint') }}</p>
      <p id="invoices-range-msg" class="notes-range-msg" :class="{ 'iso-error': rangeCheck !== 'ok' }" role="status">
        <template v-if="rangeCheck !== 'ok'">{{ t('invoices.range.' + rangeCheck) }}</template>
      </p>
    </fieldset>

    <LoadingState v-if="state === 'loading' && !data" />
    <ErrorState v-else-if="state === 'error'" @retry="reload">{{ t('modules.loadError') }}</ErrorState>

    <template v-if="data">
      <fieldset class="page-toolbar mod-filters">
        <legend class="visually-hidden">{{ t('modules.filters') }}</legend>
        <SiteFilterSelect id="invoices-site" v-model="filter.site" :without-site="withoutSite" />
        <div class="control search">
          <label for="invoices-search">{{ t('modules.search') }}</label>
          <input id="invoices-search" v-model="filter.text" type="search" :placeholder="t('invoices.searchPlaceholder')" />
        </div>
      </fieldset>

      <div v-if="media.length" class="notes-tags" role="group" :aria-label="t('invoices.mediumFilter')">
        <span class="seg-label" aria-hidden="true">{{ t('invoices.mediumFilter') }}</span>
        <button type="button" class="notes-chip" :aria-pressed="!filter.media.length" @click="filter.media = []">{{ t('invoices.allMedia') }}</button>
        <button
          v-for="m in media"
          :key="m.id"
          type="button"
          class="notes-chip"
          :data-medium="m.id"
          :aria-pressed="filter.media.includes(m.id)"
          @click="toggleMedium(m.id)"
        >
          {{ mediumName(m.id) }} <span class="notes-chip-count">{{ m.count }}</span>
        </button>
      </div>

      <div v-if="checks.length > 1 || (checks.length && checks[0].id !== 'NONE')" class="notes-tags inv-check-chips" role="group" :aria-label="t('invoices.check.filter')">
        <span class="seg-label" aria-hidden="true">{{ t('invoices.check.filter') }}</span>
        <button type="button" class="notes-chip" :aria-pressed="filter.check === 'all'" @click="filter.check = 'all'">{{ t('invoices.check.all') }}</button>
        <button
          v-for="c in checks"
          :key="c.id"
          type="button"
          class="notes-chip"
          :data-check="c.id"
          :aria-pressed="filter.check === c.id"
          @click="filter.check = filter.check === c.id ? 'all' : c.id"
        >
          {{ t('invoices.check.short.' + c.id) }} <span class="notes-chip-count">{{ c.count }}</span>
        </button>
      </div>

      <InfoStrip v-if="data.truncated" variant="warn" class="notes-truncated">{{ t('invoices.truncated', { n: all.length }) }}</InfoStrip>

      <KpiTiles v-if="summaries.length" class="inv-summary" :label="t('invoices.summary.title')">
        <KpiTile
          v-for="s in summaries"
          :key="s.medium"
          class="inv-tile"
          :data-medium="s.medium"
          :label="mediumName(s.medium)"
          :value="sumText(s.consumption, 'unit')"
          :note="tileNote(s)"
        />
      </KpiTiles>

      <section v-if="charts.length" class="inv-charts" aria-labelledby="invoices-charts-title">
        <h2 id="invoices-charts-title" class="iso-stats-title">{{ t('invoices.chart.title') }}</h2>
        <div class="inv-chart-grid">
          <figure v-for="c in charts" :key="c.s.medium" class="inv-chart-card" :data-medium="c.s.medium">
            <figcaption>{{ mediumName(c.s.medium) }}</figcaption>
            <div class="inv-chart" role="img" :aria-label="t('invoices.chart.label', { medium: mediumName(c.s.medium) })">
              <VChart :theme="$chartTheme?.name" :option="c.option" :init-options="initOptions" :update-options="{ notMerge: true }" autoresize />
            </div>
          </figure>
        </div>
      </section>

      <TableCount v-if="all.length" class="mod-count" :shown="rows.length" :total="all.length" />

      <EmptyState v-if="!all.length">{{ t('invoices.empty') }}</EmptyState>
      <EmptyState v-else-if="!rows.length" kind="filtered">
        {{ t('invoices.noMatch') }}
        <template v-if="filtered" #action><button type="button" class="btn btn-secondary inv-reset" @click="resetFilter">{{ t('invoices.resetFilter') }}</button></template>
      </EmptyState>

      <ul v-else-if="narrow" class="mod-cards">
        <li v-for="inv in rows" :key="inv.id" class="mod-card notes-card inv-card" :class="{ 'is-credit': inv.credit }">
          <h2>{{ period(inv) || date(inv) }}</h2>
          <p class="inv-card-head">
            {{ inv.seller }}
            <StatusBadge class="inv-medium">{{ medium(inv) }}</StatusBadge>
            <StatusBadge v-if="inv.credit" variant="info" class="inv-credit">{{ t('invoices.credit') }}</StatusBadge>
          </p>
          <dl class="mod-dl">
            <dt>{{ t('invoices.col.number') }}</dt>
            <dd>{{ inv.number || t('modules.none') }}</dd>
            <dt>{{ t('invoices.col.date') }}</dt>
            <dd>{{ date(inv) || t('modules.none') }}</dd>
            <template v-if="inv.meterPoint">
              <dt>{{ t('invoices.col.meterPoint') }}</dt>
              <dd class="inv-mono">{{ inv.meterPoint }}</dd>
            </template>
            <dt>{{ t('invoices.col.consumption') }}</dt>
            <dd :class="{ 'is-negative': negative(inv.consumption) }">{{ consumption(inv) || t('modules.none') }}</dd>
            <dt>{{ t('invoices.col.gross') }}</dt>
            <dd :class="{ 'is-negative': negative(inv.gross) }">
              {{ amount(inv.gross) || t('modules.none') }} {{ inv.gross != null ? inv.currency ?? '' : '' }}
            </dd>
            <dt>{{ t('invoices.col.check') }}</dt>
            <dd><StatusBadge :variant="checkVariant(inv)" class="inv-check-badge">{{ t('invoices.check.short.' + checkStatus(inv)) }}</StatusBadge></dd>
          </dl>
          <button
            type="button"
            class="mod-toggle"
            :aria-expanded="selected === inv.id"
            :aria-controls="domId(inv, 'c')"
            :aria-label="showDetails(inv)"
            @click="toggle(inv.id)"
          >
            <span class="chevron" aria-hidden="true">›</span>{{ t('modules.details') }}
          </button>
          <div v-if="selected === inv.id" :id="domId(inv, 'c')" class="mod-details">
            <InvoiceDetails :invoice="inv" removable @remove="askDelete(inv)" @changed="reload" />
          </div>
        </li>
      </ul>

      <div v-else class="mod-table-wrap">
        <table class="mod-table iso-table notes-table inv-table">
          <caption class="visually-hidden">{{ t('invoices.title') }}</caption>
          <thead>
            <tr>
              <th scope="col" class="iso-toggle-col"><span class="visually-hidden">{{ t('modules.details') }}</span></th>
              <th v-for="c in tableColumns" :key="c" scope="col" :class="{ num: numericColumns.has(c) }">{{ t('invoices.col.' + c) }}</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="inv in rows" :key="inv.id">
              <tr class="mod-row notes-row inv-row" :class="{ 'is-selected': selected === inv.id, 'is-credit': inv.credit }" @click="toggle(inv.id)">
                <td class="iso-toggle-col">
                  <button
                    type="button"
                    class="mod-toggle"
                    :aria-expanded="selected === inv.id"
                    :aria-controls="domId(inv, 'd')"
                    :aria-label="showDetails(inv)"
                    :title="showDetails(inv)"
                    @click.stop="toggle(inv.id)"
                  >
                    <span class="chevron" aria-hidden="true">›</span>
                  </button>
                </td>
                <td class="nowrap">{{ period(inv) }}</td>
                <td class="iso-text">
                  {{ inv.number }}
                  <StatusBadge v-if="inv.credit" variant="info" class="inv-credit">{{ t('invoices.credit') }}</StatusBadge>
                </td>
                <td class="nowrap">{{ date(inv) }}</td>
                <td class="iso-text">{{ inv.seller }}</td>
                <td class="nowrap">{{ medium(inv) }}</td>
                <td class="iso-text inv-mono">{{ inv.meterPoint }}</td>
                <td class="num nowrap" :class="{ 'is-negative': negative(inv.consumption) }">{{ consumption(inv) }}</td>
                <td class="num nowrap" :class="{ 'is-negative': negative(inv.net) }">{{ amount(inv.net) }}</td>
                <td class="num nowrap" :class="{ 'is-negative': negative(inv.tax) }">{{ amount(inv.tax) }}</td>
                <td class="num nowrap" :class="{ 'is-negative': negative(inv.gross) }">{{ amount(inv.gross) }}</td>
                <td class="nowrap">{{ inv.currency }}</td>
                <td class="nowrap"><StatusBadge :variant="checkVariant(inv)" class="inv-check-badge">{{ t('invoices.check.short.' + checkStatus(inv)) }}</StatusBadge></td>
              </tr>
              <tr v-if="selected === inv.id" :id="domId(inv, 'd')" class="mod-detail">
                <td :colspan="tableColumns.length + 1"><InvoiceDetails :invoice="inv" removable @remove="askDelete(inv)" @changed="reload" /></td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>
    </template>

    <InvoiceImportDialog v-if="importOpen" @close="importOpen = false" @imported="reload" />
    <ManualInvoiceDialog v-if="manualOpen" @close="manualOpen = false" @saved="manualSaved" />
    <ConfirmDialog
      v-if="deleting"
      :title="t('invoiceEdit.deleteTitle')"
      :message="t('invoiceEdit.deleteQuestion')"
      :confirm-label="t('invoiceEdit.delete')"
      :busy="deleteBusy"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="cancelDelete"
    />
  </section>
</template>
