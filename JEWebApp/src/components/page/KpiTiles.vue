<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Design system 6: a row of 2–6 KPI tiles (KpiTile children). */
const props = defineProps<{ label?: string }>()
</script>

<template>
  <div class="kpi-tiles" role="group" :aria-label="props.label"><slot /></div>
</template>
