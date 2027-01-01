<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import type { WidgetConfig, WidgetData } from '../../api/dashboard'
import { writeWidgetValue, type WidgetValue } from '../../api/dashboardEdit'
import { formatNumber } from '../../analysis/format'
import { browserTimeZone } from '../../analysis/settings'
import type { WidgetContext } from '../../dashboard/context'
import { num, widgetDecimals, widgetRows } from '../../dashboard/values'
import { writeErrorText } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import { canSend, currentValue, valueText, widgetCommandValue } from '../../operation/operation'
import { useCommand } from '../../operation/useCommand'
import CommandState from '../operation/CommandState.vue'
import OperationDialog from '../operation/OperationDialog.vue'
import InputValueDialog from './InputValueDialog.vue'
import '../../styles/operation.css'

/*
 * Value Editor, Toggle Switch, Slider and PlusMinus: the current value. With `canEnter` (E4) they can be used as in
 * the Control Center and write via POST /web/dashboards/{id}/widgets/{uuid}/value (the Value Editor opens the manual
 * entry); without, and while the dashboard is edited, they are read-only.
 * Tender point 14 "Auf Anlage schreiben" (widget key `controlPoint`): the widget shows the control point's value
 * (read back, else setpoint), takes min/max/step and the labels from the point and sends a command (source
 * `web-widget`, with the confirmation of the point) instead of storing a sample; the state is shown below.
 */
const props = defineProps<{ widget: WidgetConfig; data: WidgetData | undefined; ctx: WidgetContext }>()
const emit = defineEmits<{ written: [data: WidgetData] }>()
const { t } = useI18n()
const auth = useAuthStore()

/* ---- tender point 14: control point ---- */
const pointId = computed(() => props.ctx.operation?.byWidget.get(String(props.widget.uuid)) ?? null)
/** undefined: no control point set; null: set but not readable (or not loaded yet) */
const point = computed(() => (pointId.value == null ? undefined : (props.ctx.operation?.points.get(pointId.value) ?? null)))
const device = computed(() => pointId.value != null)
const cmd = useCommand({ http: auth.http, t, locale: () => props.ctx.locale, onFinal: () => props.ctx.operation?.reload() })
const pointValue = computed(() => (point.value ? currentValue(point.value) : null))
const pointUsable = computed(() => !!point.value && canSend(point.value) && !props.ctx.editing && !cmd.open.value && !cmd.sending.value)
const asking = ref<{ value: number | boolean | null } | null>(null)
watch(
  () => point.value?.openCommand?.id,
  () => cmd.watchOpen(point.value?.openCommand),
  { immediate: true },
)

function request(value: number | boolean | null) {
  const p = point.value
  if (!p || !pointUsable.value) return
  /* Value Editor (no value yet) always asks; the others only when the point wants a confirmation */
  if (value == null || p.confirm) {
    asking.value = { value }
    return
  }
  void cmd.send(p, { value, source: 'web-widget' })
}
function confirmed(e: { value: number | boolean; reason: string }) {
  const p = point.value
  asking.value = null
  if (p) void cmd.send(p, { value: e.value, source: 'web-widget', ...(e.reason ? { reason: e.reason } : {}) })
}
function deviceAction(action: { toggle?: true; direction?: 1 | -1; value?: number }) {
  if (!point.value) return
  const v = widgetCommandValue(props.widget.type, point.value, { ...action, increment: num(props.widget.config?.increment, 0) })
  if (v != null) request(v)
}

const row = computed(() => widgetRows(props.widget, props.data)[0])
const value = computed(() => row.value?.value ?? (row.value?.text != null && row.value.text.trim() !== '' && !Number.isNaN(Number(row.value.text)) ? Number(row.value.text) : null))
const text = computed(() => {
  if (device.value) {
    if (!point.value) return props.ctx.operation?.loaded === false ? '…' : t('dashboard.input.pointUnavailable')
    return valueText(point.value, pointValue.value, props.ctx.locale)
  }
  if (row.value?.state === 'NO_PERMISSION') return t('analysis.state.noPermission')
  if (value.value != null) return formatNumber(value.value, props.ctx.locale, widgetDecimals(props.widget, row.value?.config)) + (row.value?.unit ? ' ' + row.value.unit : '')
  return row.value?.text ?? '–'
})
const on = computed(() => {
  if (device.value) return pointValue.value === true
  if (value.value != null) return value.value !== 0
  return /^(true|on|1)$/i.test(row.value?.text ?? '')
})
const min = computed(() => point.value?.min ?? num(props.widget.config?.minimum, 0))
const max = computed(() => point.value?.max ?? num(props.widget.config?.maximum, 100))
const step = computed(() => {
  if (point.value?.step && point.value.step > 0) return point.value.step
  const d = Math.max(0, Math.min(6, Math.round(num(props.widget.decimals, 0))))
  return d ? Math.pow(10, -d) : 1
})

/** usable: write right, a row, not in edit mode; with a control point: execute right, point available, no open command */
const usable = computed(() =>
  device.value ? pointUsable.value : props.widget.canEnter === true && !props.ctx.editing && !!props.widget.rows?.length && row.value?.state !== 'NO_PERMISSION',
)
const name = computed(() => props.widget.title || props.widget.type)
const label = computed(() => (usable.value ? `${name.value}: ${text.value}` : `${name.value}: ${text.value} (${t('dashboard.readOnly')})`))

const busy = ref(false)
const error = ref<string | null>(null)
const sliderStart = () => (device.value ? (typeof pointValue.value === 'number' ? pointValue.value : min.value) : (value.value ?? min.value))
const slider = ref<number>(sliderStart())
watch([value, pointValue], () => {
  if (!busy.value && !cmd.open.value) slider.value = sliderStart()
})

async function write(body: WidgetValue): Promise<void> {
  if (!usable.value || busy.value) return
  busy.value = true
  error.value = null
  try {
    const key = props.widget.rows[0]?.key
    const answer = await writeWidgetValue(auth.http, props.ctx.dashboardId, String(props.widget.uuid), { ...body, ...(key ? { rowKey: key } : {}), timeZone: browserTimeZone() }, props.ctx.locale)
    if (answer && typeof answer === 'object') emit('written', answer)
  } catch (e) {
    error.value = writeErrorText(e, t)
    slider.value = value.value ?? min.value
  } finally {
    busy.value = false
  }
}

function toggle() {
  if (device.value) return deviceAction({ toggle: true })
  void write({ value: !on.value })
}
function onSlide(e: Event) {
  const n = Number((e.target as HTMLInputElement).value)
  if (Number.isFinite(n)) {
    slider.value = n
    if (device.value) return deviceAction({ value: n })
    void write({ value: n })
  }
}
function plusMinus(direction: 1 | -1) {
  if (device.value) return deviceAction({ direction })
  void write({ value: direction > 0 ? 'plus' : 'minus' })
}

/* Value Editor: manual entry dialog (with a control point: the command dialog) */
const entry = ref(false)
function openEntry() {
  if (device.value) return request(null)
  entry.value = true
}
function entrySaved(answer: WidgetData) {
  entry.value = false
  emit('written', answer)
}
</script>

<template>
  <div class="input" :class="{ usable, busy: busy || cmd.open.value || cmd.sending.value }" :title="usable ? widget.tooltip || undefined : t('dashboard.readOnly')" :aria-busy="busy ? 'true' : undefined">
    <template v-if="widget.type === 'Toggle Switch'">
      <button v-if="usable" type="button" role="switch" class="switch-btn" :aria-checked="on" :aria-label="label" :disabled="busy" @click="toggle">
        <span class="track" :class="{ on }" aria-hidden="true"><span class="thumb" /></span>
      </button>
      <label v-else class="switch">
        <input type="checkbox" role="switch" :checked="on" disabled :aria-label="label" />
        <span class="track" aria-hidden="true"><span class="thumb" /></span>
      </label>
    </template>
    <template v-else-if="widget.type === 'Slider'">
      <input v-if="usable" type="range" :min="min" :max="max" :step="step" :value="slider" :disabled="busy" :aria-label="label" @change="onSlide" />
      <input v-else type="range" :min="min" :max="max" :value="device ? slider : (value ?? min)" disabled :aria-label="label" />
      <output>{{ text }}</output>
    </template>
    <div v-else-if="widget.type === 'PlusMinus'" class="plusminus">
      <template v-if="usable">
        <button type="button" class="pm-minus" :disabled="busy" :aria-label="t('dashboard.input.minus', { name })" @click="plusMinus(-1)">−</button>
        <output aria-live="polite">{{ text }}</output>
        <button type="button" class="pm-plus" :disabled="busy" :aria-label="t('dashboard.input.plus', { name })" @click="plusMinus(1)">+</button>
      </template>
      <template v-else>
        <button type="button" disabled aria-hidden="true" tabindex="-1">−</button>
        <output :aria-label="label">{{ text }}</output>
        <button type="button" disabled aria-hidden="true" tabindex="-1">+</button>
      </template>
    </div>
    <button v-else-if="usable" type="button" class="field field-btn" :aria-label="t('dashboard.input.enter', { name, value: text })" @click="openEntry">{{ text }}</button>
    <input v-else type="text" class="field" :value="text" readonly disabled :aria-label="label" />
    <p v-if="error" class="err" role="alert">{{ error }}</p>
    <div v-if="device && point && (cmd.command.value || cmd.error.value)" class="op-widget-state">
      <CommandState :point="point" :command="cmd.command.value" :error="cmd.error.value" :cancelling="cmd.cancelling.value" compact @cancel="cmd.cancel()" />
    </div>
    <OperationDialog
      v-if="asking && point"
      :point="point"
      :value="asking.value"
      :old="pointValue"
      :busy="cmd.sending.value"
      @cancel="asking = null"
      @confirm="confirmed"
    />
    <InputValueDialog
      v-if="entry"
      :dashboard-id="ctx.dashboardId"
      :widget="widget"
      :current="value"
      :unit="row?.unit ?? null"
      @close="entry = false"
      @saved="entrySaved"
    />
  </div>
</template>

<style scoped>
.input {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0.5em;
  width: 100%;
  height: 100%;
  padding: 0.25em 0.5em;
  font-variant-numeric: tabular-nums;
}

.input.busy {
  opacity: 0.7;
}

.field {
  width: 100%;
  font: inherit;
  color: inherit;
  padding: 0.2em 0.4em;
  border: 1px solid rgba(127, 127, 127, 0.4);
  border-radius: 4px;
  background: rgba(127, 127, 127, 0.08);
  text-align: right;
}

.field-btn {
  cursor: pointer;
  background: rgba(255, 255, 255, 0.6);
}

.field-btn:hover,
.field-btn:focus-visible {
  border-color: #1a2a45;
}

input[type='range'] {
  flex: 1;
  min-width: 0;
}

.usable input[type='range'] {
  accent-color: #1a2a45;
  cursor: pointer;
}

.plusminus {
  display: flex;
  align-items: center;
  gap: 0.5em;
}

.plusminus button {
  width: 1.8em;
  height: 1.8em;
  font: inherit;
  border: 1px solid rgba(127, 127, 127, 0.4);
  border-radius: 4px;
  background: rgba(127, 127, 127, 0.08);
  color: inherit;
  opacity: 0.5;
}

.usable .plusminus button {
  opacity: 1;
  cursor: pointer;
  background: #fff;
  color: #1a2a45;
  font-weight: 700;
}

.usable .plusminus button:hover:not(:disabled) {
  background: #ffde00;
}

.switch,
.switch-btn {
  position: relative;
  margin: 0;
}

.switch-btn {
  padding: 0;
  border: none;
  background: none;
  cursor: pointer;
  border-radius: 0.7em;
}

.switch-btn:focus-visible {
  outline: 2px solid #254174;
  outline-offset: 2px;
}

.switch input {
  position: absolute;
  opacity: 0;
  width: 1px;
  height: 1px;
}

.track {
  display: block;
  width: 2.6em;
  height: 1.4em;
  border-radius: 0.7em;
  background: #b9c0cc;
  position: relative;
  opacity: 0.8;
}

.switch-btn .track {
  opacity: 1;
}

.switch input:checked + .track,
.track.on {
  background: #2e7d32;
}

.thumb {
  position: absolute;
  top: 0.15em;
  left: 0.15em;
  width: 1.1em;
  height: 1.1em;
  border-radius: 50%;
  background: #fff;
  transition: left 0.15s;
}

.switch input:checked + .track .thumb,
.track.on .thumb {
  left: 1.35em;
}

.op-widget-state {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
}

.err {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  margin: 0;
  padding: 0.1em 0.3em;
  font-size: 0.7rem;
  line-height: 1.2;
  color: #fff;
  background: #b3261e;
}
</style>
