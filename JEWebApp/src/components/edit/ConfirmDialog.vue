<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import EditDialog from './EditDialog.vue'

/*
 * Question before a write action (E1); the confirm button is disabled while the request runs. Design system 9:
 * "Abbrechen" left, the action right; with `danger` the action is red and the focus starts on "Abbrechen", so Enter
 * does not delete.
 */

/* R11: `confirmDisabled` keeps the confirm button disabled (e.g. while a required reason in the slot is empty) */
defineProps<{ title: string; message: string; confirmLabel: string; busy?: boolean; danger?: boolean; error?: string | null; confirmDisabled?: boolean }>()
const emit = defineEmits<{ confirm: []; cancel: [] }>()
const { t } = useI18n()
const msgId = `confirm-msg-${Math.random().toString(36).slice(2, 9)}`
</script>

<template>
  <EditDialog :title="title" :busy="busy" :described-by="msgId" @close="emit('cancel')">
    <p :id="msgId" class="edit-message">{{ message }}</p>
    <slot />
    <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    <template #footer>
      <button type="button" class="btn btn-secondary edit-cancel" :disabled="busy" :autofocus="danger || undefined" @click="emit('cancel')">{{ t('edit.cancel') }}</button>
      <button type="button" class="btn edit-submit" :class="danger ? 'btn-danger is-danger' : 'btn-primary'" :disabled="busy || confirmDisabled" :autofocus="!danger || undefined" @click="emit('confirm')">
        {{ busy ? t('edit.saving') : confirmLabel }}
      </button>
    </template>
  </EditDialog>
</template>
