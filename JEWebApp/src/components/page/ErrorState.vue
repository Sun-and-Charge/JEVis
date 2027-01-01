<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Design system 12: inline error with what happened and "Erneut versuchen". */
import { useI18n } from 'vue-i18n'
const props = withDefaults(defineProps<{ retry?: boolean }>(), { retry: true })
const emit = defineEmits<{ retry: [] }>()
const { t } = useI18n()
</script>

<template>
  <div class="error-state alert alert-error" role="alert">
    <p><slot /></p>
    <button v-if="props.retry" type="button" class="btn btn-secondary btn-sm retry" @click="emit('retry')">{{ t('page.retry') }}</button>
  </div>
</template>
