<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { faultColor, worstFault, type WidgetFault } from '../../dashboard/faults'

/* Tender point 06: badge in the widget corner with the worst fault of the widget's rows (alarm, overdue, limits). */
const props = defineProps<{ faults: WidgetFault[] }>()
const { t } = useI18n()

const kind = computed(() => worstFault(props.faults))
const color = computed(() => faultColor(kind.value))
const label = computed(() => {
  const kinds = [...new Set(props.faults.map((f) => f.kind))]
  return t('dashboard.faults.badge', { list: kinds.map((k) => t('dashboard.faults.kinds.' + (['ALARM', 'OVERDUE', 'LIMITS'].includes(k) ? k : 'LIMITS'))).join(', ') })
})
const symbol = computed(() => (kind.value === 'ALARM' ? '!' : kind.value === 'OVERDUE' ? '⏱' : '↕'))
</script>

<template>
  <span v-if="kind" class="fault-badge" :class="'fb-' + kind.toLowerCase()" :style="{ background: color ?? undefined }" role="img" :aria-label="label" :title="label">{{ symbol }}</span>
</template>

<style scoped>
.fault-badge {
  position: absolute;
  top: 3px;
  right: 3px;
  z-index: 2;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 4px;
  font: 700 11px/1 system-ui, sans-serif;
  color: #fff;
  border: 1.5px solid #fff;
  border-radius: 9px;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.35);
  pointer-events: auto;
}

/* yellow needs dark text for contrast */
.fb-limits {
  color: #1a1a1a;
}
</style>
