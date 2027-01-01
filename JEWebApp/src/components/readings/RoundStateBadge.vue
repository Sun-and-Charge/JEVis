<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { roundStateClass } from '../../readings/rounds'
import StatusBadge from '../page/StatusBadge.vue'
import type { BadgeVariant } from '../page/badge'

/* State of a reading round (design system 11): Erledigt ok, Offen / Nicht gestartet / Inaktiv neutral, Verspätet warn,
   Eskaliert error. */

const props = defineProps<{ state: string }>()
const { t, te } = useI18n()

const VARIANTS: Record<string, BadgeVariant> = { DONE: 'ok', LATE: 'warn', ESCALATED: 'error' }
const cls = computed(() => roundStateClass(props.state))
const variant = computed(() => VARIANTS[props.state] ?? 'neutral')
const label = computed(() => (te('readings.rounds.state.' + props.state) ? t('readings.rounds.state.' + props.state) : props.state))
</script>

<template>
  <StatusBadge class="rd-round-state" :class="cls" :variant="variant">{{ label }}</StatusBadge>
</template>
