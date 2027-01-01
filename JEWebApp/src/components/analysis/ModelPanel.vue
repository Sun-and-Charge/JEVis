<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import VChart from 'vue-echarts'
import { echartsLocale } from '../../analysis/echarts'
import { formatDateTime, formatNumber } from '../../analysis/format'
import { deviation, monthlyTable, type ModelInChart } from '../../analysis/modelRows'
import { readModel, refitModel, type RegressionModelInfo } from '../../api/regressionModels'
import { HttpError } from '../../api/http'
import { useBusy, writeErrorText } from '../../edit/edit'
import { serverMessages } from '../../iso/edit'
import { useAuthStore } from '../../stores/auth'

/*
 * Item 04 A: a chart shows a model row (or its target). The panel names the model and its quality, notes when data
 * in the model period changed ("Neu berechnen"), and shows deviation + CUSUM or the monthly table, computed from the
 * measured and the Erwartungswert row of the chart over the shown period.
 */

const props = defineProps<{ entry: ModelInChart; timeZone: string }>()
const emit = defineEmits<{ refitted: [model: RegressionModelInfo] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()

const detail = shallowRef<RegressionModelInfo | null>(null)
const model = computed(() => detail.value ?? props.entry.model)
const view = ref<'cusum' | 'table'>('cusum')
const error = ref<string | null>(null)
const message = ref<string | null>(null)

async function load() {
  try {
    detail.value = await readModel(auth.http, props.entry.model.calc, locale.value)
  } catch {
    detail.value = null
  }
}
onMounted(load)

const points = computed(() => (props.entry.measured && props.entry.expected ? deviation(props.entry.measured.samples, props.entry.expected.samples) : []))
const months = computed(() => monthlyTable(points.value, props.timeZone))
const unit = computed(() => props.entry.measured?.unit || props.entry.expected?.unit || '')
const num = (v: number | null, digits = 1) => (v === null ? '–' : formatNumber(v, locale.value, { min: digits, max: digits }))

const periodText = computed(() => {
  const p = model.value.period
  const dates = p.from && p.to ? `${p.from} – ${p.to}` : ''
  if (p.mode !== 'RELATIVE') return dates
  const n = p.months ?? p.weeks ?? p.days ?? 0
  const u = p.months ? 'months' : p.weeks ? 'weeks' : 'days'
  return t('analysis.model.relativeText', { n, unit: t('analysis.model.' + u), dates })
})
const moves = computed(() => {
  const c = model.value.current
  const p = model.value.period
  return model.value.period.mode === 'RELATIVE' && c !== null && (c.from !== p.from || c.to !== p.to)
})

const option = computed(() => ({
  animation: false,
  grid: { left: 56, right: 56, top: 28, bottom: 28 },
  /* numbers in the format of the language, as in the table (ECharts itself writes 6,000) */
  tooltip: { trigger: 'axis', valueFormatter: (v: unknown) => (typeof v === 'number' ? `${num(v)} ${unit.value}`.trim() : String(v ?? '')) },
  legend: { top: 0 },
  xAxis: { type: 'time' },
  yAxis: [
    { type: 'value', name: unit.value, splitLine: { lineStyle: { color: '#e6e8ec' } }, axisLabel: { formatter: (v: number) => num(v, 0) } },
    { type: 'value', name: 'CUSUM', splitLine: { show: false }, axisLabel: { formatter: (v: number) => num(v, 0) } },
  ],
  series: [
    { name: t('analysis.model.deviation'), type: 'bar', data: points.value.map((p) => [p.ts, p.delta]), itemStyle: { color: '#8a94a6' } },
    { name: 'CUSUM', type: 'line', yAxisIndex: 1, showSymbol: false, data: points.value.map((p) => [p.ts, p.cusum]), lineStyle: { width: 2 }, itemStyle: { color: '#1a2a45' } },
  ],
}))
const initOptions = computed(() => ({ locale: echartsLocale(locale.value) }))

async function refit() {
  error.value = null
  message.value = null
  await run(async () => {
    try {
      const done = await refitModel(auth.http, model.value.calc, model.value.version, locale.value)
      await load()
      message.value = t('analysis.model.refitted')
      emit('refitted', done)
    } catch (e) {
      if (e instanceof HttpError && e.status === 409) {
        await load()
        error.value = t('analysis.model.conflict')
        return
      }
      const messages = serverMessages(e)
      error.value = messages.length ? messages.join(' ') : writeErrorText(e, t)
    }
  })
}
</script>

<template>
  <section class="model-panel" :aria-label="t('analysis.model.panel', { name: model.name })">
    <header class="model-head">
      <strong>{{ t('analysis.model.title', { name: model.name }) }}</strong>
      <span class="model-facts">
        R² {{ num(model.rSquared, 3) }} · CV(RMSE) {{ model.cvRmse === null ? '–' : num(model.cvRmse * 100) + ' %' }} · n = {{ model.n }} ·
        {{ periodText }}
      </span>
      <span v-if="model.fittedAt" class="model-fitted">{{ t('analysis.model.fitted', { at: formatDateTime(Date.parse(model.fittedAt), locale), by: model.fittedBy ?? '' }) }}</span>
    </header>
    <p v-if="model.changed" class="alert model-changed" role="status">{{ t('analysis.model.changed') }}</p>
    <p v-if="moves" class="edit-hint model-moves">{{ t('analysis.model.moves', { from: model.current!.from, to: model.current!.to }) }}</p>
    <div v-if="model.canWrite && (model.changed || moves)" class="model-actions">
      <button type="button" class="btn btn-primary model-refit" :disabled="busy" @click="refit">
        {{ busy ? t('analysis.model.refitting') : t('analysis.model.refit') }}
      </button>
    </div>
    <p v-if="message" class="alert alert-ok" role="status">{{ message }}</p>
    <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>

    <p v-if="!entry.measured || !entry.expected" class="muted model-missing">{{ t('analysis.model.needsRows') }}</p>
    <template v-else>
      <div class="model-views" role="group" :aria-label="t('analysis.model.view')">
        <button type="button" class="seg" :class="{ active: view === 'cusum' }" :aria-pressed="view === 'cusum'" @click="view = 'cusum'">
          {{ t('analysis.model.viewCusum') }}
        </button>
        <button type="button" class="seg" :class="{ active: view === 'table' }" :aria-pressed="view === 'table'" @click="view = 'table'">
          {{ t('analysis.model.viewTable') }}
        </button>
      </div>
      <p v-if="!points.length" class="muted">{{ t('analysis.model.noPoints') }}</p>
      <div v-else-if="view === 'cusum'" class="model-chart">
        <VChart :theme="$chartTheme?.name" :option="option" :init-options="initOptions" autoresize />
      </div>
      <div v-else class="scroll">
        <table class="model-table">
          <caption class="visually-hidden">{{ t('analysis.model.tableCaption', { name: model.name }) }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('analysis.model.month') }}</th>
              <th scope="col">{{ t('analysis.model.measured') }}</th>
              <th scope="col">{{ t('analysis.model.expected') }}</th>
              <th scope="col">Δ</th>
              <th scope="col">Δ %</th>
              <th scope="col">CUSUM</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="m in months" :key="m.month">
              <th scope="row">{{ m.month }}</th>
              <td>{{ num(m.measured) }} {{ unit }}</td>
              <td>{{ num(m.expected) }} {{ unit }}</td>
              <td>{{ num(m.delta) }} {{ unit }}</td>
              <td>{{ m.deltaPercent === null ? '–' : num(m.deltaPercent * 100) + ' %' }}</td>
              <td>{{ num(m.cusum) }} {{ unit }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="edit-hint">{{ t('analysis.model.cusumHint') }}</p>
    </template>
  </section>
</template>

<style scoped>
.model-panel {
  margin: 0.5rem 0 0.75rem;
  padding: 0.6rem 0.75rem;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  font-size: var(--font-sm);
}

.model-head {
  display: flex;
  flex-wrap: wrap;
  gap: 0.25rem 1rem;
  align-items: baseline;
}

.model-facts,
.model-fitted {
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}

.model-changed {
  background: var(--accent-bg);
  border: 1px solid var(--accent-hover);
  color: var(--text);
}

.model-actions {
  margin: 0.4rem 0;
}

.model-views {
  display: inline-flex;
  margin: 0.5rem 0;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  overflow: hidden;
}

.seg {
  border: 0;
  background: transparent;
  padding: 0.3rem 0.7rem;
  font: inherit;
  cursor: pointer;
}

.seg.active {
  background: var(--brand);
  color: var(--on-brand);
}

.model-chart {
  height: 220px;
}

.scroll {
  overflow-x: auto;
}

.model-table {
  width: 100%;
  border-collapse: collapse;
  font-variant-numeric: tabular-nums;
}

.model-table th,
.model-table td {
  padding: 0.35rem 0.6rem;
  text-align: right;
  white-space: nowrap;
  border-bottom: 1px solid var(--line);
}

.model-table th[scope='row'] {
  text-align: left;
}

.model-table thead th {
  font-size: var(--font-xs);
  color: var(--text-muted);
  border-bottom-color: var(--text);
}
</style>
