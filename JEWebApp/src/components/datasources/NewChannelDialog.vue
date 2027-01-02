<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createTargetObject, loadTargetClasses, type NewTargetObjectResult, type TargetClass } from '../../api/datasources'
import { loadUnits, type TreeNode, type UnitOption } from '../../api/objects'
import { dataSourceErrorText, emptyChannelForm, initialDrafts, newChannelRequest, targetClassesOf, targetClassOptions, type NewChannelForm } from '../../admin/datasources'
import { COMMON_PERIODS, isDraftDirty, type Draft } from '../../admin/objects'
import { prefillDrafts, type ChannelPrefill } from '../../admin/mqtt'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'
import AttributeField from '../objects/AttributeField.vue'
import ObjectPickerDialog from '../objects/ObjectPickerDialog.vue'

/*
 * "Neuer Kanal mit Datenreihe …" (E10.4): a target object (channel or data point) below the source or one of its
 * channels — class (GET objects/{id}/target-classes: allowed there and with a target attribute), name and the
 * class's settings (its fields, e.g. Node ID, Path, Mapping Identifier or Value Index, with the editors of the object
 * form) — and its data row: folder, name, unit, period and "Mit bereinigten Daten". The server creates both and sets
 * the target, all or nothing.
 */

/* prefill: class, name and settings to start with (MQTT topic browser) */
const props = defineProps<{ source: { id: number; name: string }; parents: { id: number; name: string }[]; prefill?: ChannelPrefill | null }>()
const emit = defineEmits<{ close: []; created: [result: NewTargetObjectResult] }>()

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `ds-new-${Math.random().toString(36).slice(2, 9)}`
const id = (s: string) => `${uid}-${s}`

const form = ref<NewChannelForm>({ ...emptyChannelForm(props.source.id), className: props.prefill?.className ?? null, name: props.prefill?.name ?? '' })
const classes = shallowRef<TargetClass[]>([])
const classState = ref<'loading' | 'ready' | 'error'>('loading')
const rowFolder = shallowRef<{ id: number; name: string } | null>(null)
const picking = ref(false)
const problem = ref<string | null>(null)
const fieldErrors = ref<Record<string, string>>({})
const error = ref<string | null>(null)
/** another parent, chosen in the tree */
const otherParent = shallowRef<{ id: number; name: string } | null>(null)
const parentPicking = ref(false)

const parentOptions = computed(() => (otherParent.value && !props.parents.some((p) => p.id === otherParent.value!.id) ? [...props.parents, otherParent.value] : props.parents))
const sortedClasses = computed(() => [...classes.value].sort((a, b) => (a.label || a.name).localeCompare(b.label || b.name, locale.value, { sensitivity: 'base' })))
const chosen = computed(() => classes.value.find((c) => c.name === form.value.className) ?? null)
const fields = computed(() => chosen.value?.fields ?? [])

async function loadClassList(parent: number) {
  classState.value = 'loading'
  try {
    classes.value = targetClassOptions(targetClassesOf(await loadTargetClasses(auth.http, parent)))
    if (!classes.value.some((c) => c.name === form.value.className)) form.value = { ...form.value, className: classes.value[0]?.name ?? null }
    classState.value = 'ready'
  } catch {
    classState.value = 'error'
  }
}
/* another class: its fields start empty (the prefill's class with the prefill) */
watch(
  () => chosen.value,
  (c) => {
    const drafts = initialDrafts(c?.fields ?? [], locale.value)
    const prefill = c && props.prefill?.className === c.name ? props.prefill : null
    form.value = { ...form.value, drafts: prefillDrafts(drafts, (c?.fields ?? []).map((f) => f.name), prefill) }
    fieldErrors.value = {}
  },
)
watch(
  () => form.value.parent,
  (p) => {
    if (p != null) void loadClassList(p)
  },
)
onMounted(() => {
  if (form.value.parent != null) void loadClassList(form.value.parent)
  void loadUnitList()
})

/* ---------- settings (the class's fields) ---------- */
function setDraft(name: string, v: Draft) {
  form.value = { ...form.value, drafts: { ...form.value.drafts, [name]: v } }
  if (fieldErrors.value[name]) {
    const e = { ...fieldErrors.value }
    delete e[name]
    fieldErrors.value = e
  }
}
const isDirty = (name: string) => {
  const f = fields.value.find((x) => x.name === name)
  const d = form.value.drafts[name]
  return !!f && d !== undefined && isDraftDirty(f, d, locale.value)
}

/* ---------- units (as the bulk dialog) ---------- */
const units = shallowRef<UnitOption[]>([])
const unitState = ref<'loading' | 'ready' | 'error'>('loading')
const unitKey = ref('')

async function loadUnitList() {
  unitState.value = 'loading'
  try {
    const answer = await loadUnits(auth.http)
    units.value = Array.isArray(answer) ? answer.filter((u) => u && typeof u.label === 'string' && u.label) : []
    unitState.value = 'ready'
  } catch {
    unitState.value = 'error'
  }
}
const groups = computed(() => {
  const map = new Map<string, UnitOption[]>()
  for (const u of units.value) {
    const list = map.get(u.group) ?? []
    list.push(u)
    map.set(u.group, list)
  }
  return [...map.entries()].map(([group, list]) => ({ group, label: te('objects.unitGroup.' + group) ? t('objects.unitGroup.' + group) : group, list }))
})
function setUnit(key: string) {
  unitKey.value = key
  const u = units.value.find((x) => x.label === key)
  form.value = { ...form.value, unit: u ? { label: u.label, formula: u.formula, prefix: u.prefix } : null }
}

/* ---------- pickers ---------- */
const canCreateIn = (n: TreeNode) => n.canCreate
function onRowFolder(p: { id: number; name: string }) {
  picking.value = false
  rowFolder.value = { id: p.id, name: p.name }
  form.value = { ...form.value, rowParent: p.id }
}
function onParent(p: { id: number; name: string }) {
  parentPicking.value = false
  otherParent.value = { id: p.id, name: p.name }
  form.value = { ...form.value, parent: p.id }
}

async function submit() {
  problem.value = null
  error.value = null
  fieldErrors.value = {}
  const r = newChannelRequest(form.value, fields.value, locale.value)
  if ('problem' in r) {
    if (r.field) {
      fieldErrors.value = { [r.field]: t(r.problem, r.values ?? {}) }
      problem.value = t('objects.checkFields')
    } else problem.value = t(r.problem, r.values ?? {})
    return
  }
  await run(async () => {
    try {
      const result = await createTargetObject(auth.http, r.parent, r.request)
      emit('created', result)
    } catch (e) {
      error.value = dataSourceErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog panel :title="t('datasources.newChannelTitle', { name: source.name })" :busy="busy" wide class="obj-preview-backdrop" @close="emit('close')">
    <form :id="id('form')" class="ds-new-form" novalidate @submit.prevent="submit">
      <fieldset class="obj-section">
        <legend>{{ t('datasources.new.object') }}</legend>
        <div class="obj-clean-grid">
          <span class="edit-field">
            <label :for="id('parent')">{{ t('datasources.new.parent') }}<span class="iso-req" aria-hidden="true"> *</span></label>
            <select :id="id('parent')" v-model="form.parent" :disabled="busy">
              <option v-for="p in parentOptions" :key="p.id" :value="p.id">{{ p.name }}</option>
            </select>
            <button type="button" class="btn-link" :disabled="busy" @click="parentPicking = true">{{ t('datasources.new.otherParent') }}</button>
          </span>
          <span class="edit-field">
            <label :for="id('class')">{{ t('datasources.new.className') }}<span class="iso-req" aria-hidden="true"> *</span></label>
            <select :id="id('class')" v-model="form.className" :disabled="busy || classState !== 'ready'">
              <option v-for="c in sortedClasses" :key="c.name" :value="c.name">{{ c.label || c.name }}</option>
            </select>
          </span>
          <span class="edit-field">
            <label :for="id('name')">{{ t('datasources.new.name') }}<span class="iso-req" aria-hidden="true"> *</span></label>
            <input :id="id('name')" v-model="form.name" type="text" maxlength="200" :disabled="busy" autofocus />
          </span>
        </div>
        <p v-if="classState === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
        <p v-else-if="classState === 'error'" class="alert alert-error" role="alert">{{ t('datasources.classesError') }}</p>
        <p v-else-if="!classes.length" class="edit-hint" role="status">{{ t('datasources.new.noClasses') }}</p>

        <div v-if="fields.length" class="ds-settings" role="group" :aria-label="t('datasources.new.settings')">
          <h3 class="adm-subtitle">{{ t('datasources.new.settings') }}</h3>
          <AttributeField
            v-for="f in fields"
            :key="form.className + ':' + f.name"
            :field="f"
            :object-id="source.id"
            :draft="form.drafts[f.name] ?? ''"
            valid-from=""
            :disabled="busy"
            :dirty="isDirty(f.name)"
            :error="fieldErrors[f.name]"
            create
            @update:draft="setDraft(f.name, $event)"
          />
        </div>
        <p v-else-if="chosen" class="edit-hint">{{ t('datasources.new.noSettings') }}</p>
      </fieldset>

      <fieldset class="obj-section">
        <legend>{{ t('datasources.new.row') }}</legend>
        <div class="edit-field">
          <span :id="id('folderl')" class="ds-label">{{ t('datasources.new.rowParent') }}<span class="iso-req" aria-hidden="true"> *</span></span>
          <p class="obj-inline" :aria-labelledby="id('folderl')">
            <span class="ds-folder" role="status">{{ rowFolder ? rowFolder.name + ' (' + rowFolder.id + ')' : t('datasources.new.noFolder') }}</span>
            <button type="button" class="btn btn-secondary btn-sm" data-action="folder" :disabled="busy" @click="picking = true">{{ t('objects.choose') }}</button>
          </p>
        </div>
        <div class="obj-clean-grid">
          <span class="edit-field">
            <label :for="id('rowname')">{{ t('datasources.new.rowName') }}</label>
            <input :id="id('rowname')" v-model="form.rowName" type="text" maxlength="200" :placeholder="form.name" :disabled="busy" :aria-describedby="id('rownameh')" />
            <span :id="id('rownameh')" class="edit-hint">{{ t('datasources.new.rowNameHint') }}</span>
          </span>
          <span class="edit-field">
            <label :for="id('unit')">{{ t('objects.bulk.field.unit') }}</label>
            <select :id="id('unit')" :value="unitKey" :disabled="busy || unitState !== 'ready'" @change="setUnit(($event.target as HTMLSelectElement).value)">
              <option value="">{{ t('objects.noUnit') }}</option>
              <optgroup v-for="g in groups" :key="g.group" :label="g.label">
                <option v-for="u in g.list" :key="u.label" :value="u.label">{{ u.label }}</option>
              </optgroup>
            </select>
          </span>
          <span class="edit-field">
            <label :for="id('period')">{{ t('objects.bulk.field.period') }}</label>
            <input :id="id('period')" v-model="form.period" type="text" :list="id('periods')" placeholder="PT15M" :disabled="busy" />
          </span>
        </div>
        <datalist :id="id('periods')">
          <option v-for="p in COMMON_PERIODS" :key="p" :value="p" />
        </datalist>
        <p v-if="unitState === 'error'" class="alert alert-error" role="alert">
          {{ t('objects.unitsLoadError') }} <button type="button" class="btn-link" @click="loadUnitList">{{ t('modules.retry') }}</button>
        </p>
        <label class="adm-check"><input v-model="form.cleanData" type="checkbox" :disabled="busy" /> {{ t('datasources.new.cleanData') }}</label>
      </fieldset>

      <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>

    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="submit" :form="id('form')" class="btn btn-primary edit-submit" :disabled="busy || classState !== 'ready'">
        {{ busy ? t('edit.saving') : t('datasources.new.create') }}
      </button>
    </template>
  </EditDialog>

  <ObjectPickerDialog
    v-if="picking"
    :title="t('datasources.new.pickFolder')"
    :pickable="canCreateIn"
    :open="rowFolder?.id ?? null"
    :hint="t('datasources.new.pickFolderHint')"
    @pick="onRowFolder"
    @close="picking = false"
  />
  <ObjectPickerDialog
    v-if="parentPicking"
    :title="t('datasources.new.pickParent')"
    :pickable="canCreateIn"
    :open="source.id"
    @pick="onParent"
    @close="parentPicking = false"
  />
</template>
