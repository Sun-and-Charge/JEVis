<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { renameObject, type ObjectDetail } from '../../api/objects'
import { cleanLocalNames, conflictDetail, nameLanguages, objectErrorText } from '../../admin/objects'
import { useBusy } from '../../edit/edit'
import { useLeaveGuard } from '../../edit/useLeaveGuard'
import { LOCALES } from '../../i18n'
import { useAuthStore } from '../../stores/auth'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EditDialog from '../edit/EditDialog.vue'

/*
 * "Umbenennen" (E10.2, as the Control Center's LocalNameDialog): one name per language; the name in the user's
 * language becomes the base name. "Öffentlich" only for Sys Admins.
 */

const props = defineProps<{ detail: ObjectDetail; sysAdmin: boolean }>()
const emit = defineEmits<{ close: []; saved: [name: string] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `obj-ren-${Math.random().toString(36).slice(2, 9)}`

const current = ref(props.detail)
function namesOf(d: ObjectDetail): Record<string, string> {
  const names: Record<string, string> = {}
  for (const lang of nameLanguages(d.object.localNames, LOCALES)) names[lang] = d.object.localNames?.[lang] ?? ''
  if (!names[locale.value]) names[locale.value] = d.object.name
  return names
}
const initial = ref(namesOf(current.value))
const names = ref({ ...initial.value })
const isPublic = ref(current.value.object.isPublic === true)
const languages = computed(() => Object.keys(names.value))
const error = ref<string | null>(null)
const problem = ref<string | null>(null)

const dirty = computed(() => languages.value.some((l) => (names.value[l] ?? '').trim() !== (initial.value[l] ?? '').trim()) || isPublic.value !== (current.value.object.isPublic === true))
const { leaveAsk, confirmDrop } = useLeaveGuard(dirty)

const langLabel = (l: string) => {
  const key = 'objects.lang.' + l
  const label = t(key)
  return label === key ? l.toUpperCase() : label
}

async function requestClose() {
  if (busy.value) return
  if (await confirmDrop()) emit('close')
}

async function save() {
  error.value = null
  problem.value = null
  const clean = cleanLocalNames(names.value)
  const base = clean[locale.value] ?? Object.values(clean)[0]
  if (!base) return void (problem.value = t('admin.problem.name'))
  await run(async () => {
    try {
      await renameObject(auth.http, current.value.object.id, {
        name: base,
        localNames: clean,
        ...(props.sysAdmin ? { isPublic: isPublic.value } : {}),
        version: current.value.version,
      })
      initial.value = { ...names.value }
      emit('saved', base)
    } catch (e) {
      const fresh = conflictDetail(e)
      if (fresh) {
        current.value = fresh
        initial.value = namesOf(fresh)
      }
      error.value = objectErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="t('objects.renameTitle', { name: detail.object.name })" :busy="busy" @close="requestClose">
    <form :id="uid + '-form'" novalidate @submit.prevent="save">
      <div v-for="(l, i) in languages" :key="l" class="edit-field">
        <label :for="uid + '-' + l">{{ t('objects.field.nameIn', { lang: langLabel(l) }) }}<span v-if="l === locale" class="iso-req" aria-hidden="true"> *</span></label>
        <input :id="uid + '-' + l" v-model="names[l]" type="text" maxlength="200" autocomplete="off" :disabled="busy" :autofocus="i === 0" />
      </div>
      <p class="edit-hint">{{ t('objects.renameHint') }}</p>
      <div v-if="sysAdmin" class="edit-field">
        <label class="adm-check"><input v-model="isPublic" type="checkbox" :disabled="busy" /> {{ t('objects.field.public') }}</label>
      </div>
      <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>
    <template #footer>
      <button type="button" class="edit-btn edit-left" :disabled="busy" @click="requestClose">{{ dirty ? t('edit.cancel') : t('edit.close') }}</button>
      <button type="submit" class="btn btn-primary edit-submit" :form="uid + '-form'" :disabled="busy || !dirty">{{ busy ? t('edit.saving') : t('edit.save') }}</button>
    </template>
  </EditDialog>
  <ConfirmDialog
    v-if="leaveAsk"
    :title="t('registerEdit.leave.title')"
    :message="t('registerEdit.leave.message')"
    :confirm-label="t('registerEdit.leave.confirm')"
    danger
    @confirm="leaveAsk?.(true)"
    @cancel="leaveAsk?.(false)"
  />
</template>
