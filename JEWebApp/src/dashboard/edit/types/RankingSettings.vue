<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import type { PickedRow } from '../../../analysis/editor'
import RowPickerDialog from '../../../components/analysis/edit/RowPickerDialog.vue'
import { DEFAULT_BAD_COLOR, DEFAULT_GOOD_COLOR, rawRowKeys, storedDivisors, withDivisor, type StoredDivisor } from '../../ranking'
import { widgetRows } from '../raw'
import ColorField from './ColorField.vue'
import NumberField from './NumberField.vue'
import { parseInput, useBlock, type TypeEditorProps } from './shared'
import './types.css'

/*
 * Ranking (tender point 05, block `ranking`): order, top n, average line, colours (by rank, by target or the row
 * colour) and per row an optional reference value to divide by: a row (e.g. base data "Fläche", its latest value at
 * the end of the interval) or a fixed number, with the unit of the reference (the entry unit becomes "kWh/m²").
 */

const props = defineProps<TypeEditorProps>()
const { t } = useI18n()
const tt = (k: string, p?: Record<string, unknown>) => t('dashboardEdit.types.' + k, p ?? {})
const uid = useId()
const b = useBlock(props, 'ranking')

const rows = computed(() => {
  const raw = widgetRows(props.widget)
  const keys = rawRowKeys(props.widget.dataHandler?.chartModels)
  return raw.map((r, i) => ({ key: keys[i], name: typeof r.name === 'string' && r.name ? r.name : `#${r.id}` }))
})
const keys = computed(() => rows.value.map((r) => r.key))
const divisors = computed(() => new Map(storedDivisors(b.cfg.value.divisors, keys.value).map((d) => [d.row, d])))

type Mode = 'NONE' | 'ROW' | 'FIXED'
const modeOf = (d: StoredDivisor | undefined): Mode => (!d ? 'NONE' : d.objectID ? 'ROW' : 'FIXED')
/* chosen mode before a row/number is set (the stored list only holds complete entries) */
const pending = ref(new Map<string, Mode>())
watch(
  () => props.widget,
  () => (pending.value = new Map()),
)
const mode = (key: string): Mode => pending.value.get(key) ?? modeOf(divisors.value.get(key))

function write(key: string, divisor: Omit<StoredDivisor, 'row'> | null) {
  b.set('divisors', withDivisor(b.cfg.value.divisors, keys.value, key, divisor))
}

function setMode(key: string, m: Mode) {
  const next = new Map(pending.value)
  next.set(key, m)
  pending.value = next
  const d = divisors.value.get(key)
  if (m === 'NONE') write(key, null)
  else if (m === 'ROW' && d && !d.objectID) write(key, null)
  else if (m === 'FIXED' && d?.objectID) write(key, null)
}

function setFixed(key: string, text: string) {
  const n = parseInput(text)
  const d = divisors.value.get(key)
  write(key, n == null || n === 0 ? null : { objectID: null, attribute: null, value: n, unit: d?.unit ?? null })
}

function setUnit(key: string, unit: string) {
  const d = divisors.value.get(key)
  if (d) write(key, { objectID: d.objectID, attribute: d.attribute, value: d.value, unit: unit.trim() || null })
}

/* row picker */
const picking = ref<string | null>(null)
const pickedNames = ref(new Map<string, string>())
function picked(list: PickedRow[]) {
  const key = picking.value
  picking.value = null
  const row = list[0]
  if (!key || !row) return
  const d = divisors.value.get(key)
  pickedNames.value = new Map(pickedNames.value).set(key, row.node.name)
  write(key, { objectID: String(row.node.id), attribute: row.attribute || 'Value', value: null, unit: d?.unit ?? row.node.unit ?? null })
}
const rowLabel = (key: string) => {
  const d = divisors.value.get(key)
  if (!d?.objectID) return tt('ranking.noRow')
  const name = pickedNames.value.get(key) ?? tt('alarm.objectId', { id: d.objectID })
  return d.attribute && d.attribute !== 'Value' ? `${name} (${d.attribute})` : name
}

const colorMode = computed(() => b.str('colorMode', 'RANK'))
const target = computed(() => {
  const v = b.cfg.value.target
  return typeof v === 'number' && Number.isFinite(v) ? String(v) : ''
})
function setTarget(text: string) {
  b.set('target', parseInput(text))
}
</script>

<template>
  <fieldset class="ae-section dt-settings">
    <legend>{{ tt('ranking.tab') }}</legend>
    <div class="ae-grid">
      <div class="edit-field">
        <label :for="uid + '-order'">{{ tt('ranking.order') }}</label>
        <select :id="uid + '-order'" :value="b.str('order', 'DESC')" @change="b.set('order', ($event.target as HTMLSelectElement).value)">
          <option value="DESC">{{ tt('ranking.orders.DESC') }}</option>
          <option value="ASC">{{ tt('ranking.orders.ASC') }}</option>
        </select>
      </div>
      <NumberField :id="uid + '-top'" :label="tt('ranking.top')" :hint="tt('ranking.topHint')" :value="b.num('top', 0)" :min="0" :max="100" integer @change="b.set('top', $event)" />
    </div>
    <label class="ae-check">
      <input type="checkbox" :checked="b.bool('showAverage', true)" @change="b.set('showAverage', ($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('ranking.showAverage') }}</span>
    </label>

    <div class="ae-grid">
      <div class="edit-field">
        <label :for="uid + '-cm'">{{ tt('ranking.colorMode') }}</label>
        <select :id="uid + '-cm'" :value="colorMode" @change="b.set('colorMode', ($event.target as HTMLSelectElement).value)">
          <option value="RANK">{{ tt('ranking.colorModes.RANK') }}</option>
          <option value="TARGET">{{ tt('ranking.colorModes.TARGET') }}</option>
          <option value="SINGLE">{{ tt('ranking.colorModes.SINGLE') }}</option>
        </select>
      </div>
      <div v-if="colorMode === 'TARGET'" class="edit-field">
        <label :for="uid + '-target'">{{ tt('ranking.target') }}</label>
        <input :id="uid + '-target'" type="number" step="any" :value="target" @change="setTarget(($event.target as HTMLInputElement).value)" />
      </div>
      <template v-if="colorMode !== 'SINGLE'">
        <ColorField :id="uid + '-good'" :label="tt('ranking.goodColor')" :value="b.get('goodColor', '')" :fallback="DEFAULT_GOOD_COLOR" @change="b.set('goodColor', $event)" />
        <ColorField :id="uid + '-bad'" :label="tt('ranking.badColor')" :value="b.get('badColor', '')" :fallback="DEFAULT_BAD_COLOR" @change="b.set('badColor', $event)" />
      </template>
    </div>
    <p class="ae-hint">{{ colorMode === 'TARGET' ? tt('ranking.targetHint') : colorMode === 'RANK' ? tt('ranking.rankHint') : tt('ranking.singleHint') }}</p>

    <h3 class="dt-subhead">{{ tt('ranking.divisors') }}</h3>
    <p class="ae-hint">{{ tt('ranking.divisorsHint') }}</p>
    <p v-if="!rows.length" class="ae-hint">{{ tt('common.noRows') }}</p>
    <ul v-else class="rk-divisors">
      <li v-for="(r, i) in rows" :key="r.key" class="rk-divisor">
        <span class="rk-name">{{ r.name }}</span>
        <div class="rk-fields">
          <select :aria-label="tt('ranking.divisorOf', { name: r.name })" :value="mode(r.key)" @change="setMode(r.key, ($event.target as HTMLSelectElement).value as Mode)">
            <option value="NONE">{{ tt('ranking.modes.NONE') }}</option>
            <option value="ROW">{{ tt('ranking.modes.ROW') }}</option>
            <option value="FIXED">{{ tt('ranking.modes.FIXED') }}</option>
          </select>
          <template v-if="mode(r.key) === 'ROW'">
            <span class="rk-row">{{ rowLabel(r.key) }}</span>
            <button type="button" class="btn btn-secondary" :aria-label="tt('ranking.pickOf', { name: r.name })" @click="picking = r.key">{{ tt('ranking.pick') }}</button>
          </template>
          <input
            v-else-if="mode(r.key) === 'FIXED'"
            :id="uid + '-fx-' + i"
            type="number"
            step="any"
            class="rk-num"
            :aria-label="tt('ranking.fixedOf', { name: r.name })"
            :value="divisors.get(r.key)?.value ?? ''"
            @change="setFixed(r.key, ($event.target as HTMLInputElement).value)"
          />
          <input
            v-if="divisors.get(r.key)"
            type="text"
            maxlength="20"
            class="rk-unit"
            :placeholder="tt('ranking.unit')"
            :aria-label="tt('ranking.unitOf', { name: r.name })"
            :value="divisors.get(r.key)?.unit ?? ''"
            @change="setUnit(r.key, ($event.target as HTMLInputElement).value)"
          />
        </div>
      </li>
    </ul>
    <RowPickerDialog v-if="picking" single :present="[]" :title="tt('ranking.pickTitle')" @close="picking = null" @add="picked" />
  </fieldset>
</template>

<style scoped>
.rk-divisors { list-style: none; margin: 0; padding: 0; }
.rk-divisor { padding: 0.45rem 0; border-bottom: 1px solid var(--line); }
.rk-name { display: block; font-weight: 600; margin-bottom: 0.3rem; }
.rk-fields { display: flex; flex-wrap: wrap; gap: 0.4rem; align-items: center; }
.rk-fields select { flex: 1 1 8rem; min-width: 0; }
.rk-num { flex: 1 1 6rem; min-width: 0; }
.rk-unit { flex: 0 1 5rem; min-width: 0; }
.rk-row { flex: 1 1 100%; overflow-wrap: anywhere; }
.rk-fields select,
.rk-fields input { box-sizing: border-box; height: 2.1rem; margin: 0; padding: 0 0.45rem; border: 1px solid var(--line-strong); border-radius: var(--radius-md); background: var(--surface); font: inherit; }
</style>
