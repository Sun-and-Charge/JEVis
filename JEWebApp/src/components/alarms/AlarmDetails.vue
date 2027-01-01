<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import VChart from 'vue-echarts'
import { alarmDomId, alarmOperator, alarmTime, canConfirmLine, configurationText, formatAlarmNumber, isLineChecked, ownChecked, parseTime, valueWithUnit } from '../../alarms/alarms'
import { echartsLocale } from '../../analysis/echarts'
import { bandDayLookup, bandHint, bandPoints, bandTemperatureNote, type ExpectedBandState } from '../../analysis/expected'
import { browserTimeZone } from '../../analysis/settings'
import { loadRowExpectedBand } from '../../api/analysis'
import { formatDateTime } from '../../analysis/format'
import type { Alarm, AlarmConfiguration } from '../../api/alarms'
import { HttpError } from '../../api/http'
import { loadRowSamples, type RowSamples } from '../../api/notes'
import { noteChartOption, noteWindow, numericRowSamples } from '../../notes/chart'
import { useAuthStore } from '../../stores/auth'
import StatusBadge from '../page/StatusBadge.vue'
import '../../styles/edit.css'

/*
 * Detail panel of an alarm: all logged fields, and the curve of the alarm's data row from one day before to one day
 * after the alarm with the alarm time marked and the limit (Soll-Wert) as dashed line. Unreadable rows get no chart.
 * Alarms of a learned pattern rule ("Erwartungswert") also show the row's expected band for that period.
 * "Gemeldet von" lists the configurations that reported the alarm with their acknowledgement of it.
 */

const props = defineProps<{ alarm: Alarm; busy?: boolean }>()
/* E1: acknowledge / withdraw the acknowledgement of this alarm (the view sends it); E7: open the row's alarm settings */
const emit = defineEmits<{ confirm: [checked: boolean]; settings: [] }>()
const canConfirm = computed(() => canConfirmLine(props.alarm))
/** the button withdraws when the user's configurations acknowledged the alarm */
const undo = computed(() => ownChecked(props.alarm))
const { t, locale } = useI18n()
const auth = useAuthStore()

type ChartState = 'noRow' | 'noAccess' | 'loading' | 'ready' | 'notFound' | 'error'

const result = shallowRef<RowSamples | null>(null)
/** expected band (PATTERN / PATTERN_DAY alarms only) */
const band = shallowRef<ExpectedBandState | null>(null)
const isPattern = computed(() => props.alarm.type === 'PATTERN' || props.alarm.type === 'PATTERN_DAY')
const state = ref<ChartState>('loading')
let seq = 0

const ts = computed(() => alarmTime(props.alarm))
const readable = computed(() => !!props.alarm.row?.readable && ts.value != null)

async function load() {
  const current = ++seq
  result.value = null
  band.value = null
  if (!props.alarm.row) {
    state.value = 'noRow'
    return
  }
  if (!readable.value || ts.value == null) {
    state.value = 'noAccess'
    return
  }
  state.value = 'loading'
  const { from, to } = noteWindow(ts.value)
  if (isPattern.value) void loadBand(current, props.alarm.row.id, from, to)
  try {
    const answer = await loadRowSamples(auth.http, props.alarm.row.id, from, to)
    if (current !== seq) return
    result.value = answer
    state.value = 'ready'
  } catch (e) {
    if (current !== seq) return
    state.value = e instanceof HttpError && (e.status === 404 || e.status === 403) ? 'notFound' : 'error'
  }
}

async function loadBand(current: number, rowId: number, from: number, to: number) {
  band.value = { state: 'loading' }
  try {
    const answer = await loadRowExpectedBand(auth.http, rowId, from, to, browserTimeZone())
    if (current === seq) band.value = { state: 'ready', band: answer }
  } catch {
    if (current === seq) band.value = { state: 'error' }
  }
}

onMounted(load)
watch(() => props.alarm.id, load)

const unit = computed(() => result.value?.unit || props.alarm.unit || null)
const samples = computed(() => numericRowSamples(result.value?.samples))
const hasText = computed(() => (result.value?.samples ?? []).some((s) => typeof s?.[1] === 'string'))
const rowLabel = computed(() => props.alarm.row?.name || '')
const option = computed(() =>
  ts.value != null && samples.value.length
    ? noteChartOption(samples.value, ts.value, rowLabel.value, unit.value, {
        locale: locale.value,
        noteLabel: t('alarms.alarm'),
        limit: props.alarm.shouldBeValue != null ? { value: props.alarm.shouldBeValue, label: t('alarms.detail.limit') } : null,
        band:
          band.value?.state === 'ready'
            ? {
                points: bandPoints(band.value.band),
                label: t('analysis.band.expected'),
                day: bandDayLookup(band.value.band, locale.value, t, browserTimeZone()),
              }
            : null,
      })
    : null,
)
const bandText = computed(() => {
  const hint = bandHint(band.value ?? undefined)
  if (hint) return t(hint === 'learning' ? 'analysis.band.learning' : 'analysis.band.error', { name: rowLabel.value })
  return bandTemperatureNote(band.value, rowLabel.value, locale.value, t)
})
const initOptions = computed(() => ({ locale: echartsLocale(locale.value) }))

const fmtTime = (text: string | null | undefined) => {
  const ms = parseTime(text)
  return ms == null ? text || t('modules.none') : formatDateTime(ms, locale.value)
}
const num = (v: number | null) => valueWithUnit(v, props.alarm.unit, locale.value) || t('modules.none')
const checked = computed(() => isLineChecked(props.alarm))
const id = (suffix: string) => alarmDomId(props.alarm, suffix)

/** "Quittiert von admin am 10.11.2026, 23:50" / "Quittiert am …" / "Offen" */
function configState(c: AlarmConfiguration): string {
  if (!c.checked) return t('alarmEdit.open')
  const ms = parseTime(c.checkedAt)
  const date = ms == null ? c.checkedAt || '' : formatDateTime(ms, locale.value)
  if (c.checkedBy) return t('alarmEdit.checkedByAt', { name: c.checkedBy, date })
  return date ? t('alarmEdit.checkedAt', { date }) : t('alarms.state.checked')
}
const buttonLabel = computed(() =>
  t(undo.value ? 'alarmEdit.unconfirmLabel' : 'alarmEdit.confirmLabel', {
    date: fmtTime(props.alarm.timestamp),
    name: (props.alarm.row?.readable ? props.alarm.row.name : '') || configurationText(props.alarm),
  }),
)
</script>

<template>
  <div class="iso-sections note-details alarm-details">
    <section class="iso-section" :aria-labelledby="id('general')">
      <h3 :id="id('general')">{{ configurationText(alarm) || t('alarms.alarm') }}</h3>
      <dl class="mod-dl">
        <dt>{{ t('alarms.col.date') }}</dt>
        <dd>{{ fmtTime(alarm.timestamp) }}</dd>
        <dt>{{ t('alarms.col.logged') }}</dt>
        <dd>{{ fmtTime(alarm.logged) }}</dd>
        <dt>{{ t('alarms.col.row') }}</dt>
        <dd :class="{ muted: alarm.row && !alarm.row.readable }">
          {{ alarm.row ? (alarm.row.readable ? alarm.row.name || '#' + alarm.row.id : t('alarms.noAccess')) : t('modules.none') }}
        </dd>
        <template v-if="alarm.row?.readable && alarm.row.path">
          <dt>{{ t('alarms.col.path') }}</dt>
          <dd>{{ alarm.row.path }}</dd>
        </template>
        <template v-if="alarm.attribute">
          <dt>{{ t('alarms.col.attribute') }}</dt>
          <dd>{{ alarm.attribute }}</dd>
        </template>
        <dt>{{ t('alarms.col.site') }}</dt>
        <dd>{{ alarm.site?.name || t('modules.none') }}</dd>
        <dt>{{ t('alarms.col.isValue') }}</dt>
        <dd>{{ num(alarm.isValue) }}</dd>
        <dt>{{ t('alarms.col.operator') }}</dt>
        <dd>{{ alarmOperator(alarm.operator) || t('modules.none') }}</dd>
        <dt>{{ t('alarms.col.shouldBeValue') }}</dt>
        <dd>{{ num(alarm.shouldBeValue) }}</dd>
        <dt>{{ t('alarms.col.tolerance') }}</dt>
        <dd>{{ formatAlarmNumber(alarm.tolerance, locale) || t('modules.none') }}</dd>
        <dt>{{ t('alarms.col.type') }}</dt>
        <dd>{{ alarm.typeName || alarm.type || t('modules.none') }}</dd>
        <dt>{{ t('alarms.col.alarm') }}</dt>
        <dd>{{ alarm.logValueName || t('modules.none') }}</dd>
        <dt>{{ t('alarms.col.status') }}</dt>
        <dd>
          <StatusBadge class="alarm-state" :variant="checked ? 'ok' : 'error'">{{ t(checked ? 'alarms.state.checked' : 'alarms.state.open') }}</StatusBadge>
        </dd>
        <dt>{{ t('alarmEdit.reportedBy') }}</dt>
        <dd>
          <ul class="alarm-configs">
            <li v-for="c in alarm.configurations" :key="c.id" class="alarm-config" :class="c.checked ? 'is-checked' : 'is-open'">
              <span class="alarm-config-name">{{ c.name }}</span>:
              <span class="alarm-config-state">{{ configState(c) }}</span>
              <span v-if="canConfirm && !c.canConfirm" class="muted alarm-config-noright"> ({{ t('alarmEdit.noRight') }})</span>
            </li>
          </ul>
        </dd>
      </dl>
      <div v-if="canConfirm || alarm.row?.readable" class="edit-actions">
        <button
          v-if="canConfirm"
          type="button"
          class="btn btn-secondary btn-sm alarm-confirm-detail"
          :disabled="busy"
          :aria-label="buttonLabel"
          @click="emit('confirm', !undo)"
        >
          {{ t(undo ? 'alarmEdit.unconfirm' : 'alarmEdit.confirm') }}
        </button>
        <button
          v-if="alarm.row?.readable"
          type="button"
          class="btn btn-secondary btn-sm alarm-row-settings"
          :aria-label="t('alarmSettings.rowSettingsLabel', { name: alarm.row.name || '#' + alarm.row.id })"
          @click="emit('settings')"
        >
          {{ t('alarmSettings.rowSettingsAlarm') }}
        </button>
      </div>
    </section>

    <section class="iso-section note-chart-section" :aria-labelledby="id('chart')">
      <h3 :id="id('chart')">{{ t('alarms.detail.chart') }}<span v-if="unit" class="muted"> [{{ unit }}]</span></h3>
      <p v-if="state === 'noRow'" class="muted">{{ t('alarms.detail.noRow') }}</p>
      <p v-else-if="state === 'noAccess'" class="muted">{{ t('alarms.detail.noAccess') }}</p>
      <p v-else-if="state === 'loading'" class="muted" role="status">{{ t('alarms.detail.loading') }}</p>
      <p v-else-if="state === 'notFound'" class="muted">{{ t('alarms.detail.notFound') }}</p>
      <div v-else-if="state === 'error'" class="alert alert-error" role="alert">
        {{ t('alarms.detail.error') }}
        <button type="button" class="btn-link retry" @click="load">{{ t('modules.retry') }}</button>
      </div>
      <template v-else>
        <p v-if="!option" class="muted">{{ hasText ? t('alarms.detail.noNumbers') : t('alarms.detail.noData') }}</p>
        <div v-else class="note-chart" role="img" :aria-label="t('alarms.detail.chartLabel', { name: rowLabel })">
          <VChart :theme="$chartTheme?.name" :option="option" :init-options="initOptions" :update-options="{ notMerge: true }" autoresize />
        </div>
        <p v-if="result?.truncated" class="muted note-small">{{ t('alarms.detail.truncated') }}</p>
        <p v-if="bandText" class="muted note-small alarm-band-hint" role="status">{{ bandText }}</p>
      </template>
    </section>
  </div>
</template>

<style scoped>
.retry {
  margin-left: 0.5rem;
}
.alarm-configs {
  margin: 0;
  padding: 0;
  list-style: none;
}
.alarm-config + .alarm-config {
  margin-top: 0.25rem;
}
</style>
