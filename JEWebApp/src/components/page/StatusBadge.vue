<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Design system 11: status badge (text always present; colour by variant). */
import type { BadgeVariant } from './badge'
const props = withDefaults(defineProps<{ variant?: BadgeVariant }>(), { variant: 'neutral' })
</script>

<template>
  <span class="badge" :class="'badge-' + props.variant"><slot /></span>
</template>
