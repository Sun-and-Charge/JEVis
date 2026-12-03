<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createObjects, loadClasses, type ClassOption, type ObjectRef } from '../../api/objects'
import { normalizeClasses, numberedNames, objectErrorText, objectsOf, templateLabel, templateName, validCount } from '../../admin/objects'
import { useBusy } from '../../edit/edit'
import { useLeaveGuard } from '../../edit/useLeaveGuard'
import { useAuthStore } from '../../stores/auth'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EditDialog from '../edit/EditDialog.vue'

/*
 * "Neu" below an object (E10.2, as the Control Center's NewObjectDialog): the classes allowed there with the default
 * class preselected, name, count (1–99, numbered), a template if the class offers some and "mit bereinigten Daten"
 * for data rows.
 */

const props = defineProps<{ parent: { id: number; name: string } }>()
const emit = defineEmits<{ close: []; created: [objects: ObjectRef[]] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `obj-new-${Math.random().toString(36).slice(2, 9)}`
const id = (s: string) => `${uid}-${s}`

const classes = shallowRef<ClassOption[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const jevisClass = ref<string | null>(null)
const name = ref('')
const nameTouched = ref(false)
const count = ref<number>(1)
const template = ref<string | null>(null)
const withCleanData = ref(true)
const problem = ref<string | null>(null)
const error = ref<string | null>(null)

const chosen = computed(() => classes.value.find((c) => c.name === jevisClass.value) ?? null)
const templates = computed(() => chosen.value?.templates ?? [])
const offersCleanData = computed(() => chosen.value?.name === 'Data')
const sorted = computed(() => [...classes.value].sort((a, b) => (a.label || a.name).localeCompare(b.label || b.name, locale.value, { sensitivity: 'base' })))
const preview = computed(() => (validCount(count.value) && name.value.trim() ? numberedNames(name.value, count.value) : []))
const dirty = computed(() => nameTouched.value && !!name.value.trim())
const { leaveAsk, confirmDrop } = useLeaveGuard(dirty)

async function load() {
  state.value = 'loading'
  try {
    const { classes: list, defaultName } = normalizeClasses(await loadClasses(auth.http, props.parent.id))
    classes.value = list
    jevisClass.value = defaultName
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}
onMounted(load)

watch(chosen, (c) => {
  template.value = null
  if (!nameTouched.value) name.value = c ? c.label || c.name : ''
})

async function requestClose() {
  if (busy.value) return
  if (await confirmDrop()) emit('close')
}

async function save() {
  problem.value = null
  error.value = null
  if (!jevisClass.value) return void (problem.value = t('objects.problem.class'))
  if (!name.value.trim()) return void (problem.value = t('admin.problem.name'))
  if (!validCount(count.value)) return void (problem.value = t('objects.problem.count'))
  await run(async () => {
    try {
      const answer = await createObjects(auth.http, {
        parent: props.parent.id,
        jevisClass: jevisClass.value!,
        name: name.value.trim(),
        count: count.value,
        ...(offersCleanData.value ? { withCleanData: withCleanData.value } : {}),
        ...(template.value ? { template: template.value } : {}),
      })
      nameTouched.value = false
      emit('created', objectsOf(answer))
    } catch (e) {
      error.value = objectErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="t('objects.newTitle', { parent: parent.name })" :busy="busy" @close="requestClose">
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('modules.loadError') }} <button type="button" class="btn-link" @click="load">{{ t('modules.retry') }}</button>
    </p>
    <p v-else-if="!classes.length" class="muted">{{ t('objects.noClasses') }}</p>
    <form v-else :id="id('form')" novalidate @submit.prevent="save">
      <div class="edit-field">
        <label :for="id('class')">{{ t('objects.field.class') }}<span class="iso-req" aria-hidden="true"> *</span></label>
        <select :id="id('class')" v-model="jevisClass" :disabled="busy" autofocus>
          <option v-for="c in sorted" :key="c.name" :value="c.name">{{ c.label || c.name }}</option>
        </select>
      </div>
      <div class="edit-field">
        <label :for="id('name')">{{ t('objects.field.name') }}<span class="iso-req" aria-hidden="true"> *</span></label>
        <input :id="id('name')" v-model="name" type="text" maxlength="200" autocomplete="off" :disabled="busy" @input="nameTouched = true" />
      </div>
      <div class="edit-field">
        <label :for="id('count')">{{ t('objects.field.count') }}</label>
        <input :id="id('count')" v-model.number="count" type="number" min="1" max="99" step="1" :disabled="busy" />
        <span v-if="preview.length > 1" class="edit-hint">{{ t('objects.countPreview', { first: preview[0], last: preview[preview.length - 1] }) }}</span>
      </div>
      <div v-if="templates.length" class="edit-field">
        <label :for="id('tpl')">{{ t('objects.field.template') }}</label>
        <select :id="id('tpl')" v-model="template" :disabled="busy">
          <option :value="null">{{ t('objects.noTemplate') }}</option>
          <option v-for="tp in templates" :key="templateName(tp)" :value="templateName(tp)">{{ templateLabel(tp) }}</option>
        </select>
      </div>
      <div v-if="offersCleanData" class="edit-field">
        <label class="adm-check"><input v-model="withCleanData" type="checkbox" :disabled="busy" /> {{ t('objects.withCleanData') }}</label>
      </div>
      <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>
    <template #footer>
      <button type="button" class="edit-btn edit-left" :disabled="busy" @click="requestClose">{{ t('edit.cancel') }}</button>
      <button v-if="classes.length" type="submit" class="btn btn-primary edit-submit" :form="id('form')" :disabled="busy">{{ busy ? t('edit.saving') : t('objects.create') }}</button>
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
