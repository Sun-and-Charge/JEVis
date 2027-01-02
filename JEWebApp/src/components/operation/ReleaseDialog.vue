<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadRelease, saveRelease, type ControlPoint, type PointRelease, type ReleaseUser } from '../../api/operation'
import { releaseErrorText, releaseOf, releaseUserText } from '../../operation/operation'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'
import '../../styles/admin.css'

/*
 * Tender point 14 "Freigeben": "Steuern" on this one control point for single users (GET/PUT
 * /web/operation/{id}/release). The direct releases can be added (user picker as on the group page) and removed;
 * the users who operate through the area "Steuerung" of the site are listed read-only.
 */

const props = defineProps<{ point: Pick<ControlPoint, 'id' | 'name'> }>()
const emit = defineEmits<{ close: []; saved: [release: PointRelease] }>()
const { t, te } = useI18n()
const auth = useAuthStore()
const uid = `op-rel-${props.point.id}`

const state = ref<'loading' | 'ready' | 'error'>('loading')
const release = shallowRef<PointRelease | null>(null)
/** the direct release list as edited */
const rows = shallowRef<ReleaseUser[]>([])
const addChoice = ref<number | null>(null)
const busy = ref(false)
const error = ref<string | null>(null)
const info = ref<string | null>(null)

const initialIds = computed(() => (release.value?.users ?? []).map((u) => u.id).sort((a, b) => a - b).join(','))
const ids = computed(() => rows.value.map((u) => u.id).sort((a, b) => a - b).join(','))
const dirty = computed(() => ids.value !== initialIds.value)
/* the users that can be added: candidates and users removed in this dialog, not yet in the list */
const addable = computed(() => {
  const all = new Map<number, ReleaseUser>()
  for (const u of [...(release.value?.candidates ?? []), ...(release.value?.users ?? [])]) all.set(u.id, u)
  return [...all.values()].filter((u) => !rows.value.some((r) => r.id === u.id)).sort((a, b) => a.account.localeCompare(b.account))
})

function show(answer: PointRelease) {
  release.value = answer
  rows.value = [...answer.users]
  addChoice.value = null
}

async function fetch() {
  state.value = 'loading'
  error.value = null
  try {
    show(releaseOf(await loadRelease(auth.http, props.point.id)))
    state.value = 'ready'
  } catch (e) {
    error.value = releaseErrorText(e, t)
    state.value = 'error'
  }
}
onMounted(fetch)

function add() {
  const u = addable.value.find((x) => x.id === addChoice.value)
  if (!u) return
  rows.value = [...rows.value, u]
  addChoice.value = null
  info.value = null
}
function remove(id: number) {
  rows.value = rows.value.filter((u) => u.id !== id)
  info.value = null
}

async function save() {
  if (busy.value || !dirty.value) return
  busy.value = true
  error.value = null
  info.value = null
  try {
    const answer = releaseOf(await saveRelease(auth.http, props.point.id, rows.value.map((u) => u.id)))
    show(answer)
    info.value = t('operation.release.saved')
    emit('saved', answer)
  } catch (e) {
    error.value = releaseErrorText(e, t)
  } finally {
    busy.value = false
  }
}

const levelText = (level: string | null | undefined) => (level && te('admin.areaLevel.' + level) ? t('admin.areaLevel.' + level) : (level ?? ''))
</script>

<template>
  <EditDialog :title="t('operation.release.title', { name: point.name })" :busy="busy" :described-by="uid + '-intro'" wide @close="emit('close')">
    <form :id="uid + '-form'" class="adm-form op-release" novalidate @submit.prevent="save">
      <p :id="uid + '-intro'" class="edit-hint">{{ t('operation.release.intro') }}</p>
      <p v-if="state === 'loading'" class="muted" role="status">{{ t('operation.loading') }}</p>
      <template v-else-if="state === 'ready'">
        <section class="iso-edit-section" :aria-labelledby="uid + '-s1'">
          <h3 :id="uid + '-s1'">{{ t('operation.release.direct') }}</h3>
          <p v-if="!rows.length" class="muted op-release-none">{{ t('operation.release.none') }}</p>
          <ul v-else class="op-release-list">
            <li v-for="u in rows" :key="u.id" class="op-release-user" :data-user="u.id">
              <span>{{ releaseUserText(u) }}</span>
              <button type="button" class="btn btn-secondary btn-sm" :disabled="busy" :aria-label="t('operation.release.remove', { name: u.account })" @click="remove(u.id)">
                {{ t('admin.remove') }}
              </button>
            </li>
          </ul>
          <div v-if="addable.length" class="edit-actions adm-left adm-add">
            <label :for="uid + '-add'" class="visually-hidden">{{ t('operation.release.add') }}</label>
            <select :id="uid + '-add'" v-model.number="addChoice" :disabled="busy">
              <option :value="null">{{ t('operation.release.choose') }}</option>
              <option v-for="u in addable" :key="u.id" :value="u.id">{{ releaseUserText(u) }}</option>
            </select>
            <button type="button" class="btn btn-secondary op-release-add" :disabled="busy || addChoice == null" @click="add">{{ t('operation.release.add') }}</button>
          </div>
        </section>
        <section class="iso-edit-section" :aria-labelledby="uid + '-s2'">
          <h3 :id="uid + '-s2'">{{ t('operation.release.viaArea') }}</h3>
          <p v-if="!release?.viaArea.length" class="muted">{{ t('operation.release.viaAreaNone') }}</p>
          <ul v-else class="op-release-list op-release-area">
            <li v-for="u in release?.viaArea" :key="u.id" class="op-release-user">
              <span>{{ releaseUserText(u) }}</span>
              <span class="mod-badge">{{ levelText(u.level) }}</span>
            </li>
          </ul>
          <p class="edit-hint">{{ t('operation.release.viaAreaHint') }}</p>
        </section>
      </template>
      <p v-if="info" class="alert alert-ok edit-result" role="status">{{ info }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">
        {{ error }}
        <button v-if="state === 'error'" type="button" class="btn-link" @click="fetch">{{ t('modules.retry') }}</button>
      </p>
    </form>
    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ dirty ? t('edit.cancel') : t('edit.close') }}</button>
      <button v-if="state === 'ready'" type="submit" class="btn btn-primary edit-submit op-release-save" :form="uid + '-form'" :disabled="busy || !dirty">
        {{ busy ? t('edit.saving') : t('edit.save') }}
      </button>
    </template>
  </EditDialog>
</template>
