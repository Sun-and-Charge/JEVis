<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../../stores/auth'
import { searchObjects, type TreeHit } from '../typeApi'
import NumberField from './NumberField.vue'
import { objectId, useBlock, type TypeEditorProps } from './shared'
import './types.css'

/*
 * Map (tender point 06, block `map`): scope object (`objectID`, a site, building or folder, "-1" = all places the user
 * may read; written as a string), zoom (-1 = fit to the markers, else 1..18), an optional fixed centre (`lat`/`lon`,
 * null = centre of the markers) and whether the markers show the state colours (`showStatus`).
 */
const props = defineProps<TypeEditorProps>()
const { t, locale } = useI18n()
const tt = (k: string, p?: Record<string, unknown>) => t('dashboardEdit.types.' + k, p ?? {})
const uid = useId()
const http = useAuthStore().http
const b = useBlock(props, 'map')

/* zoom */
const autoZoom = computed(() => b.num('zoom', -1) < 1)
function setAutoZoom(on: boolean) {
  b.set('zoom', on ? -1 : 10)
}

/* centre */
const fixedCentre = computed(() => b.cfg.value.lat != null && b.cfg.value.lon != null)
function setFixedCentre(on: boolean) {
  b.set('lat', on ? 51.16 : null)
  b.set('lon', on ? 10.45 : null)
}

/* scope (as the Tasks widget) */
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
  if (!scope.value) return tt('map.noScope')
  const hit = hits.value.find((h) => h.id === scope.value)
  if (hit) return (hit.path ? hit.path + ' / ' : '') + hit.name
  return chosenName.value || tt('alarm.objectId', { id: scope.value })
})
</script>

<template>
  <fieldset class="ae-section dt-settings">
    <legend>{{ tt('map.tab') }}</legend>

    <label class="ae-check">
      <input type="checkbox" :checked="autoZoom" @change="setAutoZoom(($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('map.autoZoom') }}</span>
    </label>
    <div class="ae-grid">
      <NumberField v-if="!autoZoom" :id="uid + '-zoom'" :label="tt('map.zoom')" :value="b.num('zoom', 10)" :min="1" :max="18" integer @change="b.set('zoom', $event)" />
    </div>

    <label class="ae-check">
      <input type="checkbox" :checked="fixedCentre" @change="setFixedCentre(($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('map.fixedCentre') }}</span>
    </label>
    <div v-if="fixedCentre" class="ae-grid">
      <NumberField :id="uid + '-lat'" :label="tt('map.lat')" :value="b.num('lat', 51.16)" :min="-90" :max="90" step="any" @change="b.set('lat', $event)" />
      <NumberField :id="uid + '-lon'" :label="tt('map.lon')" :value="b.num('lon', 10.45)" :min="-180" :max="180" step="any" @change="b.set('lon', $event)" />
    </div>

    <label class="ae-check">
      <input type="checkbox" :checked="b.bool('showStatus', true)" @change="b.set('showStatus', ($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('map.showStatus') }}</span>
    </label>

    <label class="ae-check">
      <input type="checkbox" :checked="scoped" @change="setScoped(($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('map.scoped') }}</span>
    </label>
    <template v-if="scoped">
      <p class="dt-current">
        <strong>{{ tt('alarm.current') }}:</strong> {{ scopeLabel }}
      </p>
      <div class="edit-field">
        <label :for="uid + '-q'">{{ tt('map.search') }}</label>
        <div class="ae-inline">
          <input :id="uid + '-q'" v-model="query" type="search" autocomplete="off" :aria-describedby="uid + '-q-hint'" @keydown.enter.prevent="search" />
          <button type="button" class="btn btn-secondary" :disabled="query.trim().length < 2 || searching" @click="search">{{ tt('alarm.searchButton') }}</button>
        </div>
        <p :id="uid + '-q-hint'" class="ae-hint">{{ tt('alarm.searchHint') }}</p>
      </div>
      <p v-if="failed" class="ae-error" role="alert">{{ tt('alarm.searchError') }}</p>
      <p v-else-if="searched && !searching && !hits.length" class="ae-hint" role="status">{{ tt('map.noHits') }}</p>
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
