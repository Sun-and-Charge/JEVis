<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { DueState } from '../../api/readings'
import StatusBadge from '../page/StatusBadge.vue'
import type { BadgeVariant } from '../page/badge'

/* Due state of a meter (design system 11): Überfällig warn, Fällig info, OK ok, "Kein Turnus" neutral (the text
   carries the state; the is-* class stays as a hook). */

const props = defineProps<{ due: DueState | string }>()
const { t, te } = useI18n()

const CLASSES: Record<string, string> = { OVERDUE: 'is-overdue', DUE: 'is-dueSoon', OK: 'is-ok', NONE: 'is-none', AUTOMATIC: 'is-none' }
const VARIANTS: Record<string, BadgeVariant> = { OVERDUE: 'warn', DUE: 'info', OK: 'ok' }
const cls = computed(() => CLASSES[props.due] ?? 'is-none')
const variant = computed(() => VARIANTS[props.due] ?? 'neutral')
const label = computed(() => (te('readings.due.' + props.due) ? t('readings.due.' + props.due) : t('readings.due.NONE')))
</script>

<template>
  <StatusBadge class="rd-due" :class="cls" :variant="variant">{{ label }}</StatusBadge>
</template>
