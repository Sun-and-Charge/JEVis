<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ControlPoint, DeviceCommand } from '../../api/operation'
import { isFinal, statusClass, valueText } from '../../operation/operation'

/*
 * Tender point 14: the state of the command just sent (or found open): spinner while PENDING / CLAIMED with
 * "Abbrechen" (PENDING only), then WRITTEN (green, read-back value, note) / FAILED (red, message) / TIMEOUT /
 * CANCELLED. `compact` for the dashboard widgets (one line).
 */

const props = defineProps<{ point: Pick<ControlPoint, 'valueType' | 'labels' | 'unit' | 'step'>; command: DeviceCommand | null; error?: string | null; cancelling?: boolean; compact?: boolean }>()
const emit = defineEmits<{ cancel: [] }>()
const { t, locale } = useI18n()

const show = (v: unknown) => valueText(props.point, v, locale.value)
const open = computed(() => !!props.command && !isFinal(props.command))
const text = computed(() => {
  const c = props.command
  if (!c) return ''
  switch (c.status) {
    case 'PENDING':
      return t('operation.state.pending', { value: show(c.value) })
    case 'CLAIMED':
      return t('operation.state.claimed', { value: show(c.value) })
    case 'WRITTEN':
      return c.readbackValue != null ? t('operation.state.writtenReadback', { value: show(c.value), readback: show(c.readbackValue) }) : t('operation.state.written', { value: show(c.value) })
    case 'FAILED':
      return t('operation.state.failed', { value: show(c.value) })
    case 'TIMEOUT':
      return t('operation.state.timeout', { value: show(c.value) })
    case 'CANCELLED':
      return t('operation.state.cancelled', { value: show(c.value) })
    default:
      return String(c.status)
  }
})
</script>

<template>
  <div v-if="command || error" class="op-state" :class="{ 'is-compact': compact }">
    <p v-if="command" class="op-state-line" :class="statusClass(command.status)" role="status" :data-status="command.status">
      <span v-if="open" class="op-spinner" aria-hidden="true" />
      <span>{{ text }}</span>
      <span v-if="command.message && !compact" class="op-state-msg">{{ command.message }}</span>
      <button v-if="command.status === 'PENDING'" type="button" class="btn btn-ghost btn-sm op-cancel" :disabled="cancelling" @click="emit('cancel')">
        {{ cancelling ? t('operation.cancelling') : t('operation.cancel') }}
      </button>
    </p>
    <p v-if="error" class="op-state-line is-error" role="alert">{{ error }}</p>
  </div>
</template>
