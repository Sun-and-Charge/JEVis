<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import '../../styles/corrections.css'

/* R11: marker "korrigiert" of a corrected sample; a click opens its changes. */

defineProps<{ time: string; count?: number }>()
const emit = defineEmits<{ open: [] }>()
const { t } = useI18n()
</script>

<template>
  <button type="button" class="corr-marker" :aria-label="t('corrections.marker.label', { time })" :title="t('corrections.marker.title', count ?? 1)" @click.stop="emit('open')">
    {{ t('corrections.marker.text') }}
  </button>
</template>
