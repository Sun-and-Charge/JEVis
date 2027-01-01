<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/*
 * Design system 6: toolbar below the header. Left (default slot) in this order: site (single-site pages only),
 * period, search, filters, active filter chips; right (slot "end"): view switch and export.
 */
import { useSlots } from 'vue'
const props = defineProps<{ label?: string }>()
const slots = useSlots()
</script>

<template>
  <div class="page-toolbar" role="group" :aria-label="props.label">
    <div class="page-toolbar-main"><slot /></div>
    <div v-if="slots.end" class="page-toolbar-end"><slot name="end" /></div>
  </div>
</template>
