<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, useId, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadDashboardHistory, loadPreviewData, type AnalysisData } from '../../api/analysis'
import { HttpError } from '../../api/http'
import type { DashboardRowConfig, WidgetConfig, WidgetData } from '../../api/dashboard'
import { formatDateTime, formatNumber } from '../../analysis/format'
import { buildChartViews } from '../../analysis/model'
import { chartOption } from '../../analysis/options'
import { browserTimeZone } from '../../analysis/settings'
import type { WidgetContext } from '../../dashboard/context'
import { rowFaults } from '../../dashboard/faults'
import { historyDefinition, historyRequest, historySpan, notCalculated, historyRows, rowAnalysisConfig, rowAnalysisRoute } from '../../dashboard/history'
import { parseTime, widgetDecimals } from '../../dashboard/values'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'
import WidgetChart from './WidgetChart.vue'

/*
 * Tender point 06: history of a value widget. With several rows the rows are listed first; a row shows its last
 * value, its faults and its curve over the widget interval (unsaved-analysis preview), "In Analyse öffnen" opens it
 * as an unsaved analysis.
 */
const props = defineProps<{ widget: WidgetConfig; data: WidgetData | undefined; ctx: WidgetContext }>()
const emit = defineEmits<{ close: [] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const uid = useId()

const rows = computed(() => historyRows(props.widget))
const chosen = ref<DashboardRowConfig | null>(rows.value.length === 1 ? rows.value[0] : null)
const answer = shallowRef<AnalysisData | null>(null)
const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
let controller: AbortController | null = null

const rowName = (r: DashboardRowConfig) => r.name || t('dashboard.history.row', { id: r.objectId })
const title = computed(() => props.widget.title?.trim() || (chosen.value ? rowName(chosen.value) : t('dashboard.history.title')))

const span = computed(() =>
  historySpan(parseTime(props.data?.from ?? props.ctx.data?.from), parseTime(props.data?.to ?? props.ctx.data?.to), props.ctx.now ?? Date.now()),
)

/* R12: the curve shows the marks of estimated values only when the widget does ("showEstimated") */
const config = computed(() => (chosen.value ? rowAnalysisConfig({ ...chosen.value, showEstimated: props.widget.showEstimated === true }, rowName(chosen.value)) : null))

async function load() {
  controller?.abort()
  answer.value = null
  if (!config.value) {
    state.value = 'idle'
    return
  }
  const c = typeof AbortController !== 'undefined' ? new AbortController() : null
  controller = c
  state.value = 'loading'
  try {
    const request = historyRequest(span.value.from, span.value.to, browserTimeZone(), locale.value)
    let result: AnalysisData
    const row = chosen.value
    try {
      /* the saved dashboard: the server reads the stored row (a calculation row keeps its calculation); while
         editing (unsaved rows) the row is shown as an unsaved analysis */
      result =
        !props.ctx.editing && props.ctx.dashboardId > 0 && row?.key
          ? await loadDashboardHistory(auth.http, props.ctx.dashboardId, props.widget.uuid, row.key, request, c?.signal)
          : await loadPreviewData(auth.http, historyDefinition(config.value), request, c?.signal)
    } catch (e) {
      if (!(e instanceof HttpError && e.status === 400 && notCalculated(e.body))) throw e
      result = await loadPreviewData(auth.http, historyDefinition(config.value, true), request, c?.signal)
    }
    if (controller !== c) return
    answer.value = result
    state.value = 'ready'
  } catch {
    if (controller !== c) return
    state.value = 'error'
  }
}
watch(config, load, { immediate: true })
onBeforeUnmount(() => controller?.abort())

const rowData = computed(() => (chosen.value ? (props.data?.rows ?? []).find((r) => r.key === chosen.value!.key) ?? null : null))
const lastValue = computed(() => {
  const d = rowData.value
  if (!d || !chosen.value) return null
  if (typeof d.value === 'number') {
    const unit = d.unit ? ' ' + d.unit : ''
    return formatNumber(d.value, locale.value, widgetDecimals(props.widget, chosen.value)) + unit
  }
  return d.text ?? null
})
const lastTime = computed(() => {
  const ms = parseTime(rowData.value?.lastTimestamp)
  return ms == null ? null : formatDateTime(ms, locale.value)
})
const faults = computed(() => (chosen.value ? rowFaults(props.data, chosen.value.key) : []))
const faultSince = (since: string | null | undefined) => {
  const ms = parseTime(since ?? null)
  return ms == null ? '' : formatDateTime(ms, locale.value)
}

const option = computed(() => {
  if (!config.value || !answer.value) return null
  const view = buildChartViews(config.value, answer.value, t('analysis.state.noAccess'))[0]
  return view ? chartOption(view, props.ctx.chart, span.value.from, span.value.to) : null
})
/* a calculation row (e.g. an EnPI on an anchor row) cannot be opened as an unsaved analysis of its object */
const target = computed(() => (chosen.value && !chosen.value.calculation ? rowAnalysisRoute(chosen.value, span.value.from, span.value.to) : null))
const kindKey = (k: string) => (['ALARM', 'OVERDUE', 'LIMITS'].includes(k) ? k : 'LIMITS')
</script>

<template>
  <EditDialog :title="title" wide @close="emit('close')">
    <div class="hist">
      <template v-if="!chosen">
        <p :id="uid + '-pick'">{{ t('dashboard.history.chooseRow') }}</p>
        <ul class="hist-rows" :aria-labelledby="uid + '-pick'">
          <li v-for="r in rows" :key="r.key">
            <button type="button" class="hist-row" @click="chosen = r">
              <span>{{ rowName(r) }}</span>
              <span v-if="rowFaults(data, r.key).length" class="hist-row-faults">{{ rowFaults(data, r.key).map((f) => t('dashboard.faults.kinds.' + kindKey(f.kind))).join(', ') }}</span>
            </button>
          </li>
        </ul>
      </template>
      <template v-else>
        <button v-if="rows.length > 1" type="button" class="btn-link hist-back" @click="chosen = null">← {{ t('dashboard.history.allRows') }}</button>
        <p v-if="rows.length > 1 || widget.title" class="hist-name">{{ rowName(chosen) }}</p>
        <dl class="hist-last">
          <dt>{{ t('dashboard.history.last') }}</dt>
          <dd>
            <strong>{{ lastValue ?? '–' }}</strong>
            <span v-if="lastTime" class="muted"> · {{ lastTime }}</span>
          </dd>
        </dl>
        <ul v-if="faults.length" class="hist-faults" :aria-label="t('dashboard.history.faults')">
          <li v-for="f in faults" :key="f.kind" :class="'hf-' + kindKey(f.kind).toLowerCase()">
            <strong>{{ t('dashboard.faults.kinds.' + kindKey(f.kind)) }}</strong>
            <span v-if="f.since"> · {{ t('dashboard.history.since', { time: faultSince(f.since) }) }}</span>
            <span v-if="f.text"> · {{ f.text }}</span>
          </li>
        </ul>
        <div class="hist-chart" :aria-busy="state === 'loading' ? 'true' : undefined">
          <p v-if="state === 'loading'" class="muted" role="status">{{ t('dashboard.history.loading') }}</p>
          <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
            {{ t('dashboard.history.error') }}
            <button type="button" class="btn-link" @click="load">{{ t('analysis.retry') }}</button>
          </p>
          <WidgetChart v-else :option="option" :locale="ctx.locale" :label="t('dashboard.history.chart', { name: rowName(chosen) })" />
        </div>
      </template>
    </div>
    <template #footer>
      <RouterLink v-if="target" :to="target" class="btn btn-secondary" @click="emit('close')">{{ t('dashboard.history.openAnalysis') }}</RouterLink>
      <button type="button" class="btn btn-primary" @click="emit('close')">{{ t('edit.close') }}</button>
    </template>
  </EditDialog>
</template>

<style scoped>
.hist {
  display: flex;
  flex-direction: column;
  gap: 0.6rem;
  width: min(40rem, 80vw);
  max-width: 100%;
  box-sizing: border-box;
}

.hist-chart .alert {
  box-sizing: border-box;
  max-width: 100%;
  margin: 0;
}

.hist-rows {
  margin: 0;
  padding: 0;
  list-style: none;
}

.hist-row {
  display: flex;
  justify-content: space-between;
  gap: 1rem;
  width: 100%;
  padding: 0.5rem 0.4rem;
  font: inherit;
  text-align: left;
  background: none;
  border: none;
  border-bottom: 1px solid var(--line);
  cursor: pointer;
}

.hist-row:hover,
.hist-row:focus-visible {
  background: var(--surface);
}

.hist-row-faults {
  color: var(--error);
  font-size: 0.85em;
}

.hist-back {
  align-self: flex-start;
}

.hist-name {
  margin: 0;
  font-weight: 600;
}

.hist-last {
  display: flex;
  gap: 0.5rem;
  margin: 0;
}

.hist-last dt::after {
  content: ':';
}

.hist-last dd {
  margin: 0;
}

.hist-faults {
  margin: 0;
  padding: 0;
  list-style: none;
}

.hist-faults li {
  padding: 0.25rem 0.5rem;
  border-left: 4px solid var(--warn);
}

.hist-faults .hf-alarm {
  border-color: var(--error);
}

.hist-faults .hf-overdue {
  border-color: var(--warn);
}

.hist-chart {
  height: min(50vh, 360px);
  min-height: 220px;
}
</style>
