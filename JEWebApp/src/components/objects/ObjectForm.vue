<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadObject, uploadAttributeFile, writeAttribute, type AttributeField as Field, type ObjectDetail } from '../../api/objects'
import { draftValue, initialDraft, isDraftDirty, nodeName, objectErrorText, validFromIso, type Draft } from '../../admin/objects'
import { useBusy, writeErrorKind } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import AttributeField from './AttributeField.vue'
import AttributeHistory from './AttributeHistory.vue'
import AttributeSettingsDialog from './AttributeSettingsDialog.vue'

/*
 * Generic attribute form of one object (E10.2, GET /web/admin/objects/{id}): all attributes in the order of the class,
 * one editor each. "Speichern" writes only the changed attributes, one request each with the version of that field
 * (a 409 means the field changed meanwhile; the form reloads and keeps the input), files are uploaded; problems and
 * refusals are shown at the attribute. A link shows its target's attributes (`attributesOf`, writes go there).
 */

const props = defineProps<{ objectId: number }>()
const emit = defineEmits<{ loaded: [detail: ObjectDetail]; dirty: [dirty: boolean]; gone: [] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()

const detail = shallowRef<ObjectDetail | null>(null)
const state = ref<'loading' | 'ready' | 'error' | 'notFound'>('loading')
const drafts = ref<Record<string, Draft>>({})
const validFrom = ref<Record<string, string>>({})
const errors = ref<Record<string, string>>({})
const info = ref<string | null>(null)
const error = ref<string | null>(null)
const history = shallowRef<Field | null>(null)
const settings = shallowRef<Field | null>(null)

const fields = computed(() => detail.value?.attributes ?? [])
/* "Decimal Places" of a data row: the history shows its numbers with that many decimals */
const decimals = computed<number | null>(() => {
  const v = fields.value.find((f) => f.name === 'Decimal Places')?.value
  const n = typeof v === 'number' ? v : typeof v === 'string' && v.trim() !== '' ? Number(v) : NaN
  return Number.isInteger(n) && n >= 0 ? n : null
})
const linkGone = computed(() => detail.value?.object.isLink === true && detail.value.object.link?.deleted === true)
const linkMissing = computed(() => detail.value?.object.isLink === true && !detail.value.object.link)
/* a link edits its target: the fields carry the target's right (readOnly) */
const canWrite = computed(() => (detail.value?.attributesOf ? fields.value.some((f) => !f.readOnly) : detail.value?.canWrite === true))
const dirtyNames = computed(() => fields.value.filter((f) => drafts.value[f.name] !== undefined && isDraftDirty(f, drafts.value[f.name], locale.value)).map((f) => f.name))
const dirty = computed(() => dirtyNames.value.length > 0)
watch(dirty, (d) => emit('dirty', d), { immediate: true })

/** Takes an object state; drafts of `keep` stay (unsaved input). */
function take(d: ObjectDetail, keep: ReadonlySet<string> = new Set()) {
  detail.value = d
  const next: Record<string, Draft> = {}
  for (const f of d.attributes) next[f.name] = keep.has(f.name) && drafts.value[f.name] !== undefined ? drafts.value[f.name] : initialDraft(f, locale.value)
  drafts.value = next
  const from: Record<string, string> = {}
  for (const name of keep) if (validFrom.value[name]) from[name] = validFrom.value[name]
  validFrom.value = from
  emit('loaded', d)
}

async function load(keep: ReadonlySet<string> = new Set()) {
  if (!detail.value) state.value = 'loading'
  try {
    const d = await loadObject(auth.http, props.objectId)
    take(d, keep)
    state.value = 'ready'
  } catch (e) {
    if (writeErrorKind(e) === 'notFound' || writeErrorKind(e) === 'forbidden') {
      state.value = 'notFound'
      emit('gone')
    } else if (!detail.value) state.value = 'error'
  }
}

onMounted(() => load())

function setDraft(name: string, v: Draft) {
  drafts.value = { ...drafts.value, [name]: v }
  if (errors.value[name]) {
    const e = { ...errors.value }
    delete e[name]
    errors.value = e
  }
  info.value = null
}

function setValidFrom(name: string, v: string) {
  validFrom.value = { ...validFrom.value, [name]: v }
}

function reset() {
  if (detail.value) take(detail.value)
  errors.value = {}
  error.value = null
}

async function save() {
  if (!detail.value) return
  info.value = null
  error.value = null
  const problems: Record<string, string> = {}
  const writes: { field: Field; value: unknown; from: string | null }[] = []
  for (const name of dirtyNames.value) {
    const field = fields.value.find((f) => f.name === name)!
    const conv = draftValue(field, drafts.value[name], locale.value)
    const from = validFromIso(validFrom.value[name] ?? '')
    if ('problem' in conv) problems[name] = t(conv.problem, conv.values ?? {})
    else if (from === undefined) problems[name] = t('objects.problem.validFrom')
    else writes.push({ field, value: conv.value, from })
  }
  errors.value = problems
  if (Object.keys(problems).length) {
    error.value = t('objects.checkFields')
    return
  }
  await run(async () => {
    const id = props.objectId
    const failed = new Set<string>()
    const failedErrors: Record<string, string> = {}
    for (const w of writes) {
      try {
        if (w.value instanceof Blob) await uploadAttributeFile(auth.http, id, w.field.name, w.value, (w.value as File).name || w.field.name, w.from)
        else await writeAttribute(auth.http, id, w.field.name, { value: w.value, from: w.from, version: w.field.version ?? null })
      } catch (e) {
        failed.add(w.field.name)
        failedErrors[w.field.name] = objectErrorText(e, t)
      }
    }
    await load(failed)
    errors.value = failedErrors
    if (failed.size) error.value = t('objects.saveFailed', { n: failed.size }, failed.size)
    else info.value = t('objects.saved', { n: writes.length }, writes.length)
  })
}

function onHistoryChanged() {
  void load(new Set(dirtyNames.value))
}

defineExpose({ dirty, reload: () => load(new Set(dirtyNames.value)), reset })
</script>

<template>
  <div class="obj-form">
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
    <p v-else-if="state === 'notFound'" class="alert alert-error" role="alert">{{ t('objects.notFound') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('modules.loadError') }} <button type="button" class="btn-link" @click="load()">{{ t('modules.retry') }}</button>
    </p>
    <template v-else-if="detail">
      <header class="obj-form-head">
        <div class="obj-form-top">
          <h2>{{ nodeName(detail.object) }}</h2>
          <!-- the actions of the object (the page's toolbar), sticky with the name while the form scrolls -->
          <slot name="actions" />
        </div>
        <dl class="edit-facts obj-facts">
          <dt>{{ t('objects.col.class') }}</dt>
          <dd>{{ detail.object.classLabel || detail.object.jevisClass }}</dd>
          <dt>{{ t('objects.col.id') }}</dt>
          <dd>{{ detail.object.id }}</dd>
          <template v-if="detail.object.parent">
            <dt>{{ t('objects.col.parent') }}</dt>
            <dd>{{ detail.object.parent.name }}</dd>
          </template>
        </dl>
        <p v-if="linkGone" class="obj-link-note is-gone" role="note">
          {{ t('objects.linkTargetDeleted', { name: detail.object.link!.name, id: detail.object.link!.id }) }}
        </p>
        <p v-else-if="linkMissing" class="obj-link-note is-gone" role="note">{{ t('objects.linkTargetMissing') }}</p>
        <p v-else-if="detail.object.isLink && detail.object.link" class="obj-link-note" role="note">
          {{ t('objects.linkTo', { name: detail.object.link.name, id: detail.object.link.id }) }}
        </p>
        <p v-if="!canWrite && !linkGone && !linkMissing" class="muted">{{ t('objects.readOnly') }}</p>
      </header>

      <form class="obj-attrs" novalidate :aria-label="t('objects.attributes')" @submit.prevent="save">
        <p v-if="!fields.length && !linkGone && !linkMissing" class="muted">{{ t('objects.noAttributes') }}</p>
        <AttributeField
          v-for="f in fields"
          :key="f.name"
          :field="f"
          :object-id="objectId"
          :draft="drafts[f.name]"
          :valid-from="validFrom[f.name] ?? ''"
          :disabled="!canWrite || busy"
          :dirty="dirtyNames.includes(f.name)"
          :error="errors[f.name]"
          @update:draft="setDraft(f.name, $event)"
          @update:valid-from="setValidFrom(f.name, $event)"
          @history="history = f"
          @settings="settings = f"
        />
        <div v-if="canWrite && fields.length" class="obj-form-foot">
          <p v-if="info" class="alert alert-ok edit-result" role="status">{{ info }}</p>
          <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
          <div class="edit-actions">
            <button type="button" class="edit-btn" :disabled="busy || !dirty" @click="reset">{{ t('objects.discard') }}</button>
            <button type="submit" class="btn btn-primary" :disabled="busy || !dirty">{{ busy ? t('edit.saving') : t('edit.save') }}</button>
          </div>
        </div>
      </form>
    </template>

    <AttributeHistory
      v-if="history && detail"
      :object-id="objectId"
      :field="history"
      :version="history.version ?? null"
      :can-write="canWrite"
      :can-delete="detail.canDelete"
      :decimals="decimals"
      @close="history = null"
      @changed="onHistoryChanged"
    />
    <AttributeSettingsDialog
      v-if="settings && detail"
      :object-id="objectId"
      :field="settings"
      :can-write="canWrite"
      @close="settings = null"
      @saved="settings = null; onHistoryChanged()"
    />
  </div>
</template>
