<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Design system 6: one read-only / demo / missing-setup hint below the toolbar; never a popup. */
const props = withDefaults(defineProps<{ variant?: 'info' | 'warn' }>(), { variant: 'info' })
</script>

<template>
  <p class="info-strip" :class="'info-strip-' + props.variant" role="note"><slot /></p>
</template>
