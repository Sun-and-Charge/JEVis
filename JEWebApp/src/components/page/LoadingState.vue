<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Design system 12: skeleton rows, shown only after 300 ms (short loads do not flicker). */
import { onBeforeUnmount, ref } from 'vue'
import { useI18n } from 'vue-i18n'
const props = withDefaults(defineProps<{ rows?: number; kind?: 'rows' | 'chart' | 'cards' }>(), { rows: 5, kind: 'rows' })
const { t } = useI18n()
const visible = ref(false)
const timer = setTimeout(() => (visible.value = true), 300)
onBeforeUnmount(() => clearTimeout(timer))
</script>

<template>
  <div class="loading-state" :class="'loading-' + props.kind" role="status" :aria-busy="true">
    <span class="visually-hidden">{{ t('page.loading') }}</span>
    <template v-if="visible">
      <div v-if="props.kind === 'chart'" class="skeleton skeleton-chart" />
      <template v-else><div v-for="i in props.rows" :key="i" class="skeleton" :class="props.kind === 'cards' ? 'skeleton-card' : 'skeleton-row'" /></template>
    </template>
  </div>
</template>
