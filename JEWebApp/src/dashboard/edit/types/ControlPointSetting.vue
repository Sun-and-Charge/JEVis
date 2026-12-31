<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, useId } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadControlPoints, type ControlPoint } from '../../../api/operation'
import { controlPointOf, limitsText, pointListOf, setControlPoint } from '../../../operation/operation'
import { matchesTerms, searchTerms } from '../../../modules/search'
import { useAuthStore } from '../../../stores/auth'
import type { RawWidget } from '../raw'
import './types.css'
import '../../../styles/operation.css'

/*
 * Tender point 14: "Auf Anlage schreiben" for the input widgets (Toggle Switch, Slider, PlusMinus, Value Editor): a
 * control point from GET /web/operation (the readable ones, filtered by a search text). Stored as the widget key
 * `controlPoint` (object id), which the Control Center reads as well; without it the widget stores a sample as before.
 */

const props = defineProps<{ widget: RawWidget }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const uid = useId()

const points = shallowRef<ControlPoint[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const search = ref('')
/* changes of the widget in place are not reactive for the select: kept here as well */
const chosen = ref<number | null>(controlPointOf(props.widget))

async function load() {
  state.value = 'loading'
  try {
    points.value = pointListOf(await loadControlPoints(auth.http, null, locale.value), locale.value === 'de').points
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}
onMounted(load)

const current = computed(() => points.value.find((p) => p.id === chosen.value) ?? null)
const shown = computed(() => {
  const terms = searchTerms(search.value, locale.value)
  return points.value.filter((p) => p.id === chosen.value || matchesTerms(terms, [p.name, p.path], locale.value))
})
const typeHint = computed(() => {
  const p = current.value
  if (!p) return ''
  const isBool = p.valueType === 'BOOLEAN'
  const wantsBool = props.widget.WidgetType === 'Toggle Switch'
  if (isBool && !wantsBool) return t('dashboardEdit.controlPoint.boolOnlyToggle')
  if (!isBool && wantsBool) return t('dashboardEdit.controlPoint.numberNotToggle')
  return ''
})

function choose(value: string) {
  const id = value ? Number(value) : null
  chosen.value = id
  setControlPoint(props.widget as Record<string, unknown>, id)
}
</script>

<template>
  <fieldset class="ae-section dt-settings op-widget-setting">
    <legend>{{ t('dashboardEdit.controlPoint.title') }}</legend>
    <p class="ae-hint">{{ t('dashboardEdit.controlPoint.hint') }}</p>
    <p v-if="state === 'loading'" class="ae-hint" role="status">{{ t('dashboardEdit.controlPoint.loading') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('dashboardEdit.controlPoint.loadError') }}
      <button type="button" class="btn-link" @click="load">{{ t('modules.retry') }}</button>
    </p>
    <template v-else>
      <template v-if="points.length > 8">
        <label :for="uid + '-search'">{{ t('dashboardEdit.controlPoint.search') }}</label>
        <input :id="uid + '-search'" v-model="search" type="search" autocomplete="off" />
      </template>
      <label :for="uid + '-point'">{{ t('dashboardEdit.controlPoint.point') }}</label>
      <select :id="uid + '-point'" :value="chosen == null ? '' : String(chosen)" data-control-point @change="choose(($event.target as HTMLSelectElement).value)">
        <option value="">{{ t('dashboardEdit.controlPoint.none') }}</option>
        <option v-if="chosen != null && !current" :value="String(chosen)">{{ t('dashboardEdit.controlPoint.unreadable', { id: chosen }) }}</option>
        <option v-for="p in shown" :key="p.id" :value="String(p.id)">{{ p.path ? p.path + ' / ' + p.name : p.name }}</option>
      </select>
      <p v-if="!points.length" class="ae-hint">{{ t('dashboardEdit.controlPoint.empty') }}</p>
      <p v-if="current" class="ae-hint">
        {{ current.valueType === 'BOOLEAN' ? current.labels.off + ' / ' + current.labels.on : limitsText(current, t, locale) || t('dashboardEdit.controlPoint.noLimits') }}
        <template v-if="!current.canOperate"> · {{ t('dashboardEdit.controlPoint.noOperate') }}</template>
      </p>
      <p v-if="typeHint" class="iso-field-error" role="status">{{ typeHint }}</p>
    </template>
  </fieldset>
</template>
