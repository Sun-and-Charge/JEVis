<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../../stores/auth'
import { TASK_KINDS } from '../../tasks'
import { searchObjects, type TreeHit } from '../typeApi'
import NumberField from './NumberField.vue'
import { objectId, useBlock, type TypeEditorProps } from './shared'
import './types.css'

/*
 * Tasks (tender point 05, block `tasks`): which modules are listed (`sources`), an optional scope object (`objectID`, a
 * site, building or folder, "-1" = everything the user may read; written as a string), which entries (`status`: due
 * within `days`, only overdue, all open), at most `limit` entries, and whether site and responsible person are shown.
 */

const props = defineProps<TypeEditorProps>()
const { t, locale } = useI18n()
const tt = (k: string, p?: Record<string, unknown>) => t('dashboardEdit.types.' + k, p ?? {})
const uid = useId()
const http = useAuthStore().http
const b = useBlock(props, 'tasks')

const sources = computed<string[]>(() => {
  const v = b.cfg.value.sources
  return Array.isArray(v) ? v.map(String) : [...TASK_KINDS]
})
function toggleSource(kind: string, on: boolean) {
  const next = TASK_KINDS.filter((k) => (k === kind ? on : sources.value.includes(k)))
  b.set('sources', next)
}

const status = computed(() => b.str('status', 'DUE'))

/* scope */
const scope = computed(() => objectId(b.cfg.value.objectID))
const scoped = ref(scope.value > 0)
const query = ref('')
const hits = ref<TreeHit[]>([])
const searching = ref(false)
const searched = ref(false)
const failed = ref(false)
const chosenName = ref('')
watch(
  () => props.widget,
  () => {
    scoped.value = scope.value > 0
    hits.value = []
    query.value = ''
    chosenName.value = ''
    searched.value = false
  },
)

function setScoped(on: boolean) {
  scoped.value = on
  if (!on) b.set('objectID', '-1')
}

async function search() {
  const q = query.value.trim()
  if (q.length < 2) return
  searching.value = true
  failed.value = false
  try {
    hits.value = await searchObjects(http, q, locale.value)
  } catch {
    hits.value = []
    failed.value = true
  } finally {
    searching.value = false
    searched.value = true
  }
}

function choose(hit: TreeHit) {
  b.set('objectID', String(hit.id))
  chosenName.value = (hit.path ? hit.path + ' / ' : '') + hit.name
}

const scopeLabel = computed(() => {
  if (!scope.value) return tt('tasks.noScope')
  const hit = hits.value.find((h) => h.id === scope.value)
  if (hit) return (hit.path ? hit.path + ' / ' : '') + hit.name
  return chosenName.value || tt('alarm.objectId', { id: scope.value })
})
</script>

<template>
  <fieldset class="ae-section dt-settings">
    <legend>{{ tt('tasks.tab') }}</legend>
    <fieldset class="dt-group">
      <legend>{{ tt('tasks.sources') }}</legend>
      <label v-for="k in TASK_KINDS" :key="k" class="ae-check">
        <input type="checkbox" :checked="sources.includes(k)" @change="toggleSource(k, ($event.target as HTMLInputElement).checked)" />
        <span>{{ tt('tasks.kinds.' + k) }}</span>
      </label>
      <p v-if="!sources.length" class="ae-error" role="alert">{{ tt('tasks.noSources') }}</p>
    </fieldset>

    <div class="ae-grid">
      <div class="edit-field">
        <label :for="uid + '-status'">{{ tt('tasks.status') }}</label>
        <select :id="uid + '-status'" :value="status" @change="b.set('status', ($event.target as HTMLSelectElement).value)">
          <option value="DUE">{{ tt('tasks.statuses.DUE') }}</option>
          <option value="OVERDUE">{{ tt('tasks.statuses.OVERDUE') }}</option>
          <option value="OPEN">{{ tt('tasks.statuses.OPEN') }}</option>
        </select>
      </div>
      <NumberField v-if="status === 'DUE'" :id="uid + '-days'" :label="tt('tasks.days')" :value="b.num('days', 14)" :min="0" :max="366" integer @change="b.set('days', $event)" />
      <NumberField :id="uid + '-limit'" :label="tt('tasks.limit')" :value="b.num('limit', 10)" :min="1" :max="100" integer @change="b.set('limit', $event)" />
    </div>

    <label class="ae-check">
      <input type="checkbox" :checked="b.bool('showSite', true)" @change="b.set('showSite', ($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('tasks.showSite') }}</span>
    </label>
    <label class="ae-check">
      <input type="checkbox" :checked="b.bool('showResponsible', true)" @change="b.set('showResponsible', ($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('tasks.showResponsible') }}</span>
    </label>

    <label class="ae-check">
      <input type="checkbox" :checked="scoped" @change="setScoped(($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('tasks.scoped') }}</span>
    </label>
    <template v-if="scoped">
      <p class="dt-current">
        <strong>{{ tt('alarm.current') }}:</strong> {{ scopeLabel }}
      </p>
      <div class="edit-field">
        <label :for="uid + '-q'">{{ tt('tasks.search') }}</label>
        <div class="ae-inline">
          <input :id="uid + '-q'" v-model="query" type="search" autocomplete="off" :aria-describedby="uid + '-q-hint'" @keydown.enter.prevent="search" />
          <button type="button" class="btn btn-secondary" :disabled="query.trim().length < 2 || searching" @click="search">{{ tt('alarm.searchButton') }}</button>
        </div>
        <p :id="uid + '-q-hint'" class="ae-hint">{{ tt('alarm.searchHint') }}</p>
      </div>
      <p v-if="failed" class="ae-error" role="alert">{{ tt('alarm.searchError') }}</p>
      <p v-else-if="searched && !searching && !hits.length" class="ae-hint" role="status">{{ tt('tasks.noHits') }}</p>
      <ul v-if="hits.length" class="dt-hits" :aria-label="tt('alarm.hits')">
        <li v-for="h in hits" :key="h.id">
          <button type="button" :aria-pressed="h.id === scope ? 'true' : 'false'" @click="choose(h)">
            {{ h.name }} <span class="dt-path">{{ h.path ? h.path + ' · ' : '' }}{{ h.class }}</span>
          </button>
        </li>
      </ul>
    </template>
  </fieldset>
</template>
