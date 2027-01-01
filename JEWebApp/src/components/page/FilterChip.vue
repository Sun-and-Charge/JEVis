<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Design system 11: active filter as a pill "Status: Offen ×"; the × removes the filter. */
import { useI18n } from 'vue-i18n'
const props = defineProps<{ label: string; value: string }>()
const emit = defineEmits<{ remove: [] }>()
const { t } = useI18n()
</script>

<template>
  <span class="filter-chip">
    <span>{{ props.label }}: {{ props.value }}</span>
    <button type="button" class="filter-chip-remove" :aria-label="t('page.removeFilter', { filter: props.label + ': ' + props.value })" @click="emit('remove')">×</button>
  </span>
</template>
