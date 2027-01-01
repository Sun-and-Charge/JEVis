<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { downloadOperationLog, loadOperationLog, type ControlPoint, type DeviceCommand } from '../../api/operation'
import { tsText } from '../../admin/objects'
import { saveBlob } from '../../iso/download'
import {
  COMMAND_STATUSES,
  defaultLogFilter,
  logFileName,
  logOf,
  logPeriodCheck,
  operationLogExportPath,
  operationLogQuery,
  sourceText,
  statusVariant,
  valueText,
  type LogFilter,
  type LogFormat,
} from '../../operation/operation'
import { useAuthStore } from '../../stores/auth'
import EmptyState from '../page/EmptyState.vue'
import ErrorState from '../page/ErrorState.vue'
import LoadingState from '../page/LoadingState.vue'
import StatusBadge from '../page/StatusBadge.vue'

/*
 * Tab "Steuerungsprotokoll" of "Steuerung" (tender point 14): every command of the readable control points of the site
 * (also of points in the recycle bin), newest first, filtered by point, period and status; 500 per page with "Mehr
 * laden" (keyset paging), CSV / Excel of the whole matching range.
 */

const props = defineProps<{ site: number | 'all'; points: readonly ControlPoint[]; point: number | null }>()
const emit = defineEmits<{ point: [id: number | null] }>()
const { t, te, locale } = useI18n()
const auth = useAuthStore()
const uid = 'op-log'

const filter = ref<LogFilter>({ ...defaultLogFilter(props.site), point: props.point })
watch(
  () => props.site,
  (s) => (filter.value = { ...filter.value, site: s, point: null }),
)
watch(
  () => props.point,
  (p) => {
    if (p !== filter.value.point) filter.value = { ...filter.value, point: p }
  },
)
const pointValue = computed({
  get: () => (filter.value.point == null ? '' : String(filter.value.point)),
  set: (v: string) => {
    const id = v ? Number(v) : null
    filter.value = { ...filter.value, point: id }
    emit('point', id)
  },
})

const entries = shallowRef<DeviceCommand[]>([])
const next = ref<number | null>(null)
const state = ref<'loading' | 'ready' | 'error'>('loading')
const more = ref(false)
const range = computed(() => logPeriodCheck(filter.value))
let seq = 0

async function load(append = false) {
  if (range.value !== 'ok') return
  const mine = ++seq
  if (append) more.value = true
  else state.value = 'loading'
  try {
    const answer = logOf(await loadOperationLog(auth.http, operationLogQuery(filter.value, locale.value, append ? next.value : null)))
    if (mine !== seq) return
    entries.value = append ? [...entries.value, ...answer.commands] : answer.commands
    next.value = answer.next
    state.value = 'ready'
  } catch {
    if (mine === seq) state.value = 'error'
  } finally {
    if (mine === seq) more.value = false
  }
}
onMounted(() => void load())
watch(
  () => JSON.stringify([filter.value, locale.value]),
  () => void load(),
)

const exporting = ref<LogFormat | null>(null)
const exportError = ref<string | null>(null)
async function doExport(format: LogFormat) {
  if (exporting.value || range.value !== 'ok') return
  exporting.value = format
  exportError.value = null
  try {
    const blob = await downloadOperationLog(auth.http, operationLogExportPath(filter.value, format, locale.value))
    saveBlob(blob, logFileName(format, t('operation.log.fileName')))
  } catch {
    exportError.value = t('operation.log.exportError')
  } finally {
    exporting.value = null
  }
}

function resetFilter() {
  filter.value = { ...defaultLogFilter(filter.value.site), point: null }
  emit('point', null)
}

const byId = computed(() => new Map(props.points.map((p) => [p.id, p])))
/* values with the labels / unit of the point when it is on the page, else as stored */
const show = (c: DeviceCommand, v: string | null) => {
  if (v == null || v === '') return '–'
  const p = byId.value.get(c.point)
  return p ? valueText(p, v, locale.value) : v
}
const ts = (v: string | null | undefined) => tsText(v, locale.value)
const statusLabel = (s: string) => (te('operation.status.' + s) ? t('operation.status.' + s) : s)
</script>

<template>
  <div class="op-log">
    <fieldset class="page-toolbar op-log-filters">
      <legend class="visually-hidden">{{ t('modules.filters') }}</legend>
      <div class="control">
        <label :for="uid + '-from'">{{ t('operation.log.from') }}</label>
        <input :id="uid + '-from'" v-model="filter.from" type="date" :max="filter.until || undefined" :aria-invalid="range !== 'ok'" />
      </div>
      <div class="control">
        <label :for="uid + '-until'">{{ t('operation.log.until') }}</label>
        <input :id="uid + '-until'" v-model="filter.until" type="date" :min="filter.from || undefined" :aria-invalid="range !== 'ok'" />
      </div>
      <div class="control">
        <label :for="uid + '-point'">{{ t('operation.log.col.point') }}</label>
        <select :id="uid + '-point'" v-model="pointValue">
          <option value="">{{ t('operation.log.allPoints') }}</option>
          <option v-for="p in points" :key="p.id" :value="String(p.id)">{{ p.name }}</option>
        </select>
      </div>
      <div class="control">
        <label :for="uid + '-status'">{{ t('operation.log.col.status') }}</label>
        <select :id="uid + '-status'" v-model="filter.status">
          <option value="">{{ t('operation.log.allStatuses') }}</option>
          <option v-for="s in COMMAND_STATUSES" :key="s" :value="s">{{ statusLabel(s) }}</option>
        </select>
      </div>
      <div class="control">
        <button type="button" class="btn btn-secondary" @click="resetFilter">{{ t('operation.log.reset') }}</button>
      </div>
      <div class="page-toolbar-end">
        <button type="button" class="btn btn-secondary" data-export="csv" :disabled="!!exporting || range !== 'ok'" @click="doExport('csv')">
          {{ exporting === 'csv' ? t('operation.log.exporting') : t('operation.log.csv') }}
        </button>
        <button type="button" class="btn btn-secondary" data-export="xlsx" :disabled="!!exporting || range !== 'ok'" @click="doExport('xlsx')">
          {{ exporting === 'xlsx' ? t('operation.log.exporting') : t('operation.log.xlsx') }}
        </button>
      </div>
      <p class="iso-field-error op-log-range" role="status">
        <template v-if="range !== 'ok'">{{ t('operation.log.period.' + range) }}</template>
      </p>
    </fieldset>
    <p v-if="exportError" class="alert alert-error" role="alert">{{ exportError }}</p>

    <LoadingState v-if="state === 'loading'" />
    <ErrorState v-else-if="state === 'error'" @retry="load()">{{ t('operation.log.loadError') }}</ErrorState>
    <EmptyState v-else-if="!entries.length" class="op-log-empty">{{ t('operation.log.empty') }}</EmptyState>
    <template v-else>
      <p class="table-count" role="status">{{ t('operation.log.count', { n: entries.length }, entries.length) }}</p>
      <div class="mod-table-wrap">
        <table class="mod-table op-log-table">
          <caption class="visually-hidden">{{ t('operation.tab.log') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('operation.log.col.time') }}</th>
              <th scope="col">{{ t('operation.log.col.point') }}</th>
              <th scope="col">{{ t('operation.log.col.user') }}</th>
              <th scope="col">{{ t('operation.log.col.source') }}</th>
              <th scope="col" class="num">{{ t('operation.log.col.change') }}</th>
              <th scope="col" class="num">{{ t('operation.log.col.readback') }}</th>
              <th scope="col">{{ t('operation.log.col.status') }}</th>
              <th scope="col">{{ t('operation.log.col.message') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="c in entries" :key="c.id" :data-id="c.id">
              <td class="nowrap">{{ ts(c.requestedAt) }}</td>
              <td>
                {{ c.pointName ?? c.point }}
                <span v-if="c.pointPath" class="op-card-path">{{ c.pointPath }}</span>
              </td>
              <td>{{ c.user || '–' }}</td>
              <td>{{ sourceText(c.source, t, te) }}</td>
              <td class="num nowrap">{{ show(c, c.oldValue) }} → {{ show(c, c.value) }}</td>
              <td class="num">{{ show(c, c.readbackValue) }}</td>
              <td><StatusBadge :variant="statusVariant(c.status)">{{ statusLabel(c.status) }}</StatusBadge></td>
              <td class="op-log-msg">
                {{ c.message || '' }}
                <span v-if="c.reason" class="op-log-reason">{{ t('operation.log.reason', { reason: c.reason }) }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="next != null" class="op-log-more">
        <button type="button" class="btn btn-secondary" data-more :disabled="more" @click="load(true)">{{ more ? t('operation.log.loading') : t('operation.log.more') }}</button>
      </div>
    </template>
  </div>
</template>
