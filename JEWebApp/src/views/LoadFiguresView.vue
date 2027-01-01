<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { buildXlsxGrid } from '../analysis/fileExport'
import { loadFigureMeters, loadFigureYear, type LoadFigureMeter, type LoadFigures, type LoadFigureYear } from '../api/loadFigures'
import { saveBlob } from '../iso/download'
import { useLoader } from '../iso/useLoader'
import {
  figureCsv,
  figureFileName,
  figureGrid,
  figureText,
  filterMeters,
  incomplete,
  meterOf,
  monthName,
  peakOf,
  peakTime,
  unitOf,
  visibleColumns,
  yearChoices,
  yearOf,
} from '../loadFigures/loadFigures'
import { useNarrow } from '../modules/useNarrow'
import { useSiteScope } from '../nav/useLinkedSite'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import TableCount from '../components/page/TableCount.vue'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/iso.css'
import '../styles/notes.css'
import '../styles/reports.css'
import '../styles/loadFigures.css'

/*
 * "Anlagen → Lastgang-Kennzahlen" (R15, docs/LOAD-PROFILE-FIGURES.md): electricity meters with a load profile of the
 * site chosen in the top bar on the left, the selected one (?meter=) with the year (?year=) on the right: one row per
 * month (active and reactive energy HT/NT, cos φ, peaks with their time, full-load hours, reactive excess and cost),
 * the year row, the settings the figures come from and CSV / XLSX export. List and detail (design system 7): on wide
 * screens the first meter is selected, so the right side is never empty.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const narrow = useNarrow()
const scope = useSiteScope()

const { data: meters, state, reload } = useLoader(() => loadFigureMeters(auth.http, null))
const search = ref('')
const atSite = computed<LoadFigureMeter[]>(() => (meters.value ?? []).filter((m) => scope.contains(m.site)))
const shown = computed(() => filterMeters(atSite.value, search.value, locale.value))

const meterId = computed(() => meterOf(route.query.meter))
const year = computed(() => yearOf(route.query.year))
const years = yearChoices()
const selected = computed(() => (meterId.value == null ? null : ((meters.value ?? []).find((m) => m.id === meterId.value) ?? null)))

const figures = shallowRef<LoadFigureYear | null>(null)
const figuresState = ref<'idle' | 'loading' | 'ready' | 'error' | 'notFound' | 'forbidden'>('idle')
let seq = 0

async function loadYear() {
  const id = meterId.value
  if (id == null) {
    figures.value = null
    figuresState.value = 'idle'
    return
  }
  const current = ++seq
  figuresState.value = 'loading'
  try {
    const answer = await loadFigureYear(auth.http, id, year.value, locale.value)
    if (current !== seq) return
    figures.value = answer
    figuresState.value = 'ready'
  } catch (e) {
    if (current !== seq) return
    const status = (e as { status?: number })?.status
    figures.value = null
    figuresState.value = status === 404 ? 'notFound' : status === 403 ? 'forbidden' : 'error'
  }
}
watch(() => [meterId.value, year.value, locale.value], loadYear, { immediate: true })

const itemId = (id: number) => `lf-item-${id}`

async function select(m: LoadFigureMeter) {
  if (m.id !== meterId.value) await router.replace({ query: { ...route.query, meter: String(m.id) } })
  if (narrow.value) {
    await nextTick()
    document.getElementById('lf-detail-title')?.focus()
  }
}

function setYear(value: string) {
  void router.replace({ query: { ...route.query, year: value } })
}

async function back() {
  const previous = meterId.value
  const query = { ...route.query }
  delete query.meter
  await router.replace({ query })
  await nextTick()
  if (previous != null) document.getElementById(itemId(previous))?.focus()
}

/* list and detail: the first meter of the list on wide screens (on phones the list comes first) */
watch(
  () => [shown.value, meterId.value, narrow.value] as const,
  ([list, id, isNarrow]) => {
    if (!isNarrow && id == null && list.length) void router.replace({ query: { ...route.query, meter: String(list[0].id) } })
  },
  { immediate: true },
)

const showList = computed(() => !narrow.value || meterId.value == null)
const showDetail = computed(() => !narrow.value || meterId.value != null)

const columns = computed(() => visibleColumns(figures.value))
const unit = (c: (typeof columns.value)[number]) => (figures.value ? unitOf(c, figures.value, t) : '')
const cell = (f: LoadFigures, c: (typeof columns.value)[number]) => figureText(f, c, locale.value)
const at = (f: LoadFigures, c: (typeof columns.value)[number]) => peakTime(peakOf(f, c)?.at, locale.value, figures.value?.zone)
const number = (v: number | null | undefined, max = 2) =>
  typeof v === 'number' && Number.isFinite(v) ? new Intl.NumberFormat(locale.value, { maximumFractionDigits: max }).format(v) : t('modules.none')

/* ---- export ---- */
const baseName = computed(() => figureFileName(t('loadFigures.fileName'), figures.value?.meter.name ?? '', figures.value?.year ?? year.value))

function exportCsv() {
  if (!figures.value) return
  const grid = figureGrid(figures.value, locale.value, t)
  saveBlob(new Blob([figureCsv(grid, locale.value)], { type: 'text/csv;charset=utf-8' }), baseName.value + '.csv')
}

function exportXlsx() {
  if (!figures.value) return
  const grid = figureGrid(figures.value, locale.value, t)
  const bytes = buildXlsxGrid(grid.header, grid.rows, t('loadFigures.sheetName'))
  saveBlob(new Blob([bytes as BlobPart], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), baseName.value + '.xlsx')
}
</script>

<template>
  <section class="iso reports load-figures" aria-labelledby="lf-title">
    <PageHeader :title="t('modules.loadFigures')" title-id="lf-title" :description="t('loadFigures.description')">
      <template v-if="meterId != null && showDetail" #actions>
        <button type="button" class="btn btn-secondary" data-export="csv" :disabled="!figures" @click="exportCsv">{{ t('loadFigures.exportCsv') }}</button>
        <button type="button" class="btn btn-secondary" data-export="xlsx" :disabled="!figures" @click="exportXlsx">{{ t('loadFigures.exportXlsx') }}</button>
      </template>
    </PageHeader>

    <LoadingState v-if="state === 'loading' && !meters" />
    <ErrorState v-else-if="state === 'error'" @retry="reload">{{ t('modules.loadError') }}</ErrorState>

    <EmptyState v-if="meters && !meters.length" class="lf-empty">{{ t('loadFigures.empty') }}</EmptyState>
    <EmptyState v-else-if="meters && !atSite.length">{{ t('modules.noneAtSite') }}</EmptyState>

    <div v-else-if="meters" class="rep-layout lf-layout" :class="{ 'is-narrow': narrow }">
      <nav v-if="showList" class="rep-side" :aria-label="t('loadFigures.listLabel')">
        <div class="mod-filters rep-search">
          <div class="control search">
            <label for="lf-search">{{ t('modules.search') }}</label>
            <input id="lf-search" v-model="search" type="search" :placeholder="t('loadFigures.searchPlaceholder')" />
          </div>
        </div>
        <TableCount :shown="shown.length" :total="atSite.length" />
        <EmptyState v-if="!shown.length" kind="filtered">{{ t('loadFigures.noMatch') }}</EmptyState>
        <ul class="rep-list" :aria-label="t('loadFigures.listLabel')">
          <li v-for="m in shown" :key="m.id">
            <button
              :id="itemId(m.id)"
              type="button"
              class="rep-item lf-item"
              :class="{ 'is-selected': m.id === meterId }"
              :aria-current="m.id === meterId ? 'true' : undefined"
              @click="select(m)"
            >
              <span v-if="m.site" class="rep-item-path">{{ m.site.name }}</span>
              <span class="rep-item-name">{{ m.name }}</span>
              <span class="rep-item-meta">
                {{ m.active.name }}<template v-if="m.reactive"> · {{ m.reactive.name }}</template>
              </span>
            </button>
          </li>
        </ul>
      </nav>

      <div v-if="showDetail" class="rep-main lf-main">
        <button v-if="narrow" type="button" class="btn btn-ghost btn-sm rep-back" @click="back">
          <span aria-hidden="true">‹ </span>{{ t('loadFigures.back') }}
        </button>
        <LoadingState v-if="meterId == null" :rows="3" />
        <template v-else>
          <div class="lf-head">
            <h2 id="lf-detail-title" tabindex="-1">{{ figures?.meter.name ?? selected?.name ?? '' }}</h2>
            <div class="control lf-year">
              <label for="lf-year">{{ t('loadFigures.yearLabel') }}</label>
              <select id="lf-year" :value="String(year)" @change="setYear(($event.target as HTMLSelectElement).value)">
                <option v-for="y in years" :key="y" :value="String(y)">{{ y }}</option>
              </select>
            </div>
          </div>

          <LoadingState v-if="figuresState === 'loading' && !figures" />
          <ErrorState v-else-if="figuresState === 'notFound'" :retry="false">{{ t('loadFigures.notFound') }}</ErrorState>
          <ErrorState v-else-if="figuresState === 'forbidden'" :retry="false">{{ t('loadFigures.forbidden') }}</ErrorState>
          <ErrorState v-else-if="figuresState === 'error'" @retry="loadYear">{{ t('modules.loadError') }}</ErrorState>

          <template v-if="figures">
            <InfoStrip v-for="(w, i) in figures.warnings ?? []" :key="i" variant="warn" class="lf-warning">{{ w.text || w.type }}</InfoStrip>
            <EmptyState v-if="!figures.months.length">{{ t('loadFigures.noMonths') }}</EmptyState>
            <div v-else class="mod-table-wrap">
              <table class="mod-table lf-table">
                <caption class="visually-hidden">{{ t('loadFigures.caption', { name: figures.meter.name, year: figures.year }) }}</caption>
                <thead>
                  <tr>
                    <th scope="col">{{ t('loadFigures.col.month') }}</th>
                    <th v-for="c in columns" :key="c.key" scope="col" class="num" :data-col="c.key">
                      {{ t('loadFigures.col.' + c.label) }}
                      <span v-if="unit(c)" class="lf-unit">{{ unit(c) }}</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="m in figures.months" :key="m.month" :class="{ 'is-incomplete': incomplete(m) }" :data-month="m.month">
                    <th scope="row">
                      {{ monthName(m.month ?? 0, locale) }}
                      <span v-if="incomplete(m)" class="lf-complete">
                        {{ m.running ? t('loadFigures.running') + ' · ' : '' }}{{ t('loadFigures.values', { n: m.intervals, m: m.expectedIntervals }) }}
                      </span>
                    </th>
                    <td v-for="c in columns" :key="c.key" class="num">
                      {{ cell(m, c) }}
                      <span v-if="c.peak && at(m, c)" class="lf-at">{{ at(m, c) }}</span>
                    </td>
                  </tr>
                </tbody>
                <tfoot v-if="figures.total">
                  <tr class="lf-total" :class="{ 'is-incomplete': incomplete(figures.total) }">
                    <th scope="row">{{ t('loadFigures.year', { year: figures.year }) }}</th>
                    <td v-for="c in columns" :key="c.key" class="num">
                      {{ cell(figures.total, c) }}
                      <span v-if="c.peak && at(figures.total, c)" class="lf-at">{{ at(figures.total, c) }}</span>
                    </td>
                  </tr>
                </tfoot>
              </table>
            </div>

            <section class="lf-settings" aria-labelledby="lf-settings-title">
              <h3 id="lf-settings-title">{{ t('loadFigures.settings.title') }}</h3>
              <dl class="lf-settings-list">
                <dt>{{ t('loadFigures.settings.source') }}</dt>
                <dd>
                  <router-link v-if="figures.settings.configuration" :to="{ name: 'costs', query: { id: String(figures.settings.configuration.id) } }">
                    {{ figures.settings.configuration.name }}
                  </router-link>
                  <template v-else>{{ t('loadFigures.settings.default') }}</template>
                </dd>
                <dt>{{ t('loadFigures.settings.htTimes') }}</dt>
                <dd>{{ figures.settings.htTimes || t('loadFigures.settings.htDefault') }}</dd>
                <dt>{{ t('loadFigures.settings.hlzf') }}</dt>
                <dd>{{ figures.settings.hlzf || t('modules.none') }}</dd>
                <template v-if="figures.meter.reactive">
                  <dt>{{ t('loadFigures.settings.freeShare') }}</dt>
                  <dd>{{ number(figures.settings.freeShare ?? 50, 1) }} %</dd>
                  <dt>{{ t('loadFigures.settings.price') }}</dt>
                  <dd>
                    <template v-if="figures.settings.price != null">{{ number(figures.settings.price, 4) }} {{ figures.settings.priceUnit || '' }}</template>
                    <template v-else>{{ t('modules.none') }}</template>
                  </dd>
                </template>
                <template v-else>
                  <dt>{{ t('loadFigures.settings.reactive') }}</dt>
                  <dd>{{ t('loadFigures.settings.noReactive') }}</dd>
                </template>
              </dl>
            </section>
          </template>
        </template>
      </div>
    </div>
  </section>
</template>
