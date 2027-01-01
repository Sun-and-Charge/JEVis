<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ControlPoint, DeviceCommand } from '../../api/operation'
import { tsText } from '../../admin/objects'
import {
  canSend,
  currentValue,
  limitsText,
  parseNumberInput,
  setpointValue,
  statusVariant,
  stepValue,
  valueProblem,
  valueProblemText,
  valueText,
} from '../../operation/operation'
import { useCommand } from '../../operation/useCommand'
import { useAuthStore } from '../../stores/auth'
import CommandState from './CommandState.vue'
import OperationDialog from './OperationDialog.vue'
import ReleaseDialog from './ReleaseDialog.vue'
import StatusBadge from '../page/StatusBadge.vue'

/*
 * One control point on "Steuerung" (tender point 14): Ist (read back; "nicht sichtbar" without read right on that
 * row), Soll (latest setpoint), unit, last action; NUMBER with ± step buttons and "Setzen", BOOLEAN as a switch with
 * the point's labels. With "Bestätigen" set on the point a dialog asks first (old → new value, optional reason).
 * Without the execute right, or while the point is disabled / its JENotifier unreachable, it is read-only.
 * "Freigeben" (Sys Admins, site managers, Steuerung ≥ Bearbeiten: `canRelease`) releases "Steuern" on this point for
 * single users.
 */

const props = defineProps<{ point: ControlPoint; available: boolean; highlighted?: boolean }>()
const emit = defineEmits<{ changed: [command: DeviceCommand]; log: [id: number] }>()
const { t, te, locale } = useI18n()
const auth = useAuthStore()
const uid = `op-card-${props.point.id}`

const cmd = useCommand({ http: auth.http, t, locale: () => locale.value, onFinal: (c) => emit('changed', c) })
onMounted(() => cmd.watchOpen(props.point.openCommand))
watch(
  () => props.point.openCommand?.id,
  () => cmd.watchOpen(props.point.openCommand),
)

const show = (v: unknown) => valueText(props.point, v, locale.value)
const soll = computed(() => setpointValue(props.point))
const start = computed(() => currentValue(props.point))
const usable = computed(() => canSend(props.point, props.available) && !cmd.open.value && !cmd.sending.value)
const readOnly = computed(() => !props.point.canOperate)
const limits = computed(() => limitsText(props.point, t, locale.value))

/* NUMBER: the typed value starts at the setpoint (else the actual value) */
const fmt = (n: number | null) => (n == null ? '' : String(n).replace('.', locale.value === 'de' ? ',' : '.'))
const typed = ref(fmt(typeof (soll.value ?? start.value) === 'number' ? ((soll.value ?? start.value) as number) : null))
watch(soll, (v) => {
  if (!cmd.open.value && typeof v === 'number') typed.value = fmt(v)
})
const parsed = computed(() => parseNumberInput(typed.value))
const problem = computed(() => {
  if (props.point.valueType !== 'NUMBER' || typed.value.trim() === '') return null
  const p = valueProblem(props.point, parsed.value)
  return p ? valueProblemText(p, t, locale.value) : null
})
function step(direction: 1 | -1) {
  typed.value = fmt(stepValue(props.point, parsed.value ?? (typeof start.value === 'number' ? start.value : null), direction))
}

/* confirmation */
const asking = ref<{ value: number | boolean } | null>(null)
const dialogError = ref<string | null>(null)

function request(value: number | boolean) {
  if (!usable.value) return
  if (props.point.confirm) {
    dialogError.value = null
    asking.value = { value }
    return
  }
  void sendValue(value, '')
}

async function sendValue(value: number | boolean, reason: string) {
  const c = cmd.send(props.point, { value, ...(reason ? { reason } : {}), source: 'web' })
  asking.value = null
  await c
}

function setNumber() {
  if (parsed.value == null || problem.value) return
  request(parsed.value)
}
function toggle() {
  request(!(start.value === true))
}

const unavailableText = computed(() => {
  if (!props.available) return t('operation.unavailable.NOT_AVAILABLE')
  return props.point.unavailable ? t('operation.unavailable.' + props.point.unavailable) : null
})
const lastText = computed(() => {
  const l = props.point.last
  if (!l) return t('operation.noAction')
  return t('operation.lastAction', { user: l.user ?? '–', time: tsText(l.ts, locale.value), value: l.value != null ? show(l.value) : '–' })
})
const releasing = ref(false)
const statusLabel = (s: string) => (te('operation.status.' + s) ? t('operation.status.' + s) : s)
</script>

<template>
  <article
    :id="'op-point-' + point.id"
    class="op-card"
    :class="{ 'is-unavailable': !!unavailableText, 'is-highlighted': highlighted }"
    :aria-labelledby="uid + '-name'"
    :data-id="point.id"
    tabindex="-1"
  >
    <header class="op-card-head">
      <h3 :id="uid + '-name'" class="op-card-name">{{ point.name }}</h3>
      <span v-if="point.path" class="op-card-path">{{ point.path }}</span>
      <StatusBadge v-if="unavailableText" variant="error" data-unavailable>{{ unavailableText }}</StatusBadge>
      <StatusBadge v-else-if="readOnly" variant="neutral">{{ t('operation.readOnly') }}</StatusBadge>
    </header>

    <dl class="op-values">
      <div>
        <dt>{{ t('operation.actual') }}</dt>
        <dd class="op-actual" :title="point.actual?.ts ? tsText(point.actual.ts, locale) : undefined">
          <template v-if="point.actualHidden"><span class="muted">{{ t('operation.actualHidden') }}</span></template>
          <template v-else>{{ point.actual ? show(point.actual.value) : '–' }}</template>
        </dd>
      </div>
      <div>
        <dt>{{ t('operation.setpoint') }}</dt>
        <dd class="op-setpoint" :title="point.setpoint?.ts ? tsText(point.setpoint.ts, locale) : undefined">{{ soll == null ? '–' : show(soll) }}</dd>
      </div>
    </dl>
    <p class="op-last muted">
      {{ lastText }}
      <StatusBadge v-if="point.last" :variant="statusVariant(point.last.status)">{{ statusLabel(point.last.status) }}</StatusBadge>
    </p>

    <div v-if="point.canOperate" class="op-controls">
      <template v-if="point.valueType === 'BOOLEAN'">
        <span class="op-bool-label" :class="{ 'is-active': start !== true }" aria-hidden="true">{{ point.labels.off }}</span>
        <button
          type="button"
          role="switch"
          class="op-switch"
          :aria-checked="start === true"
          :aria-label="t('operation.switchLabel', { name: point.name, value: show(start) })"
          :disabled="!usable"
          @click="toggle"
        >
          <span class="op-track" :class="{ on: start === true }" aria-hidden="true"><span class="op-thumb" /></span>
        </button>
        <span class="op-bool-label" :class="{ 'is-active': start === true }" aria-hidden="true">{{ point.labels.on }}</span>
      </template>
      <form v-else class="op-number" @submit.prevent="setNumber">
        <button type="button" class="btn btn-secondary btn-icon op-minus" :disabled="!usable" :aria-label="t('operation.minus', { name: point.name })" @click="step(-1)">−</button>
        <label :for="uid + '-value'" class="visually-hidden">{{ t('operation.newValueOf', { name: point.name }) }}</label>
        <input
          :id="uid + '-value'"
          v-model="typed"
          type="text"
          inputmode="decimal"
          autocomplete="off"
          class="op-input"
          :disabled="!usable"
          :aria-invalid="!!problem"
          :aria-describedby="uid + '-limits ' + uid + '-problem'"
        />
        <span v-if="point.unit" class="op-unit">{{ point.unit }}</span>
        <button type="button" class="btn btn-secondary btn-icon op-plus" :disabled="!usable" :aria-label="t('operation.plus', { name: point.name })" @click="step(1)">+</button>
        <button type="submit" class="btn btn-primary op-set" :disabled="!usable || parsed == null || !!problem">{{ cmd.sending.value ? t('operation.sending') : t('operation.set') }}</button>
      </form>
    </div>
    <p v-if="point.canOperate && point.valueType === 'NUMBER'" :id="uid + '-limits'" class="edit-hint op-limits">{{ limits }}</p>
    <p v-if="point.canOperate && point.valueType === 'NUMBER'" :id="uid + '-problem'" class="iso-field-error" role="status">{{ problem }}</p>

    <CommandState :point="point" :command="cmd.command.value" :error="cmd.error.value" :cancelling="cmd.cancelling.value" @cancel="cmd.cancel()" />

    <footer class="op-card-foot">
      <button type="button" class="btn btn-ghost btn-sm op-to-log" @click="emit('log', point.id)">{{ t('operation.showLog') }}</button>
      <RouterLink v-if="point.canEdit" class="btn btn-ghost btn-sm op-edit" :to="{ name: 'adminObjects', params: { id: point.id } }">{{ t('operation.configure') }}</RouterLink>
      <button v-if="point.canRelease" type="button" class="btn btn-ghost btn-sm op-release-open" :aria-label="t('operation.release.actionFor', { name: point.name })" @click="releasing = true">
        {{ t('operation.release.action') }}
      </button>
    </footer>

    <ReleaseDialog v-if="releasing" :point="point" @close="releasing = false" />

    <OperationDialog
      v-if="asking"
      :point="point"
      :value="asking.value"
      :old="soll ?? start"
      :busy="cmd.sending.value"
      :error="dialogError"
      @cancel="asking = null"
      @confirm="sendValue($event.value, $event.reason)"
    />
  </article>
</template>
