<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/*
 * Design system 6: KPI tile: label, number with unit, optional delta or status line. With "selectable" the tile is a
 * toggle button that filters the table (pressed = filter active).
 */
import type { BadgeVariant } from './badge'

const props = withDefaults(
  defineProps<{
    label: string
    value: string | number
    unit?: string | null
    note?: string | null
    variant?: BadgeVariant
    selectable?: boolean
    pressed?: boolean
  }>(),
  { unit: null, note: null, variant: 'neutral', selectable: false, pressed: false },
)
const emit = defineEmits<{ select: [] }>()
</script>

<template>
  <button v-if="props.selectable" type="button" class="kpi-tile is-selectable" :class="'kpi-' + props.variant" :aria-pressed="props.pressed" @click="emit('select')">
    <span class="kpi-label">{{ props.label }}</span>
    <span class="kpi-value">{{ props.value }}<span v-if="props.unit" class="kpi-unit"> {{ props.unit }}</span></span>
    <span v-if="props.note" class="kpi-note">{{ props.note }}</span>
  </button>
  <div v-else class="kpi-tile" :class="'kpi-' + props.variant">
    <span class="kpi-label">{{ props.label }}</span>
    <span class="kpi-value">{{ props.value }}<span v-if="props.unit" class="kpi-unit"> {{ props.unit }}</span></span>
    <span v-if="props.note" class="kpi-note">{{ props.note }}</span>
  </div>
</template>
