<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { createReport, type ReportConfig, type ReportDirectory } from '../../api/reports'
import { useBusy, writeErrorKind, writeErrorText } from '../../edit/edit'
import { nameProblem } from '../../registers/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'

/*
 * "Neuer Bericht" (tender point 07): report folder and name; the server creates a disabled monthly report with an
 * empty row list and a disabled e-mail notification, the page then opens the editor.
 */

const props = defineProps<{ directories: readonly ReportDirectory[]; preferredSite?: number | null }>()
const emit = defineEmits<{ close: []; created: [config: ReportConfig] }>()
const { t } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `rep-new-${Math.random().toString(36).slice(2, 9)}`

const first = props.directories.find((d) => props.preferredSite != null && d.site?.id === props.preferredSite) ?? props.directories[0]
const directoryId = ref<number | null>(first?.id ?? null)
const name = ref('')
const nameError = ref<string | null>(null)
const error = ref<string | null>(null)

const folderLabel = (d: ReportDirectory) => [d.site?.name, d.path, d.name].filter(Boolean).join(' / ')
const options = computed(() => props.directories.map((d) => ({ id: d.id, label: folderLabel(d) })))

async function submit() {
  error.value = null
  const problem = nameProblem(name.value)
  nameError.value = problem ? t(problem.key, problem.params ?? {}) : null
  if (problem || directoryId.value == null) return
  await run(async () => {
    try {
      const config = await createReport(auth.http, { directoryId: directoryId.value as number, name: name.value.trim() })
      emit('created', config)
    } catch (e) {
      error.value = writeErrorKind(e) === 'conflict' ? t('reports.create.exists', { name: name.value.trim() }) : writeErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="t('reports.create.title')" :busy="busy" @close="emit('close')">
    <form :id="uid" class="rep-new-form" novalidate @submit.prevent="submit">
      <div class="edit-field">
        <label :for="uid + '-dir'">{{ t('reports.create.folder') }}</label>
        <select :id="uid + '-dir'" v-model="directoryId" class="rep-new-dir" :disabled="busy">
          <option v-for="o in options" :key="o.id" :value="o.id">{{ o.label }}</option>
        </select>
      </div>
      <div class="edit-field">
        <label :for="uid + '-name'">{{ t('reports.create.name') }}</label>
        <input
          :id="uid + '-name'"
          v-model="name"
          type="text"
          class="rep-new-name"
          autocomplete="off"
          autofocus
          :disabled="busy"
          :placeholder="t('reports.create.namePlaceholder')"
          :aria-invalid="nameError ? 'true' : undefined"
          :aria-describedby="nameError ? uid + '-name-err' : undefined"
          @input="nameError = null"
        />
        <p v-if="nameError" :id="uid + '-name-err'" class="iso-field-error">{{ nameError }}</p>
      </div>
      <p class="edit-hint">{{ t('reports.create.hint') }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>
    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="submit" class="btn btn-primary edit-submit rep-new-submit" :form="uid" :disabled="busy || directoryId == null">
        {{ busy ? t('edit.saving') : t('reports.create.submit') }}
      </button>
    </template>
  </EditDialog>
</template>
