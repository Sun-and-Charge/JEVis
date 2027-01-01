<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatDateTime, formatNumber, formatValue } from '../../analysis/format'
import { colorScale } from '../../analysis/heatmap'
import { tableColumns, type ChartView, type RowView } from '../../analysis/model'
import { readableExpression, viewRowRefs } from '../../analysis/formulas'
import { commonUnit, copyText, isSelected, quickValues, selectedValues, selectionRect, type CellPos, type CellSelection } from '../../analysis/quickValues'
import { stateText, type OptionContext } from '../../analysis/options'
import { buildTimeTable, cellColors, cellMatches, filterTimestamps, rowTotalOf, textOn, timestampSum } from '../../analysis/table'
import { isEstimated, valueTitle } from '../../analysis/marks'
import { valuePeriod } from '../../corrections/corrections'
import CorrectionDetailDialog from '../corrections/CorrectionDetailDialog.vue'
import EstimatedTag from '../marks/EstimatedTag.vue'
import '../../styles/corrections.css'
import '../../styles/tableCalc.css'

/*
 * TABLE, TABLE_V (timestamps as lines) and TABLE_H (timestamps as columns). E3: the table options of the Control
 * Center – sums of the rows ("Reihensummen"), sums per timestamp ("Spaltensummen", column "Summe"), colouring of the
 * values by the colour mapping and filter fields per column (`filterTexts`, keyed by the row name). R11: corrected
 * values get a small dot; a click shows their changes. R12: estimated values are lighter and get the tag "geschätzt 38 %",
 * the cell title is the text of the mark instead of the raw note tokens.
 * Item 04 C: calculated columns after the rows (mark "ƒ", the formula as tooltip, part of the sums); cell selection
 * (drag, Shift+click, click on a heading, Ctrl+A, Shift+arrow keys, Esc) with quick values below the table and Ctrl+C
 * copying the selection tab-separated in the number format of the language.
 */
const props = defineProps<{ chart: ChartView; ctx: OptionContext }>()
/** E3: a filter text was changed (edit mode stores it in the analysis, as the Control Center) */
const emit = defineEmits<{ filter: [column: string, text: string] }>()
const { t, locale } = useI18n()

/** more lines would make the page slow; the CSV export has all values */
const LIMIT = 1000

/** rows, then the calculated columns */
const columns = computed(() => tableColumns(props.chart))
const table = computed(() => buildTimeTable(columns.value))
const header = (name: string, unit: string) => (unit ? `${name} [${unit}]` : name)
const cell = (r: number, i: number) => formatValue(table.value.values[r][i], locale.value, columns.value[r].decimals)
const mark = (r: number, i: number) => (table.value.values[r][i] != null ? table.value.marks[r][i] : null)
const note = (r: number, i: number) => valueTitle(table.value.notes[r][i], mark(r, i))
const time = (i: number) => formatDateTime(table.value.timestamps[i], locale.value)
const rowsWithState = computed(() => columns.value.filter((r) => r.state !== 'OK'))
const refs = computed(() => viewRowRefs(props.chart.rows))
const formulaTitle = (row: RowView) => t('tableCalc.calculatedTitle', { expression: readableExpression(row.formula?.expression ?? '', refs.value) })

/* filter fields: per row column (vertical) or the name column (horizontal, local only) */
const filters = ref<Record<string, string>>({ ...(props.chart.filterTexts ?? {}) })
watch(
  () => props.chart.filterTexts,
  (texts) => (filters.value = { ...(texts ?? {}) }),
)
const nameFilter = ref('')
const filtering = computed(() => !!props.chart.filterEnabled)
function setFilter(column: string, text: string) {
  filters.value = { ...filters.value, [column]: text }
  emit('filter', column, text)
}

const vertical = computed(() => props.chart.orientation === 'vertical')
/** timestamps after the filter (vertical tables) */
const matching = computed(() => {
  const all = table.value.timestamps.map((_, i) => i)
  if (!filtering.value || !vertical.value) return all
  return filterTimestamps(
    table.value,
    columns.value.map((r) => filters.value[r.name] ?? ''),
    cell,
  )
})
const indexes = computed(() => matching.value.slice(0, LIMIT))
/** rows shown (horizontal tables: name filter) */
const shownRows = computed(() =>
  columns.value
    .map((row, r) => ({ row, r }))
    .filter(({ row }) => vertical.value || !filtering.value || cellMatches(row.name, row.name, nameFilter.value)),
)

const totals = computed(() => columns.value.map((row, r) => rowTotalOf(row, table.value.values[r], matching.value)))
const total = (r: number) => formatValue(totals.value[r], locale.value, columns.value[r].decimals)
/** calculated columns do not count in sums across columns (they come from the same rows) */
const isFormula = (r: number) => !!columns.value[r].formula
const lineSum = (i: number) => formatNumber(timestampSum(table.value, i, isFormula), locale.value, props.chart.decimals)
const totalOfTotals = computed(() => {
  const values = totals.value.filter((v, r): v is number => v != null && !isFormula(r))
  return values.length ? formatNumber(values.reduce((a, b) => a + b, 0), locale.value, props.chart.decimals) : ''
})
/** unit of the sum column: the first row's (as the Control Center) */
const sumUnit = computed(() => columns.value.find((r) => r.unit)?.unit ?? '')

const colors = computed(() => (props.chart.coloringEnabled ? cellColors(table.value, matching.value, colorScale(props.chart.colorMapping)) : null))
function cellStyle(r: number, i: number) {
  const bg = colors.value?.[r]?.[i]
  return bg ? { background: bg, color: textOn(bg) } : undefined
}
const filterLabel = (name: string) => t('analysisEdit.table.filterLabel', { name })

/* ---- R11: corrected values ---- */
const isCorrected = (r: number, i: number) => {
  const row = columns.value[r]
  return !!row.corrected?.size && typeof row.objectId === 'number' && row.corrected.has(table.value.timestamps[i]) && table.value.values[r][i] != null
}
const correctedLabel = (r: number, i: number) => t('corrections.marker.cellLabel', { name: columns.value[r].name, time: time(i) })
const detail = ref<{ rowId: number; from: string; until: string; name: string; time: string } | null>(null)
function openDetail(r: number, i: number) {
  const row = columns.value[r]
  if (typeof row.objectId !== 'number') return
  const stamps = row.samples.map((s) => s[0])
  const index = stamps.indexOf(table.value.timestamps[i])
  const period = valuePeriod(stamps, index < 0 ? 0 : index)
  detail.value = { rowId: row.objectId, ...period, name: row.name, time: time(i) }
}

/* ---- item 04 C: cell selection and quick values ---- */
/** the shown columns (indexes into `columns`) and timestamps (indexes into the table) the selection refers to */
const colList = computed(() => (vertical.value ? columns.value.map((_, r) => r) : shownRows.value.map(({ r }) => r)))
const timeList = indexes
const helpId = `dt-help-${Math.random().toString(36).slice(2, 9)}`
const selection = ref<CellSelection | null>(null)
const scroller = ref<HTMLElement | null>(null)
const copyState = ref<'copied' | 'failed' | null>(null)
let copyTimer: ReturnType<typeof setTimeout> | null = null
let dragging = false

watch([table, colList, timeList], () => (selection.value = null))

const sel = (c: number, tp: number) => isSelected(selection.value, c, tp)
const isFocus = (c: number, tp: number) => !!selection.value && selection.value.focus.c === c && selection.value.focus.t === tp
const selectionValues = computed(() => (selection.value ? selectedValues(table.value, colList.value, timeList.value, selection.value) : []))
const quick = computed(() => (selection.value ? quickValues(selectionValues.value) : null))
const quickUnit = computed(() => {
  if (!selection.value) return ''
  const r = selectionRect(selection.value)
  return commonUnit(colList.value.slice(r.c0, r.c1 + 1).map((c) => columns.value[c]))
})
const qf = (v: number | null) => {
  const text = formatNumber(v, locale.value, props.chart.decimals)
  return text && quickUnit.value ? `${text} ${quickUnit.value}` : text
}
const quickItems = computed(() => {
  const q = quick.value
  if (!q || !q.count) return []
  /* first, last and their difference only mean something within one row (one column of the vertical table) */
  const r = selection.value ? selectionRect(selection.value) : null
  const oneSeries = !!r && r.c0 === r.c1
  const items = [
    { key: 'sum', value: qf(q.sum) },
    { key: 'avg', value: qf(q.avg) },
    { key: 'min', value: qf(q.min) },
    { key: 'max', value: qf(q.max) },
    { key: 'count', value: formatNumber(q.count, locale.value, { min: 0, max: 0 }) },
    { key: 'first', value: qf(q.first) },
    { key: 'last', value: qf(q.last) },
    { key: 'diff', value: qf(q.diff) },
  ]
  return oneSeries ? items : items.filter((i) => i.key !== 'first' && i.key !== 'last' && i.key !== 'diff')
})

function focusTable() {
  scroller.value?.focus({ preventScroll: true })
}

function setSelection(anchor: CellPos, focus: CellPos) {
  selection.value = { anchor, focus }
}

const ignored = (e: Event) => (e.target as HTMLElement | null)?.closest?.('button, input, a, select, textarea') != null

function onCellDown(e: MouseEvent, c: number, tp: number) {
  if (e.button !== 0 || ignored(e)) return
  e.preventDefault()
  focusTable()
  const pos = { c, t: tp }
  if (e.shiftKey && selection.value) setSelection(selection.value.anchor, pos)
  else setSelection(pos, pos)
  dragging = true
  window.addEventListener('mouseup', stopDrag, { once: true })
}

function onCellEnter(c: number, tp: number) {
  if (dragging && selection.value) setSelection(selection.value.anchor, { c, t: tp })
}

function stopDrag() {
  dragging = false
}

/** a click on a column heading (vertical) / line heading (horizontal): the whole column of that row */
function selectColumn(e: MouseEvent, c: number) {
  if (ignored(e) || !timeList.value.length) return
  focusTable()
  const last = timeList.value.length - 1
  const from = e.shiftKey && selection.value ? selection.value.anchor.c : c
  setSelection({ c: from, t: 0 }, { c, t: last })
}

/** a click on a time heading: all values of that timestamp */
function selectTime(e: MouseEvent, tp: number) {
  if (ignored(e) || !colList.value.length) return
  focusTable()
  const last = colList.value.length - 1
  const from = e.shiftKey && selection.value ? selection.value.anchor.t : tp
  setSelection({ c: 0, t: from }, { c: last, t: tp })
}

function selectAll() {
  if (!colList.value.length || !timeList.value.length) return
  setSelection({ c: 0, t: 0 }, { c: colList.value.length - 1, t: timeList.value.length - 1 })
}

function clearSelection() {
  selection.value = null
}

function scrollToFocus() {
  const f = selection.value?.focus
  if (!f) return
  requestAnimationFrame?.(() => scroller.value?.querySelector<HTMLElement>(`[data-cell="${f.c}-${f.t}"]`)?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' }))
}

async function copySelection() {
  if (!selection.value) return
  const text = copyText(table.value, colList.value, timeList.value, selection.value, vertical.value, locale.value, (c) => columns.value[c].decimals)
  let ok = false
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
      ok = true
    }
  } catch {
    ok = false
  }
  if (!ok) ok = copyFallback(text)
  copyState.value = ok ? 'copied' : 'failed'
  if (copyTimer) clearTimeout(copyTimer)
  copyTimer = setTimeout(() => (copyState.value = null), 2500)
}

/** without the clipboard API (http, older browsers): a hidden text field and the copy command */
function copyFallback(text: string): boolean {
  const area = document.createElement('textarea')
  area.value = text
  area.setAttribute('readonly', '')
  area.style.position = 'fixed'
  area.style.opacity = '0'
  document.body.appendChild(area)
  area.select()
  let ok = false
  try {
    ok = typeof document.execCommand === 'function' && document.execCommand('copy')
  } catch {
    ok = false
  }
  area.remove()
  focusTable()
  return ok
}

function onKeydown(e: KeyboardEvent) {
  if (ignored(e)) return
  const ctrl = e.ctrlKey || e.metaKey
  const key = e.key
  if (ctrl && (key === 'a' || key === 'A')) {
    e.preventDefault()
    selectAll()
    return
  }
  if (ctrl && (key === 'c' || key === 'C')) {
    if (selection.value) {
      e.preventDefault()
      void copySelection()
    }
    return
  }
  if (key === 'Escape') {
    if (selection.value) {
      e.preventDefault()
      clearSelection()
    }
    return
  }
  if (key === ' ' && selection.value && (ctrl || e.shiftKey)) {
    // Ctrl+Space: the column of the focused cell, Shift+Space: its timestamp (as in spreadsheets)
    e.preventDefault()
    const f = selection.value.focus
    if (ctrl) setSelection({ c: f.c, t: 0 }, { c: f.c, t: timeList.value.length - 1 })
    else setSelection({ c: 0, t: f.t }, { c: colList.value.length - 1, t: f.t })
    return
  }
  const moves: Record<string, [number, number]> = vertical.value
    ? { ArrowUp: [0, -1], ArrowDown: [0, 1], ArrowLeft: [-1, 0], ArrowRight: [1, 0] }
    : { ArrowUp: [-1, 0], ArrowDown: [1, 0], ArrowLeft: [0, -1], ArrowRight: [0, 1] }
  const move = moves[key]
  if (!move || !colList.value.length || !timeList.value.length) return
  if (!selection.value && !e.shiftKey) return // plain arrow keys scroll the table until a cell is selected
  e.preventDefault()
  const from = selection.value?.focus ?? { c: 0, t: 0 }
  const next = {
    c: Math.min(colList.value.length - 1, Math.max(0, from.c + (selection.value ? move[0] : 0))),
    t: Math.min(timeList.value.length - 1, Math.max(0, from.t + (selection.value ? move[1] : 0))),
  }
  if (e.shiftKey && selection.value) setSelection(selection.value.anchor, next)
  else setSelection(next, next)
  scrollToFocus()
}

onBeforeUnmount(() => {
  window.removeEventListener('mouseup', stopDrag)
  if (copyTimer) clearTimeout(copyTimer)
})
</script>

<template>
  <div>
    <p v-if="!table.timestamps.length" class="muted empty">{{ t('analysis.table.empty') }}</p>
    <div
      v-else
      ref="scroller"
      class="scroll"
      tabindex="0"
      :aria-label="t('analysis.table.caption', { name: chart.name })"
      :aria-describedby="helpId"
      @keydown="onKeydown"
    >
      <table v-if="vertical" class="data">
        <caption class="visually-hidden">{{ t('analysis.table.caption', { name: chart.name }) }}</caption>
        <thead>
          <tr>
            <th scope="col" class="time pick" @click="selectAll">{{ t('analysis.table.time') }}</th>
            <th v-for="(row, r) in columns" :key="row.key" scope="col" class="pick" :class="{ fx: !!row.formula }" @click="selectColumn($event, r)">
              <span class="swatch" :style="{ background: row.color }" aria-hidden="true" /><span v-if="row.formula" class="fx-badge" :title="formulaTitle(row)"
                ><span aria-hidden="true">{{ t('tableCalc.badge') }}</span><span class="visually-hidden">{{ formulaTitle(row) }}</span></span
              >{{ header(row.name, row.unit) }}
              <input
                v-if="filtering"
                class="col-filter"
                type="search"
                :value="filters[row.name] ?? ''"
                :placeholder="t('analysisEdit.table.filter')"
                :aria-label="filterLabel(row.name)"
                @input="setFilter(row.name, ($event.target as HTMLInputElement).value)"
              />
            </th>
            <th v-if="chart.showColumnSums" scope="col" class="sum">{{ header(t('analysisEdit.table.sum'), sumUnit) }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(i, tp) in indexes" :key="i">
            <th scope="row" class="time pick" @click="selectTime($event, tp)">{{ time(i) }}</th>
            <td
              v-for="(row, r) in columns"
              :key="row.key"
              :data-cell="`${r}-${tp}`"
              :title="note(r, i)"
              :class="{ noted: note(r, i) && !mark(r, i), fx: !!row.formula, sel: sel(r, tp), focus: isFocus(r, tp) }"
              :style="cellStyle(r, i)"
              @mousedown="onCellDown($event, r, tp)"
              @mouseenter="onCellEnter(r, tp)"
            >
              <button v-if="isCorrected(r, i)" type="button" class="corr-dot-btn" :aria-label="correctedLabel(r, i)" :title="t('corrections.marker.text')" @click="openDetail(r, i)">
                <span class="corr-dot" aria-hidden="true" /></button><span :class="{ 'est-value': isEstimated(mark(r, i)) }">{{ cell(r, i) }}</span>
              <EstimatedTag v-if="mark(r, i)" :mark="mark(r, i)!" />
            </td>
            <td v-if="chart.showColumnSums" class="sum">{{ lineSum(i) }}</td>
          </tr>
        </tbody>
        <tfoot v-if="chart.showRowSums">
          <tr class="sum">
            <th scope="row" class="time">{{ t('analysisEdit.table.sum') }}</th>
            <td v-for="(row, r) in columns" :key="row.key">{{ total(r) }}</td>
            <td v-if="chart.showColumnSums">{{ totalOfTotals }}</td>
          </tr>
        </tfoot>
      </table>
      <table v-else class="data">
        <caption class="visually-hidden">{{ t('analysis.table.caption', { name: chart.name }) }}</caption>
        <thead>
          <tr>
            <th scope="col" class="time pick" @click="selectAll">
              {{ t('analysis.summary.name') }}
              <input
                v-if="filtering"
                v-model="nameFilter"
                class="col-filter"
                type="search"
                :placeholder="t('analysisEdit.table.filter')"
                :aria-label="filterLabel(t('analysis.summary.name'))"
              />
            </th>
            <th v-for="(i, tp) in indexes" :key="i" scope="col" class="pick" @click="selectTime($event, tp)">{{ time(i) }}</th>
            <th v-if="chart.showRowSums" scope="col" class="sum">{{ t('analysisEdit.table.sum') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="({ row, r }, cp) in shownRows" :key="row.key">
            <th scope="row" class="time pick" :class="{ fx: !!row.formula }" @click="selectColumn($event, cp)">
              <span class="swatch" :style="{ background: row.color }" aria-hidden="true" /><span v-if="row.formula" class="fx-badge" :title="formulaTitle(row)"
                ><span aria-hidden="true">{{ t('tableCalc.badge') }}</span><span class="visually-hidden">{{ formulaTitle(row) }}</span></span
              >{{ header(row.name, row.unit) }}
            </th>
            <td
              v-for="(i, tp) in indexes"
              :key="i"
              :data-cell="`${cp}-${tp}`"
              :title="note(r, i)"
              :class="{ noted: note(r, i) && !mark(r, i), fx: !!row.formula, sel: sel(cp, tp), focus: isFocus(cp, tp) }"
              :style="cellStyle(r, i)"
              @mousedown="onCellDown($event, cp, tp)"
              @mouseenter="onCellEnter(cp, tp)"
            >
              <button v-if="isCorrected(r, i)" type="button" class="corr-dot-btn" :aria-label="correctedLabel(r, i)" :title="t('corrections.marker.text')" @click="openDetail(r, i)">
                <span class="corr-dot" aria-hidden="true" /></button><span :class="{ 'est-value': isEstimated(mark(r, i)) }">{{ cell(r, i) }}</span>
              <EstimatedTag v-if="mark(r, i)" :mark="mark(r, i)!" />
            </td>
            <td v-if="chart.showRowSums" class="sum">{{ total(r) }}</td>
          </tr>
        </tbody>
        <tfoot v-if="chart.showColumnSums">
          <tr class="sum">
            <th scope="row" class="time">{{ header(t('analysisEdit.table.sum'), sumUnit) }}</th>
            <td v-for="i in indexes" :key="i">{{ lineSum(i) }}</td>
            <td v-if="chart.showRowSums">{{ totalOfTotals }}</td>
          </tr>
        </tfoot>
      </table>
    </div>
    <p v-if="table.timestamps.length" :id="helpId" class="visually-hidden">{{ t('tableCalc.quick.help') }}</p>
    <div v-if="selection && quick" class="quick-bar" role="status" aria-live="polite" :aria-label="t('tableCalc.quick.label')">
      <span class="qv qv-cells">{{ t('tableCalc.quick.cells', quick.cells) }}</span>
      <dl v-if="quickItems.length">
        <div v-for="item in quickItems" :key="item.key" class="qv" :class="'qv-' + item.key">
          <dt>{{ t('tableCalc.quick.' + item.key) }}</dt>
          <dd>{{ item.value }}</dd>
        </div>
      </dl>
      <span v-else class="muted qv-none">{{ t('tableCalc.quick.noNumbers') }}</span>
      <span class="qv-actions">
        <span v-if="copyState" class="muted qv-copied">{{ t(copyState === 'copied' ? 'tableCalc.quick.copied' : 'tableCalc.quick.copyFailed') }}</span>
        <button type="button" class="btn-link qv-copy" @click="copySelection">{{ t('tableCalc.quick.copy') }}</button>
        <button type="button" class="btn-link qv-clear" @click="clearSelection">{{ t('tableCalc.quick.clear') }}</button>
      </span>
    </div>
    <p v-if="matching.length > LIMIT" class="muted hint">{{ t('analysis.table.limited', { shown: LIMIT, total: matching.length }) }}</p>
    <p v-if="filtering && vertical && matching.length < table.timestamps.length" class="muted hint" role="status">
      {{ t('analysisEdit.table.filtered', { shown: matching.length, total: table.timestamps.length }) }}
    </p>
    <ul v-if="rowsWithState.length" class="states">
      <li v-for="row in rowsWithState" :key="row.key" :class="{ error: row.state === 'ERROR' }">{{ row.name }}: {{ stateText(row, ctx) }}</li>
    </ul>
    <CorrectionDetailDialog v-if="detail" :row-id="detail.rowId" :from="detail.from" :until="detail.until" :row-name="detail.name" :time="detail.time" @close="detail = null" />
  </div>
</template>

<style scoped>
.scroll {
  overflow: auto;
  max-height: var(--chart-h, 420px);
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
}

.data {
  border-collapse: separate;
  border-spacing: 0;
  font-size: var(--font-sm);
  font-variant-numeric: tabular-nums;
  min-width: 100%;
}

th,
td {
  padding: 0.35rem 0.6rem;
  text-align: right;
  white-space: nowrap;
  border-bottom: 1px solid var(--line);
}

thead th {
  position: sticky;
  top: 0;
  background: var(--surface);
  font-size: var(--font-xs);
  font-weight: 600;
  color: var(--text-muted);
  border-bottom-color: var(--text);
  z-index: 1;
}

th.time {
  position: sticky;
  left: 0;
  text-align: left;
  background: var(--surface);
  font-weight: 600;
}

thead th.time {
  z-index: 2;
}

tbody th.time {
  color: var(--text);
}

.sum,
tfoot th,
tfoot td {
  font-weight: 600;
}

tfoot td,
tfoot th {
  position: sticky;
  bottom: 0;
  background: var(--surface);
  border-top: 1px solid var(--text);
}

.col-filter {
  display: block;
  width: 100%;
  min-width: 6rem;
  margin-top: 0.3rem;
  padding: 0.2rem 0.4rem;
  font: inherit;
  font-weight: 400;
  color: var(--text);
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
}

.col-filter:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 1px;
}

td.noted {
  text-decoration: underline dotted var(--text-muted);
}

.swatch {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: var(--radius-sm);
  margin-right: 0.4rem;
}

.empty,
.hint {
  font-size: var(--font-sm);
  margin: 0.5rem 0 0;
}

.states {
  list-style: none;
  margin: 0.5rem 0 0;
  padding: 0;
  font-size: var(--font-sm);
  color: var(--text-muted);
}

.states .error {
  color: var(--error);
}

/* item 04 C: selectable cells and headings, selection, calculated columns */
.scroll:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 1px;
}

tbody td {
  cursor: cell;
  user-select: none;
}

th.pick {
  cursor: pointer;
}

td.fx {
  font-style: italic;
}

thead th.fx {
  color: var(--text);
}

/* drawn over the colouring of the values (inline background) */
td.sel {
  box-shadow: inset 0 0 0 999px rgba(0, 83, 138, 0.16);
}

td.focus {
  outline: 2px solid var(--focus);
  outline-offset: -2px;
}
</style>
