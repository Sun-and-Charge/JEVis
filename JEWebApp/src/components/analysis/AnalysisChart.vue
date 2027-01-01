<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import VChart from 'vue-echarts'
import { echartsLocale } from '../../analysis/echarts'
import { bandDaysByRow, bandHint, bandTemperatureNote, bandsByRow, chartOffersBand, type ExpectedBandState } from '../../analysis/expected'
import { drawnRows, type ChartView, type RowView } from '../../analysis/model'
import { editableRowNote, notePointFromClick, type ChartClick, type NotePoint } from '../../analysis/notes'
import { chartOption, type OptionContext } from '../../analysis/options'
import { fileName } from '../../analysis/table'
import { dataUrlBytes, jpegPdf } from '../../analysis/fileExport'
import { exportContent, exportCsv, exportXlsx, type ExportOptions } from '../../analysis/tableExport'
import { timeExtent, zoomRange } from '../../analysis/quickValues'
import DataTable from './DataTable.vue'
import ExportDialog from './ExportDialog.vue'
import RegressionSummary from './RegressionSummary.vue'
import ModelPanel from './ModelPanel.vue'
import { modelsInChart } from '../../analysis/modelRows'
import type { RegressionModelInfo } from '../../api/regressionModels'
import SummaryTable from './SummaryTable.vue'
import { chart as tc } from '../../theme/chartColors'

const props = defineProps<{
  chart: ChartView
  ctx: OptionContext
  /** resolved time frame (epoch ms) */
  from: number | null
  to: number | null
  /** file name prefix for exports (analysis name) */
  exportName: string
  /** expected bands per row key (view option of a saved analysis); without it the chart offers none */
  bands?: Record<string, ExpectedBandState>
  /** item 04 A: models of the shown rows; without it (edit mode) no model panel and no "Als Modell speichern" */
  models?: RegressionModelInfo[]
  /** aggregation of the analysis (preselects the model aggregation) */
  aggregation?: string
  /** time zone of the shown period (model dates, monthly table) */
  timeZone?: string
}>()
const { t, locale } = useI18n()
/* E1: a click on a point / note marker (note dialog), actions of the summary table */
/* E3: a filter text of a table chart was changed */
const emit = defineEmits<{ note: [point: NotePoint]; addNote: [row: RowView]; entry: [row: RowView]; filter: [column: string, text: string]; band: [row: RowView]; modelsChanged: [] }>()

/* expected band ("Erwartungsbereich"): offered for saved analyses (bands given) in charts with a time axis */
const bandable = computed(() => !!props.bands && chartOffersBand(props.chart, !!props.ctx.duration))
const banded = computed(() => (bandable.value ? props.chart.rows.map((r) => r.key).filter((k) => props.bands![k]) : []))
const bandHints = computed(() =>
  bandable.value
    ? props.chart.rows.flatMap((r) => {
        const hint = bandHint(props.bands![r.key])
        return hint ? [{ key: r.key, name: r.name, hint }] : []
      })
    : [],
)
/* temperature-adjusted bands: "Erwartungsbereich „…“: temperaturbereinigt (Heizung, R² 0,87)" */
const bandNotes = computed(() =>
  bandable.value
    ? props.chart.rows.flatMap((r) => {
        const text = bandTemperatureNote(props.bands![r.key], r.name, locale.value, t)
        return text ? [{ key: r.key, text }] : []
      })
    : [],
)

/* item 04 A: model panels of charts with a time axis (a regression chart offers "Als Modell speichern" instead) */
const modelEntries = computed(() => (props.models && props.chart.kind === 'xy' ? modelsInChart(props.chart.rows, props.models) : []))
const zone = computed(() => props.timeZone || Intl.DateTimeFormat().resolvedOptions().timeZone)

const noteClicks = computed(() => props.chart.kind === 'xy' && props.chart.rows.some((r) => r.canAddNote || r.notes?.some(editableRowNote)))

/** Time at the x position of a click (lines without symbols), null if it cannot be computed. */
function pixelTime(click: ChartClick & { event?: { offsetX?: number; offsetY?: number } }): number | null {
  const x = click.event?.offsetX
  const y = click.event?.offsetY
  if (typeof x !== 'number' || typeof y !== 'number' || !chartRef.value) return null
  try {
    const v = (chartRef.value as unknown as { convertFromPixel: (finder: unknown, px: number[]) => unknown }).convertFromPixel({ xAxisIndex: 0 }, [x, y])
    const n = Array.isArray(v) ? v[0] : v
    return typeof n === 'number' && Number.isFinite(n) ? n : null
  } catch {
    return null
  }
}

function onClick(click: ChartClick & { event?: { offsetX?: number; offsetY?: number } }) {
  if (props.chart.kind !== 'xy') return
  const point = notePointFromClick(props.chart.rows, click, pixelTime(click))
  if (point) emit('note', point)
}

const chartRef = ref<InstanceType<typeof VChart> | null>(null)
const isTable = computed(() => props.chart.kind === 'table')

/* new option object only when the inputs change; notMerge so removed series disappear */
function optionCtx(): OptionContext {
  const bands = bandable.value ? bandsByRow(props.bands!) : null
  if (!noteClicks.value && !bands) return props.ctx
  const bandDays = bands ? bandDaysByRow(props.bands!, locale.value, t, zone.value) : null
  return { ...props.ctx, ...(noteClicks.value ? { noteClicks: true } : {}), ...(bands ? { bands, bandDays: bandDays! } : {}) }
}
const option = shallowRef(chartOption(props.chart, optionCtx(), props.from, props.to))
function update() {
  option.value = chartOption(props.chart, optionCtx(), props.from, props.to)
  // a new option (notMerge) shows the whole range again
  zoom.value = null
}
watch(() => [props.chart, props.ctx, props.from, props.to, props.bands] as const, update)
// ECharts measures (and caches) text widths when drawing: start once Montserrat is loaded, or the legend overlaps
const fontsReady = ref(!document.fonts || document.fonts.status === 'loaded')
onMounted(() => {
  if (!fontsReady.value) document.fonts.ready.finally(() => (fontsReady.value = true))
})
const initOptions = computed(() => ({ locale: echartsLocale(locale.value) }))
const headingId = computed(() => `chart-${props.chart.id}-title`)

const baseName = computed(() => fileName(`${props.exportName} - ${props.chart.name}`))

function download(href: string, name: string) {
  const a = document.createElement('a')
  a.href = href
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
}

function exportPng() {
  const url = chartRef.value?.getDataURL({ type: 'png', pixelRatio: 2, backgroundColor: tc.surface })
  if (url) download(url, baseName.value + '.png')
}

function exportJpeg() {
  const url = chartRef.value?.getDataURL({ type: 'jpeg', pixelRatio: 2, backgroundColor: tc.surface })
  if (url) download(url, baseName.value + '.jpg')
}

function downloadBytes(bytes: Uint8Array, type: string, name: string) {
  const url = URL.createObjectURL(new Blob([bytes as BlobPart], { type }))
  download(url, name)
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/** R18: the chart as one-page PDF (A4 landscape) with the chart name as title. */
function exportPdf() {
  const instance = chartRef.value as unknown as { getWidth?: () => number; getHeight?: () => number } | null
  const url = chartRef.value?.getDataURL({ type: 'jpeg', pixelRatio: 2, backgroundColor: tc.surface })
  if (!url || !instance?.getWidth || !instance.getHeight) return
  const pdf = jpegPdf(dataUrlBytes(url), Math.round(instance.getWidth() * 2), Math.round(instance.getHeight() * 2), `${props.exportName} – ${props.chart.name}`)
  downloadBytes(pdf, 'application/pdf', baseName.value + '.pdf')
}

/* ---- item 04 C: export dialog (values, calculated columns, sums, statistics, notes as CSV or XLSX) ---- */
const exporting = ref(false)

function exportData(format: 'csv' | 'xlsx', options: ExportOptions) {
  exporting.value = false
  const content = exportContent(props.chart, options, {
    time: t('analysis.table.time'),
    sum: t('analysisEdit.table.sum'),
    noteOf: (name: string) => t('tableCalc.export.noteOf', { name }),
    values: t('tableCalc.export.sheetValues'),
    statistics: t('tableCalc.export.sheetStatistics'),
    stats: {
      name: t('analysis.summary.name'),
      min: t('analysis.summary.min'),
      max: t('analysis.summary.max'),
      avg: t('analysis.summary.avg'),
      sum: t('analysis.summary.sum'),
      count: t('tableCalc.stats.count'),
      first: t('tableCalc.stats.first'),
      last: t('tableCalc.stats.last'),
      unit: t('analysis.summary.unit'),
    },
  })
  if (format === 'xlsx') {
    downloadBytes(exportXlsx(content), 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', baseName.value + '.xlsx')
    return
  }
  const url = URL.createObjectURL(new Blob([exportCsv(content, locale.value)], { type: 'text/csv;charset=utf-8' }))
  download(url, baseName.value + '.csv')
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/* ---- item 04 C: statistics of the zoomed range (charts with a time axis, not for load duration curves) ---- */
const zoom = ref<{ from: number; to: number } | null>(null)
const zoomable = computed(() => props.chart.kind === 'xy' && !props.ctx.duration)

interface ChartApi {
  getOption?: () => { dataZoom?: unknown[] } | undefined
  dispatchAction?: (action: Record<string, unknown>) => void
}

function onZoom() {
  if (!zoomable.value) return
  const api = chartRef.value as unknown as ChartApi | null
  const state = api?.getOption?.()?.dataZoom?.[0] as Parameters<typeof zoomRange>[0]
  zoom.value = zoomRange(state, timeExtent(drawnRows(props.chart)))
}

function resetZoom() {
  zoom.value = null
  ;(chartRef.value as unknown as ChartApi | null)?.dispatchAction?.({ type: 'dataZoom', start: 0, end: 100 })
}
</script>

<template>
  <section class="chart" :aria-labelledby="headingId">
    <header class="head">
      <h2 :id="headingId">{{ chart.name }}</h2>
      <div class="exports">
        <button v-if="!isTable" type="button" class="export" :aria-label="t('analysis.export.pngLabel', { name: chart.name })" :title="t('analysis.export.pngLabel', { name: chart.name })" @click="exportPng">
          <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M8 2v8m-3.5-3.5L8 10l3.5-3.5M3 13h10" /></svg>{{ t('analysis.export.png') }}
        </button>
        <button v-if="!isTable" type="button" class="export" :aria-label="t('analysis.export.jpegLabel', { name: chart.name })" :title="t('analysis.export.jpegLabel', { name: chart.name })" @click="exportJpeg">
          {{ t('analysis.export.jpeg') }}
        </button>
        <button v-if="!isTable" type="button" class="export" :aria-label="t('analysis.export.pdfLabel', { name: chart.name })" :title="t('analysis.export.pdfLabel', { name: chart.name })" @click="exportPdf">
          {{ t('analysis.export.pdf') }}
        </button>
        <button
          type="button"
          class="export export-data"
          aria-haspopup="dialog"
          :aria-label="t('tableCalc.export.buttonLabel', { name: chart.name })"
          :title="t('tableCalc.export.buttonLabel', { name: chart.name })"
          @click="exporting = true"
        >
          <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M8 2v8m-3.5-3.5L8 10l3.5-3.5M3 13h10" /></svg>{{ t('tableCalc.export.button') }}…
        </button>
      </div>
    </header>

    <DataTable v-if="isTable" :chart="chart" :ctx="ctx" @filter="(column: string, text: string) => emit('filter', column, text)" />
    <template v-else>
      <div class="canvas">
        <VChart :theme="$chartTheme?.name"
          v-if="fontsReady"
          ref="chartRef"
          :option="option ?? {}"
          :init-options="initOptions"
          :update-options="{ notMerge: true }"
          autoresize
          @click="onClick"
          @datazoom="onZoom"
        />
      </div>
      <p v-if="noteClicks" class="note-hint">{{ t('noteEdit.chartHint') }}</p>
      <p v-for="h in bandHints" :key="h.key" class="note-hint band-hint" role="status">
        {{ t(h.hint === 'learning' ? 'analysis.band.learning' : 'analysis.band.error', { name: h.name }) }}
      </p>
      <p v-for="n in bandNotes" :key="'temp-' + n.key" class="note-hint band-temperature">{{ n.text }}</p>
      <RegressionSummary
        v-if="chart.kind === 'regression'"
        :chart="chart"
        :can-save="!!models"
        :aggregation="aggregation ?? ''"
        :from="from"
        :to="to"
        :time-zone="zone"
        @created="emit('modelsChanged')"
      />
      <ModelPanel v-for="entry in modelEntries" :key="entry.model.calc" :entry="entry" :time-zone="zone" @refitted="emit('modelsChanged')" />
      <SummaryTable
        :chart="chart"
        :ctx="ctx"
        :bandable="bandable"
        :banded="banded"
        :zoom="zoom"
        @reset-zoom="resetZoom"
        @add-note="(r: RowView) => emit('addNote', r)"
        @entry="(r: RowView) => emit('entry', r)"
        @band="(r: RowView) => emit('band', r)"
      />
    </template>
    <ExportDialog v-if="exporting" :chart="chart" @close="exporting = false" @export="exportData" />
  </section>
</template>

<style scoped>
.chart {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  padding: 0.9rem 1rem 0.6rem;
  min-width: 0;
}

.head {
  display: flex;
  align-items: baseline;
  gap: 0.75rem;
  margin-bottom: 0.5rem;
}

h2 {
  flex: 1;
  min-width: 0;
  margin: 0;
  font-size: var(--font-base);
  overflow-wrap: anywhere;
}

.exports {
  display: flex;
  gap: 0.25rem;
  flex: none;
}

.export {
  display: inline-flex;
  align-items: center;
  gap: 0.25rem;
  min-height: 2rem;
  padding: 0.2rem 0.5rem;
  font: inherit;
  font-size: var(--font-xs);
  font-weight: 600;
  color: var(--text-muted);
  background: none;
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  cursor: pointer;
}

.export:hover {
  color: var(--text);
  border-color: var(--line);
}

.export svg {
  width: 14px;
  height: 14px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.6;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.canvas {
  height: var(--chart-h, 420px);
  margin-bottom: 0.5rem;
}

.note-hint {
  margin: 0 0 0.4rem;
  font-size: var(--font-xs);
  color: var(--text-muted);
}
</style>
