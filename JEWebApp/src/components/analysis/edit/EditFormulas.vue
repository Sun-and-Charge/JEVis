<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick } from 'vue'
import { useI18n } from 'vue-i18n'
import { formulaRowRefs, newFormula, validColor, type DraftChart, type DraftFormula, type Problem } from '../../../analysis/editor'
import { drawsFormulas, insertAt, MAX_FORMULA_NAME, MAX_FORMULAS, readableExpression, referenceText, showsFormulas } from '../../../analysis/formulas'
import { fieldHelpers } from '../../../analysis/editFields'
import '../../../styles/tableCalc.css'

/*
 * "Berechnete Spalten" of a chart in the tab "Diagramme" (item 04 C): add, change and remove calculated columns. The
 * formula field gets references of the chart's rows from "Datenreihe einfügen" (at the cursor); below it the formula
 * with row names and the problem of the client-side check (the server checks again on preview and save).
 */

const props = defineProps<{ chart: DraftChart; index: number; problems: readonly Problem[]; uid: string }>()
const { t } = useI18n()
const f = fieldHelpers(props.uid, () => props.problems)
const msg = (path: string) => {
  const p = f.problem(path)
  return p ? t(p.key, p.params ?? {}) : ''
}
const path = (fi: number, field: string) => `charts.${props.index}.formulas.${fi}.${field}`

const refs = computed(() => formulaRowRefs(props.chart))
/** rows offered for "Datenreihe einfügen": readable, no text rows */
const pickable = computed(() =>
  refs.value
    .map((r, i) => ({ ref: r, key: props.chart.rows[i].uid }))
    .filter(({ ref }) => ref.name != null && !ref.text),
)
const shown = computed(() => showsFormulas(props.chart.type))
const drawable = computed(() => drawsFormulas(props.chart.type))
const readable = (formula: DraftFormula) => readableExpression(formula.expression, refs.value)
const label = (formula: DraftFormula) => formula.name.trim() || t('tableCalc.unnamed')

function add() {
  const formula = newFormula(props.chart, t('tableCalc.newName', { n: props.chart.formulas.length + 1 }))
  props.chart.formulas.push(formula)
  void nextTick(() => document.getElementById(f.fid(path(props.chart.formulas.length - 1, 'name')))?.focus())
}

function remove(fi: number) {
  props.chart.formulas.splice(fi, 1)
}

/** inserts the reference of the chosen row at the cursor of the formula field */
function insert(fi: number, event: Event) {
  const select = event.target as HTMLSelectElement
  const key = select.value
  select.value = ''
  const row = pickable.value.find((p) => p.key === key)
  const formula = props.chart.formulas[fi]
  if (!row || !formula) return
  const input = document.getElementById(f.fid(path(fi, 'expression'))) as HTMLInputElement | null
  const { value, cursor } = insertAt(formula.expression, referenceText(row.ref), input?.selectionStart, input?.selectionEnd)
  formula.expression = value
  void nextTick(() => {
    input?.focus()
    input?.setSelectionRange(cursor, cursor)
  })
}

const decimalsValue = (formula: DraftFormula) => (formula.decimalDigits === -1 ? '' : formula.decimalDigits)
function setDecimals(formula: DraftFormula, value: string) {
  const v = value.trim()
  formula.decimalDigits = v === '' ? -1 : Number.isFinite(Number(v)) ? Number(v) : ''
}
</script>

<template>
  <section class="ae-section ae-formulas" :aria-labelledby="`${uid}-fx-${chart.uid}`">
    <h3 :id="`${uid}-fx-${chart.uid}`">{{ t('tableCalc.section') }}</h3>
    <p class="ae-hint">{{ shown ? t('tableCalc.sectionHint') : t('tableCalc.ignoredHint') }}</p>
    <p v-if="!chart.formulas.length" class="ae-hint ae-fx-none">{{ t('tableCalc.none') }}</p>
    <ul class="ae-cards">
      <li v-for="(formula, fi) in chart.formulas" :key="formula.uid" class="ae-card is-open ae-fx">
        <div class="ae-card-head ae-fx-head">
          <span class="fx-badge" aria-hidden="true">{{ t('tableCalc.badge') }}</span>
          <span class="ae-card-title">{{ label(formula) }}</span>
          <button
            type="button"
            class="ae-icon-btn is-danger ae-fx-remove"
            :aria-label="t('tableCalc.removeLabel', { name: label(formula) })"
            :title="t('tableCalc.remove')"
            @click="remove(fi)"
          >
            ✕
          </button>
        </div>
        <div class="ae-card-body">
          <div class="ae-grid">
            <div class="edit-field ae-wide">
              <label :for="f.fid(path(fi, 'name'))">{{ t('tableCalc.name') }}</label>
              <input
                :id="f.fid(path(fi, 'name'))"
                v-model="formula.name"
                class="ae-fx-name"
                type="text"
                :maxlength="MAX_FORMULA_NAME"
                :aria-invalid="f.problem(path(fi, 'name')) ? 'true' : undefined"
                :aria-describedby="f.describedBy(path(fi, 'name'))"
              />
              <p v-if="f.problem(path(fi, 'name'))" :id="f.errId(path(fi, 'name'))" class="ae-error">{{ msg(path(fi, 'name')) }}</p>
            </div>
            <div class="edit-field ae-wide">
              <label :for="f.fid(path(fi, 'expression'))">{{ t('tableCalc.expression') }}</label>
              <input
                :id="f.fid(path(fi, 'expression'))"
                v-model="formula.expression"
                class="ae-fx-expression"
                type="text"
                spellcheck="false"
                autocomplete="off"
                maxlength="2000"
                :aria-invalid="f.problem(path(fi, 'expression')) ? 'true' : undefined"
                :aria-describedby="f.describedBy(path(fi, 'expression'), `${f.fid(path(fi, 'expression'))}-help`, `${f.fid(path(fi, 'expression'))}-readable`)"
              />
              <p :id="`${f.fid(path(fi, 'expression'))}-help`" class="ae-hint ae-fx-help">{{ t('tableCalc.expressionHelp') }}</p>
              <select
                class="ae-fx-insert"
                :aria-label="t('tableCalc.insertRow')"
                :disabled="!pickable.length"
                value=""
                @change="insert(fi, $event)"
              >
                <option value="" disabled>{{ pickable.length ? t('tableCalc.insertRowPlaceholder') : t('tableCalc.noRows') }}</option>
                <option v-for="p in pickable" :key="p.key" :value="p.key">{{ p.ref.name }} {{ referenceText(p.ref) }}</option>
              </select>
              <p v-if="formula.expression.trim()" :id="`${f.fid(path(fi, 'expression'))}-readable`" class="ae-fx-readable">
                <span class="ae-fx-readable-label">{{ t('tableCalc.readable') }}</span> {{ readable(formula) }}
              </p>
              <p v-if="f.problem(path(fi, 'expression'))" :id="f.errId(path(fi, 'expression'))" class="ae-error ae-fx-error">
                {{ msg(path(fi, 'expression')) }}
              </p>
            </div>
            <div class="edit-field">
              <label :for="f.fid(path(fi, 'unit'))">{{ t('tableCalc.unit') }}</label>
              <input :id="f.fid(path(fi, 'unit'))" v-model="formula.unit" class="ae-fx-unit" type="text" maxlength="40" :placeholder="t('tableCalc.unitPlaceholder')" />
            </div>
            <div class="edit-field">
              <label :for="f.fid(path(fi, 'decimalDigits'))">{{ t('tableCalc.decimals') }}</label>
              <input
                :id="f.fid(path(fi, 'decimalDigits'))"
                :value="decimalsValue(formula)"
                class="ae-fx-decimals"
                type="number"
                min="0"
                max="20"
                step="1"
                inputmode="numeric"
                :placeholder="t('tableCalc.decimalsAuto')"
                :aria-invalid="f.problem(path(fi, 'decimalDigits')) ? 'true' : undefined"
                :aria-describedby="f.describedBy(path(fi, 'decimalDigits'))"
                @input="setDecimals(formula, ($event.target as HTMLInputElement).value)"
              />
              <p v-if="f.problem(path(fi, 'decimalDigits'))" :id="f.errId(path(fi, 'decimalDigits'))" class="ae-error">{{ msg(path(fi, 'decimalDigits')) }}</p>
            </div>
            <div class="edit-field ae-wide">
              <label :for="f.fid(path(fi, 'color'))">{{ t('tableCalc.color') }}</label>
              <div class="ae-color">
                <input
                  :value="validColor(formula.color) ? formula.color.slice(0, 7) : '#000000'"
                  type="color"
                  tabindex="-1"
                  :aria-label="t('tableCalc.color')"
                  @input="formula.color = ($event.target as HTMLInputElement).value"
                />
                <input
                  :id="f.fid(path(fi, 'color'))"
                  v-model.trim="formula.color"
                  class="ae-fx-color"
                  type="text"
                  maxlength="9"
                  :aria-invalid="f.problem(path(fi, 'color')) ? 'true' : undefined"
                  :aria-describedby="f.describedBy(path(fi, 'color'))"
                />
              </div>
              <p v-if="f.problem(path(fi, 'color'))" :id="f.errId(path(fi, 'color'))" class="ae-error">{{ msg(path(fi, 'color')) }}</p>
            </div>
            <label v-if="drawable" class="ae-check ae-wide">
              <input v-model="formula.showInChart" type="checkbox" class="ae-fx-chart" />
              {{ t('tableCalc.showInChart') }}
            </label>
          </div>
        </div>
      </li>
    </ul>
    <p v-if="f.problem(`charts.${index}.formulas`)" class="ae-error">{{ msg(`charts.${index}.formulas`) }}</p>
    <button type="button" class="btn btn-secondary btn-sm ae-add ae-fx-add" :disabled="chart.formulas.length >= MAX_FORMULAS" @click="add">+ {{ t('tableCalc.add') }}</button>
  </section>
</template>

<style scoped>
.ae-formulas {
  margin-top: 0.75rem;
}

.ae-fx-head {
  align-items: center;
  gap: 0.4rem;
  padding: 0.35rem 0.5rem;
}

.ae-fx-head .ae-card-title {
  flex: 1;
}

.ae-fx-expression {
  font-family: ui-monospace, 'Cascadia Mono', Consolas, monospace;
}

.ae-fx-help {
  margin: 0.25rem 0 0.35rem;
}

.ae-fx-insert {
  width: 100%;
}

.ae-fx-readable {
  margin: 0.35rem 0 0;
  font-size: var(--font-xs);
  overflow-wrap: anywhere;
}

.ae-fx-readable-label {
  color: var(--text-muted);
}
</style>
