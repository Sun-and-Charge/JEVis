<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createGroup, deleteGroup, GROUP_AGGREGATIONS, previewGroup, syncGroup, updateGroup, type Group, type GroupPreview } from '../../api/groups'
import type { PickedRow } from '../../analysis/editor'
import { formatNumber } from '../../analysis/format'
import { co2ErrorText, mediumOptions } from '../../co2/co2'
import { addMembers, emptyGroupDraft, GROUP_UNITS, groupDraftOf, groupRequest, memberOf, type GroupDraft } from '../../groups/groups'
import { serverMessages } from '../../iso/edit'
import { useAuthStore } from '../../stores/auth'
import RowPickerDialog from '../analysis/edit/RowPickerDialog.vue'
import EditDialog from '../edit/EditDialog.vue'

/*
 * Editor of an object group (R19 part 2, docs/R19-ALLOCATION-GROUPS-SAVINGS.md 2.4): name, medium, unit, period of
 * the sum row, members (rows and objects from the row tree; an object contributes its rows marked "Zählt zur Summe"
 * with the group's medium), an optional area row for "per m²", and the live preview of the resolved rows with the
 * server's problems and notes. A stored group shows its status; "Abgleichen" re-resolves the members (sync).
 */

const props = defineProps<{ scope: number; group?: Group | null }>()
const emit = defineEmits<{ saved: [group: Group]; deleted: [name: string]; close: [] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const uid = `grp-${Math.random().toString(36).slice(2, 8)}`

const editing = computed(() => !!props.group)
const draft = ref<GroupDraft>(props.group ? groupDraftOf(props.group) : emptyGroupDraft())
const media = computed(() => mediumOptions(t))
const picker = ref<null | 'members' | 'area'>(null)

function onPick(list: PickedRow[]) {
  const target = picker.value
  picker.value = null
  if (target === 'area') {
    const p = list[0]
    if (p) draft.value.area = { id: p.node.id, name: p.node.name }
    return
  }
  draft.value.members = addMembers(draft.value.members, list.map((p) => memberOf(p.node)))
}

function removeMember(i: number) {
  draft.value.members.splice(i, 1)
}

/* ---------- live preview ---------- */
const checkedPreview = computed(() => groupRequest(draft.value, false))
const preview = shallowRef<GroupPreview | null>(null)
const previewState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const previewError = ref<string[]>([])
let timer: ReturnType<typeof setTimeout> | null = null
let controller: AbortController | null = null

function schedulePreview() {
  if (timer) clearTimeout(timer)
  controller?.abort()
  const { request } = checkedPreview.value
  if (!request.members.length) {
    preview.value = null
    previewState.value = 'idle'
    return
  }
  timer = setTimeout(async () => {
    controller = new AbortController()
    const mine = controller
    previewState.value = 'loading'
    try {
      const answer = await previewGroup(auth.http, request, locale.value, mine.signal)
      if (mine.signal.aborted) return
      preview.value = answer
      previewError.value = []
      previewState.value = 'ready'
    } catch (e) {
      if (mine.signal.aborted) return
      const messages = serverMessages(e)
      previewError.value = messages.length ? messages : [co2ErrorText(e, t)]
      preview.value = null
      previewState.value = 'error'
    }
  }, 400)
}
watch(() => JSON.stringify({ ...checkedPreview.value.request, name: '' }), schedulePreview, { immediate: true })
onBeforeUnmount(() => {
  if (timer) clearTimeout(timer)
  controller?.abort()
})

const factorText = (f: number | null) => (f === null ? '–' : f === 1 ? '1' : formatNumber(f, locale.value, { min: 0, max: 6 }))
const aggregationText = (a: string | null) => (a ? t('groups.aggregation.' + a) : '')

/* ---------- save, sync, delete ---------- */
const busy = ref(false)
const tried = ref(false)
const error = ref<string | null>(null)
const saveCheck = computed(() => groupRequest(draft.value, true))

async function save() {
  tried.value = true
  error.value = null
  if (saveCheck.value.problems.length) return
  busy.value = true
  try {
    const request = { ...saveCheck.value.request }
    const saved = props.group
      ? await updateGroup(auth.http, props.group.id, props.group.version ?? '', request, locale.value)
      : await createGroup(auth.http, { ...request, scope: props.scope }, locale.value)
    emit('saved', saved)
  } catch (e) {
    error.value = co2ErrorText(e, t)
  } finally {
    busy.value = false
  }
}

async function sync() {
  if (!props.group) return
  busy.value = true
  error.value = null
  try {
    emit('saved', await syncGroup(auth.http, props.group.id, props.group.version ?? '', locale.value))
  } catch (e) {
    error.value = co2ErrorText(e, t)
  } finally {
    busy.value = false
  }
}

const confirmDelete = ref(false)
const deleteRows = ref(false)

async function remove() {
  if (!props.group) return
  busy.value = true
  error.value = null
  try {
    await deleteGroup(auth.http, props.group.id, props.group.version ?? '', deleteRows.value, locale.value)
    emit('deleted', props.group.name)
  } catch (e) {
    error.value = co2ErrorText(e, t)
  } finally {
    busy.value = false
  }
}

const title = computed(() => (editing.value ? t('groups.editor.editTitle', { name: props.group!.name }) : t('groups.editor.newTitle')))
const readOnly = computed(() => editing.value && !props.group!.canWrite)
</script>

<template>
  <EditDialog :title="title" :busy="busy" wide @close="emit('close')">
    <form :id="uid + '-form'" class="alloc-form grp-editor" novalidate @submit.prevent="save">
      <template v-if="group">
        <p v-if="group.status !== 'OK'" class="alloc-status-hint grp-status" role="note">
          <span :class="'alloc-status is-' + group.status.toLowerCase()">{{ t('groups.status.' + group.status) }}</span>
          {{ t('groups.statusHint.' + group.status, { added: group.added.length, removed: group.removed.length }) }}
          <button v-if="group.status === 'CHANGED' && group.canWrite" type="button" class="btn btn-secondary btn-sm grp-sync" :disabled="busy" @click="sync">{{ t('groups.sync') }}</button>
        </p>
        <p v-if="readOnly" class="muted">{{ group.hiddenMembers ? t('groups.editor.hiddenReadOnly', { n: group.hiddenMembers }) : t('groups.editor.readOnly') }}</p>
      </template>

      <div class="grp-editor-grid">
        <div class="edit-field">
          <label :for="uid + '-name'">{{ t('groups.field.name') }}</label>
          <input :id="uid + '-name'" v-model="draft.name" type="text" maxlength="100" autocomplete="off" :disabled="readOnly" autofocus />
        </div>
        <div class="edit-field">
          <label :for="uid + '-medium'">{{ t('groups.field.medium') }}</label>
          <select :id="uid + '-medium'" v-model="draft.medium" :disabled="readOnly" :aria-describedby="uid + '-medium-h'">
            <option value="">{{ t('groups.field.noMedium') }}</option>
            <option v-for="m in media" :key="m.value" :value="m.value">{{ m.label }}</option>
          </select>
          <p :id="uid + '-medium-h'" class="edit-hint">{{ t('groups.field.mediumHint') }}</p>
        </div>
        <div class="edit-field">
          <label :for="uid + '-unit'">{{ t('groups.field.unit') }}</label>
          <input :id="uid + '-unit'" v-model="draft.unit" type="text" :list="uid + '-units'" autocomplete="off" :disabled="readOnly" :aria-describedby="uid + '-unit-h'" />
          <datalist :id="uid + '-units'">
            <option v-for="u in GROUP_UNITS" :key="u" :value="u" />
          </datalist>
          <p :id="uid + '-unit-h'" class="edit-hint">{{ t('groups.field.unitHint') }}</p>
        </div>
        <div class="edit-field">
          <label :for="uid + '-agg'">{{ t('groups.field.aggregation') }}</label>
          <select :id="uid + '-agg'" v-model="draft.aggregation" :disabled="readOnly">
            <option value="">{{ t('groups.field.aggregationAuto') }}<template v-if="preview?.aggregation && !draft.aggregation"> ({{ aggregationText(preview.aggregation) }})</template></option>
            <option v-for="a in GROUP_AGGREGATIONS" :key="a" :value="a">{{ aggregationText(a) }}</option>
          </select>
        </div>
      </div>

      <fieldset>
        <legend>{{ t('groups.field.members') }}</legend>
        <p v-if="!draft.members.length" class="muted">{{ t('groups.field.noMembers') }}</p>
        <ul v-else class="grp-members">
          <li v-for="(m, i) in draft.members" :key="m.kind + m.id">
            <span class="mod-badge">{{ t('groups.kind.' + m.kind) }}</span>
            <span class="grp-member-name">
              {{ m.name }}
              <span v-if="m.path" class="grp-member-path">{{ m.path }}</span>
            </span>
            <button
              v-if="!readOnly"
              type="button"
              class="btn btn-secondary btn-sm grp-remove-member"
              :aria-label="t('groups.field.removeMember', { name: m.name })"
              :title="t('groups.field.removeMember', { name: m.name })"
              @click="removeMember(i)"
            >
              ×
            </button>
          </li>
        </ul>
        <p v-if="group?.hiddenMembers" class="muted">{{ t('groups.field.hiddenMembers', { n: group.hiddenMembers }) }}</p>
        <p class="alloc-row-line">
          <button v-if="!readOnly" type="button" class="btn btn-secondary btn-sm grp-add-members" @click="picker = 'members'">{{ t('groups.field.addMembers') }}</button>
        </p>
        <p class="edit-hint">{{ t('groups.field.membersHint') }}</p>
      </fieldset>

      <div class="edit-field">
        <span class="alloc-label">{{ t('groups.field.area') }}</span>
        <p class="alloc-row-line">
          <span v-if="draft.area" class="alloc-source-name">{{ draft.area.name }}</span>
          <span v-else class="muted">{{ t('groups.field.noArea') }}</span>
          <button v-if="!readOnly" type="button" class="btn btn-secondary btn-sm grp-pick-area" @click="picker = 'area'">{{ t('groups.field.chooseArea') }}</button>
          <button v-if="draft.area && !readOnly" type="button" class="btn btn-secondary btn-sm" @click="draft.area = null">{{ t('groups.field.clear') }}</button>
        </p>
        <p class="edit-hint">{{ t('groups.field.areaHint') }}</p>
      </div>

      <section class="alloc-preview" :aria-labelledby="uid + '-pv'" aria-live="polite">
        <h3 :id="uid + '-pv'">{{ t('groups.preview.title') }}</h3>
        <p v-if="previewState === 'idle'" class="muted">{{ t('groups.preview.empty') }}</p>
        <p v-else-if="previewState === 'loading' && !preview" class="muted" role="status">{{ t('groups.preview.loading') }}</p>
        <ul v-else-if="previewState === 'error'" class="alert alert-error alloc-preview-error" role="alert">
          <li v-for="(m, i) in previewError" :key="i">{{ m }}</li>
        </ul>
        <template v-if="preview">
          <ul v-if="preview.problems.length" class="alert alert-error alloc-problems" role="alert">
            <li v-for="(p, i) in preview.problems" :key="i">
              {{ p.message }}<template v-if="p.units?.length"> ({{ p.units.join(', ') }})</template>
            </li>
          </ul>
          <ul v-if="preview.notes.length" class="alloc-warnings">
            <li v-for="(n, i) in preview.notes" :key="i">
              {{ n.message }}<template v-if="n.rowId !== null"> – {{ preview.rows.find((r) => r.id === n.rowId)?.name ?? '#' + n.rowId }}</template>
            </li>
          </ul>
          <p v-if="preview.hiddenMembers" class="muted">{{ t('groups.field.hiddenMembers', { n: preview.hiddenMembers }) }}</p>
          <p class="muted grp-preview-count">{{ t('groups.preview.count', { n: preview.rows.length, unit: preview.unit ?? '–' }) }}</p>
          <div v-if="preview.rows.length" class="mod-table-wrap grp-resolved">
            <table class="mod-table">
              <caption class="visually-hidden">{{ t('groups.preview.caption') }}</caption>
              <thead>
                <tr>
                  <th scope="col">{{ t('groups.preview.row') }}</th>
                  <th scope="col">{{ t('groups.preview.unit') }}</th>
                  <th scope="col">{{ t('groups.preview.medium') }}</th>
                  <th scope="col" class="num">{{ t('groups.preview.factor') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="r in preview.rows" :key="r.id">
                  <th scope="row">{{ r.name }}</th>
                  <td>{{ r.unit ?? '' }}</td>
                  <td>{{ r.medium ? t('co2.medium.' + r.medium) : '' }}</td>
                  <td class="num">{{ factorText(r.factor) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </section>

      <ul v-if="tried && saveCheck.problems.length" class="alert alert-error alloc-problems" role="alert">
        <li v-for="p in saveCheck.problems" :key="p">{{ t(p) }}</li>
      </ul>
      <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>

      <div v-if="confirmDelete && group" class="alert alert-error grp-delete-confirm" role="alert">
        <p>{{ t('groups.deleteQuestion', { name: group.name }) }}</p>
        <label class="alloc-delete-rows"><input v-model="deleteRows" type="checkbox" /> {{ t('groups.deleteRows') }}</label>
        <p class="alloc-row-line">
          <button type="button" class="btn btn-primary is-danger grp-delete-yes" :disabled="busy" @click="remove">{{ t('groups.delete') }}</button>
          <button type="button" class="btn btn-secondary" :disabled="busy" @click="confirmDelete = false">{{ t('edit.cancel') }}</button>
        </p>
      </div>
    </form>
    <template #footer>
      <button v-if="group?.canDelete && !confirmDelete" type="button" class="btn btn-secondary edit-left grp-delete" :disabled="busy" @click="confirmDelete = true">{{ t('groups.delete') }}</button>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button v-if="!readOnly" type="submit" :form="uid + '-form'" class="btn btn-primary edit-submit grp-save" :disabled="busy">
        {{ busy ? t('edit.saving') : editing ? t('edit.save') : t('groups.editor.create') }}
      </button>
    </template>
  </EditDialog>
  <RowPickerDialog
    v-if="picker"
    :present="[]"
    :single="picker === 'area'"
    :objects="picker === 'members'"
    :title="picker === 'area' ? t('groups.field.areaPickerTitle') : t('groups.field.memberPickerTitle')"
    @add="onPick"
    @close="picker = null"
  />
</template>
