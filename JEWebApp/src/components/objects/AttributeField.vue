<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, getCurrentInstance, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { downloadAttributeFile, type AttributeField, type ExpressionInput, type FileValue } from '../../api/objects'
import {
  descriptionHtml,
  expressionVariables,
  fieldTargets,
  fileSizeText,
  formatTargets,
  jsonProblem,
  MAX_UPLOAD,
  needsValidFrom,
  optionLabel,
  optionValue,
  parseTargets,
  prettyJson,
  targetLabel,
  timeZones,
  tsText,
  unitText,
  type CalendarDraft,
  type Draft,
  type ExpressionDraft,
  type FileDraft,
  type GpsDraft,
} from '../../admin/objects'
import { configForm, STRUCTURED_SCHEMAS } from '../../admin/cleanData'
import { useAuthStore } from '../../stores/auth'
import CleanConfigEditor from './CleanConfigEditor.vue'
import ObjectPickerDialog from './ObjectPickerDialog.vue'

/*
 * One attribute of the generic form (E10.2): the editor chosen by the server (`editor`), label above, description
 * as hint, "gültig ab" for periods and AT_DATE attributes, the time of the current value with the buttons "Verlauf"
 * and "Einheiten". Passwords are write-only ("gesetzt" / "nicht gesetzt" and a new password).
 */

const props = defineProps<{
  field: AttributeField
  objectId: number
  draft: Draft
  validFrom: string
  disabled: boolean
  dirty: boolean
  error?: string | null
  /** the unit of "Value" of the row (limits are entered in it) */
  valueUnit?: string | null
  /** a field of an object being created (E10.4 new channel): no history, units, "gültig ab" or time of the value */
  create?: boolean
  /**
   * tender point 14: a fixed choice list for an object target (the "Connection" of a control point: GET
   * /web/operation/connections); a current value outside the list stays selectable
   */
  choices?: { value: string; label: string }[] | null
}>()

const emit = defineEmits<{
  'update:draft': [draft: Draft]
  'update:validFrom': [value: string]
  history: []
  settings: []
}>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const uid = `obj-f-${Math.random().toString(36).slice(2, 9)}`
const id = (s = 'v') => `${uid}-${s}`

const f = computed(() => props.field)
/* tender point 14: the choices plus the current value when it is not one of them */
const choiceList = computed(() => {
  const list = props.choices ?? []
  const current = text.value.trim()
  return current && !list.some((c) => c.value === current) ? [...list, { value: current, label: current }] : list
})
const ro = computed(() => props.disabled || f.value.readOnly === true)
const text = computed(() => (typeof props.draft === 'string' ? props.draft : ''))
const options = computed(() => f.value.options ?? [])
const zones = computed(() => timeZones())
/* the class descriptions may contain HTML: only a few safe tags survive (descriptionHtml) */
const descHtml = computed(() => descriptionHtml(f.value.description))
const describedBy = computed(() => [f.value.description ? id('d') : '', props.error ? id('e') : ''].filter(Boolean).join(' ') || undefined)
const showUnits = computed(
  () => ['number', 'integer'].includes(f.value.editor) || !!unitText(f.value.inputUnit) || !!unitText(f.value.displayUnit) || !!f.value.inputSampleRate || !!f.value.displaySampleRate,
)
const unitLabel = computed(() => unitText(f.value.displayUnit) || unitText(f.value.inputUnit))

const set = (v: Draft) => emit('update:draft', v)
const setText = (e: Event) => set((e.target as HTMLInputElement).value)

/* ---------- multi selection ---------- */
function toggleOption(value: string, on: boolean) {
  const list = Array.isArray(props.draft) ? [...props.draft] : []
  const next = on ? (list.includes(value) ? list : [...list, value]) : list.filter((x) => x !== value)
  set(next)
}

/* ---------- calendar / gps ---------- */
const cal = computed(() => props.draft as CalendarDraft)
const gps = computed(() => props.draft as GpsDraft)

/* ---------- json ---------- */
const jsonError = computed(() => (f.value.editor === 'json' ? jsonProblem(text.value) : null))
/* limits, gap filling, delta: a form unless the text cannot be shown as one or the user chose "JSON" */
const structurable = computed(() => f.value.editor === 'json' && STRUCTURED_SCHEMAS.includes(f.value.schema ?? ''))
const canStructure = computed(() => structurable.value && configForm(f.value.schema, text.value, locale.value, { step: (n) => String(n) }) != null)
const rawJson = ref(false)
const showForm = computed(() => structurable.value && !rawJson.value && canStructure.value)
function formatJson() {
  if (!jsonError.value) set(prettyJson(text.value))
}

/* ---------- file ---------- */
const fileValue = computed(() => (f.value.value && typeof f.value.value === 'object' ? (f.value.value as FileValue) : null))
const chosen = computed(() => (props.draft as FileDraft)?.file ?? null)
const fileProblem = ref<string | null>(null)
const downloading = ref(false)
const downloadError = ref<string | null>(null)

function onFile(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0] ?? null
  fileProblem.value = null
  if (file && file.size > MAX_UPLOAD) {
    fileProblem.value = t('objects.error.TOO_LARGE')
    input.value = ''
    return
  }
  set({ file })
}

async function download() {
  downloading.value = true
  downloadError.value = null
  try {
    /* the current file: without ts the server sends the latest one */
    const blob = await downloadAttributeFile(auth.http, props.objectId, f.value.name, null)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = fileValue.value?.fileName || f.value.name
    document.body.appendChild(a)
    a.click()
    a.remove()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch {
    downloadError.value = t('objects.downloadFailed')
  } finally {
    downloading.value = false
  }
}

/* ---------- targets ---------- */
/* "Gehe zu": known targets link to the object (only inside the app's router) */
const appRouter = getCurrentInstance()?.appContext.config.globalProperties.$router as { hasRoute?: (name: string) => boolean } | undefined
const canLinkObjects = !!appRouter && typeof appRouter.hasRoute === 'function' && appRouter.hasRoute('adminObjects')
function inputTargetId(inp: ExpressionInput): number | null {
  const id = parseTargets(inp.target ?? '')[0]?.id
  return id != null && Number.isFinite(id) ? id : null
}
const picking = ref<null | { kind: 'field' } | { kind: 'input'; index: number }>(null)
const targetNames = computed(() => {
  const resolved = fieldTargets(f.value)
  return parseTargets(text.value).map((x) => {
    const r = resolved.find((y) => y.id === x.id)
    return { ...x, name: r?.name ? targetLabel(r.name, r.parentName) : null }
  })
})
/* the picker opens at the current target */
const pickerOpen = computed<number | null>(() => {
  const p = picking.value
  if (!p) return null
  const raw = p.kind === 'input' ? (expr.value.inputs[p.index]?.target ?? '') : f.value.editor === 'integer' ? text.value.trim() : text.value
  const id = parseTargets(raw)[0]?.id
  return id != null && Number.isFinite(id) ? id : null
})

function onPick(target: { id: number; name: string; parentName: string | null; attribute: string | null }) {
  const p = picking.value
  picking.value = null
  if (!p) return
  if (p.kind === 'field') {
    if (f.value.editor === 'integer') set(String(target.id))
    else set(formatTargets([{ id: target.id, attribute: f.value.editor === 'attributeTarget' ? target.attribute : null }]))
    return
  }
  const e = expr.value
  const inputs = e.inputs.map((x, i) =>
    i === p.index ? { ...x, target: formatTargets([{ id: target.id, attribute: target.attribute }]), targetName: target.name, targetParentName: target.parentName } : x,
  )
  set({ ...e, inputs })
}

/* ---------- expression ---------- */
const expr = computed(() => props.draft as ExpressionDraft)
/* CalcInputType (the "Input Data Type" dynamic enum of class Input) with the labels the server sends (/i18n) */
const INPUT_TYPES = ['PERIODIC', 'STATIC', 'NON_PERIODIC', 'ASYNC']
const inputTypes = computed<{ value: string; label: string }[]>(() => {
  const sent = f.value.value && typeof f.value.value === 'object' ? (f.value.value as { inputTypes?: unknown }).inputTypes : null
  const list = Array.isArray(sent) && sent.length ? (sent as Parameters<typeof optionValue>[0][]) : INPUT_TYPES
  return list.map((o) => ({ value: optionValue(o), label: optionLabel(o) }))
})
/** Readable name of an input's target: "Parent › Name", else the raw target. */
function inputTargetText(inp: ExpressionInput): string {
  return targetLabel(inp.targetName, inp.targetParentName) || inp.target || ''
}
const unusedInputs = computed(() => {
  if (f.value.editor !== 'expression') return []
  const used = expressionVariables(expr.value.expression)
  return expr.value.inputs.map((i) => i.identifier.trim()).filter((x) => x && !used.includes(x))
})

function setExpr(change: Partial<ExpressionDraft>) {
  set({ ...expr.value, ...change })
}

function setInput(index: number, change: Partial<ExpressionInput>) {
  setExpr({ inputs: expr.value.inputs.map((x, i) => (i === index ? { ...x, ...change } : x)) })
}

function addInput() {
  setExpr({ inputs: [...expr.value.inputs, { id: null, identifier: '', target: null, inputType: 'PERIODIC' }] })
}

function removeInput(index: number) {
  setExpr({ inputs: expr.value.inputs.filter((_, i) => i !== index) })
}
</script>

<template>
  <div class="obj-field" :class="{ 'is-dirty': dirty, 'has-error': !!error }" :data-attribute="f.name">
    <div class="obj-field-head">
      <label :for="id()" :id="id('l')" class="obj-field-label">{{ f.label || f.name }}<span v-if="dirty" class="obj-changed"> · {{ t('objects.changed') }}</span></label>
      <span v-if="!create" class="obj-field-tools">
        <button type="button" class="btn btn-secondary btn-sm" :aria-label="t('objects.historyOf', { name: f.label || f.name })" @click="emit('history')">{{ t('objects.history') }}</button>
        <button v-if="showUnits" type="button" class="btn btn-secondary btn-sm" :aria-label="t('objects.unitsOf', { name: f.label || f.name })" @click="emit('settings')">
          {{ t('objects.units') }}
        </button>
      </span>
    </div>

    <!-- text, enum and similar -->
    <input
      v-if="f.editor === 'text'"
      :id="id()"
      type="text"
      :value="text"
      :readonly="ro"
      :aria-describedby="describedBy"
      @input="setText"
    />
    <textarea v-else-if="f.editor === 'textarea'" :id="id()" rows="4" :value="text" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
    <div v-else-if="f.editor === 'number' || f.editor === 'integer'" class="obj-inline">
      <input :id="id()" type="text" inputmode="decimal" :value="text" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
      <span v-if="unitLabel && f.editor === 'number'" class="muted">{{ unitLabel }}</span>
      <template v-if="f.editor === 'integer' && f.target != null">
        <RouterLink
          v-if="canLinkObjects && targetNames[0]?.name"
          class="obj-target-link"
          :to="{ name: 'adminObjects', params: { id: targetNames[0].id } }"
          :title="t('objects.origin.open', { name: targetNames[0].name })"
          >{{ targetNames[0].name }}</RouterLink
        >
        <span v-else class="muted">{{ targetNames[0]?.name ?? '' }}</span>
        <button v-if="!ro" type="button" class="btn btn-secondary btn-sm" @click="picking = { kind: 'field' }">{{ t('objects.choose') }}</button>
      </template>
    </div>
    <label v-else-if="f.editor === 'boolean'" class="adm-check obj-bool">
      <input :id="id()" type="checkbox" :checked="draft === true" :disabled="ro" :aria-describedby="describedBy" @change="set(($event.target as HTMLInputElement).checked)" />
      {{ draft === true ? t('admin.yes') : t('admin.no') }}
    </label>
    <input v-else-if="f.editor === 'date'" :id="id()" type="date" :value="text" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
    <input v-else-if="f.editor === 'datetime'" :id="id()" type="datetime-local" :value="text" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
    <input v-else-if="f.editor === 'time'" :id="id()" type="time" step="1" :value="text" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
    <template v-else-if="f.editor === 'period'">
      <input :id="id()" type="text" :list="id('periods')" :value="text" placeholder="PT15M" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
      <datalist :id="id('periods')">
        <option v-for="p in ['PT1M', 'PT5M', 'PT15M', 'PT30M', 'PT1H', 'P1D', 'P1W', 'P1M', 'P1Y']" :key="p" :value="p" />
      </datalist>
    </template>
    <template v-else-if="f.editor === 'timezone'">
      <select v-if="zones.length" :id="id()" :value="text" :disabled="ro" :aria-describedby="describedBy" @change="setText">
        <option v-if="text && !zones.includes(text)" :value="text">{{ text }}</option>
        <option v-for="z in zones" :key="z" :value="z">{{ z }}</option>
      </select>
      <input v-else :id="id()" type="text" :value="text" placeholder="Europe/Berlin" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
    </template>
    <template v-else-if="f.editor === 'language'">
      <select v-if="options.length" :id="id()" :value="text" :disabled="ro" :aria-describedby="describedBy" @change="setText">
        <option value="">–</option>
        <option v-for="o in options" :key="optionValue(o)" :value="optionValue(o)">{{ optionLabel(o) }}</option>
      </select>
      <input v-else :id="id()" type="text" :value="text" maxlength="10" placeholder="de" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
    </template>
    <div v-else-if="f.editor === 'calendar'" class="obj-inline" role="group" :aria-labelledby="id('l')">
      <input
        :id="id()"
        type="text"
        maxlength="3"
        :value="cal.country"
        :placeholder="t('objects.field.country')"
        :aria-label="t('objects.field.country')"
        :readonly="ro"
        @input="set({ ...cal, country: ($event.target as HTMLInputElement).value })"
      />
      <input
        type="text"
        :value="cal.state"
        :placeholder="t('objects.field.state')"
        :aria-label="t('objects.field.state')"
        :readonly="ro"
        @input="set({ ...cal, state: ($event.target as HTMLInputElement).value })"
      />
    </div>
    <select v-else-if="['enum', 'dynamicEnum', 'selection'].includes(f.editor) && options.length" :id="id()" :value="text" :disabled="ro" :aria-describedby="describedBy" @change="setText">
      <option value="">–</option>
      <option v-if="text && !options.some((o) => optionValue(o) === text)" :value="text">{{ text }}</option>
      <option v-for="o in options" :key="optionValue(o)" :value="optionValue(o)">{{ optionLabel(o) }}</option>
    </select>
    <input
      v-else-if="f.editor === 'multiSelection' && !options.length"
      :id="id()"
      type="text"
      :value="Array.isArray(draft) ? draft.join(';') : ''"
      placeholder="a;b"
      :readonly="ro"
      :aria-describedby="describedBy"
      @input="set(($event.target as HTMLInputElement).value.split(';').map((x) => x.trim()).filter(Boolean))"
    />
    <fieldset v-else-if="f.editor === 'multiSelection'" :id="id()" class="obj-multi" :aria-labelledby="id('l')" :aria-describedby="describedBy">
      <label v-for="o in options" :key="optionValue(o)" class="adm-check">
        <input
          type="checkbox"
          :checked="Array.isArray(draft) && draft.includes(optionValue(o))"
          :disabled="ro"
          @change="toggleOption(optionValue(o), ($event.target as HTMLInputElement).checked)"
        />
        {{ optionLabel(o) }}
      </label>
      <span v-if="!options.length" class="muted">{{ t('objects.noOptions') }}</span>
    </fieldset>

    <!-- targets -->
    <div v-else-if="f.editor === 'objectTarget' || f.editor === 'attributeTarget'" class="obj-target">
      <div v-if="choices" class="obj-inline">
        <select :id="id()" class="obj-choices" :value="text.trim()" :disabled="ro" :aria-describedby="describedBy" @change="setText">
          <option value="">{{ t('objects.noChoice') }}</option>
          <option v-for="c in choiceList" :key="c.value" :value="c.value">{{ c.label }}</option>
        </select>
      </div>
      <div v-else class="obj-inline">
        <input :id="id()" type="text" :value="text" :placeholder="f.editor === 'attributeTarget' ? '123:Value' : '123'" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
        <button v-if="!ro" type="button" class="btn btn-secondary btn-sm" @click="picking = { kind: 'field' }">{{ t('objects.choose') }}</button>
      </div>
      <p v-if="choices && !choices.length" class="muted">{{ t('operation.noConnections') }}</p>
      <ul v-if="targetNames.length" class="obj-target-names muted">
        <li v-for="(x, i) in targetNames" :key="i">
          <RouterLink
            v-if="canLinkObjects && x.name"
            class="obj-target-link"
            :to="{ name: 'adminObjects', params: { id: x.id } }"
            :title="t('objects.origin.open', { name: x.name })"
            >{{ x.name }}</RouterLink
          ><template v-else>{{ x.name || t('objects.unknownTarget') }}</template> ({{ x.id }}{{ x.attribute ? ' · ' + x.attribute : '' }})
        </li>
      </ul>
    </div>

    <!-- passwords: write-only -->
    <div v-else-if="f.editor === 'password' || f.editor === 'passwordHash'" class="obj-password">
      <p class="obj-secret muted">{{ f.isSet ? t('objects.passwordSet') : t('objects.passwordNotSet') }}</p>
      <label :for="id()" class="obj-sub-label">{{ t('objects.newPassword') }}</label>
      <input :id="id()" type="password" autocomplete="new-password" :value="text" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
    </div>

    <!-- files -->
    <div v-else-if="f.editor === 'file' || f.editor === 'html'" class="obj-file">
      <p class="obj-inline">
        <span v-if="fileValue">{{ fileValue.fileName }} <span class="muted">{{ fileSizeText(fileValue.size, locale) }}</span></span>
        <span v-else class="muted">{{ t('objects.noFile') }}</span>
        <button v-if="fileValue && !fileValue.locked" type="button" class="btn btn-secondary btn-sm" :disabled="downloading" @click="download">{{ t('objects.download') }}</button>
        <span v-else-if="fileValue" class="muted">{{ t('objects.secretFile') }}</span>
      </p>
      <input
        v-if="!ro"
        :id="id()"
        type="file"
        :accept="f.editor === 'html' ? '.html,.htm,text/html' : undefined"
        :aria-describedby="describedBy"
        @change="onFile"
      />
      <p v-if="chosen" class="edit-hint">{{ t('objects.fileChosen', { name: chosen.name }) }}</p>
      <p v-if="fileProblem || downloadError" class="iso-field-error" role="alert">{{ fileProblem || downloadError }}</p>
    </div>

    <!-- GPS -->
    <div v-else-if="f.editor === 'gps'" class="obj-gps" role="group" :aria-labelledby="id('l')">
      <span class="obj-gps-part">
        <label :for="id()" class="obj-sub-label">{{ t('objects.field.lat') }}</label>
        <input :id="id()" type="text" inputmode="decimal" :value="gps.lat" :readonly="ro" @input="set({ ...gps, lat: ($event.target as HTMLInputElement).value })" />
      </span>
      <span class="obj-gps-part">
        <label :for="id('lon')" class="obj-sub-label">{{ t('objects.field.lon') }}</label>
        <input :id="id('lon')" type="text" inputmode="decimal" :value="gps.lon" :readonly="ro" @input="set({ ...gps, lon: ($event.target as HTMLInputElement).value })" />
      </span>
      <span class="obj-gps-part">
        <label :for="id('ele')" class="obj-sub-label">{{ t('objects.field.ele') }}</label>
        <input :id="id('ele')" type="text" inputmode="decimal" :value="gps.ele" :readonly="ro" @input="set({ ...gps, ele: ($event.target as HTMLInputElement).value })" />
      </span>
    </div>

    <!-- JSON configuration: limits, gap filling and delta as form (E10.3), "JSON" shows the raw text -->
    <div v-else-if="f.editor === 'json'" class="obj-json">
      <CleanConfigEditor
        v-if="showForm"
        :schema="f.schema!"
        :text="text"
        :disabled="ro"
        :unit="f.schema === 'limits' ? valueUnit : null"
        :input-id="id()"
        :labelled-by="id('l')"
        :described-by="describedBy"
        @update:text="set"
      />
      <template v-else>
        <textarea :id="id()" rows="10" spellcheck="false" class="obj-code" :value="text" :readonly="ro" :aria-describedby="describedBy" @input="setText" />
        <p v-if="structurable && !canStructure" class="edit-hint">{{ t('objects.clean.noForm') }}</p>
      </template>
      <p class="obj-inline">
        <span v-if="f.schema && !showForm" class="muted">{{ t('objects.schema', { name: f.schema }) }}</span>
        <button v-if="!ro && !showForm" type="button" class="btn btn-secondary btn-sm" :disabled="!!jsonError" @click="formatJson">{{ t('objects.formatJson') }}</button>
        <button
          v-if="structurable"
          type="button"
          class="btn btn-secondary btn-sm"
          :aria-pressed="showForm ? 'false' : 'true'"
          :disabled="!canStructure"
          @click="rawJson = !rawJson"
        >
          {{ t('objects.clean.jsonToggle') }}
        </button>
      </p>
      <p v-if="jsonError" class="iso-field-error" role="alert">{{ t('objects.problem.json', { reason: jsonError }) }}</p>
    </div>

    <!-- calculation expression -->
    <div v-else-if="f.editor === 'expression'" class="obj-expr">
      <textarea :id="id()" rows="3" spellcheck="false" class="obj-code" :value="expr.expression" :readonly="ro" :aria-describedby="describedBy" @input="setExpr({ expression: ($event.target as HTMLTextAreaElement).value })" />
      <p class="edit-hint">{{ t('objects.expressionHint') }}</p>
      <div class="obj-inputs-wrap">
        <table class="mod-table obj-inputs">
          <caption class="obj-inputs-caption">{{ t('objects.inputs') }}</caption>
          <thead>
            <tr>
              <th scope="col" class="obj-input-var">{{ t('objects.field.identifier') }}</th>
              <th scope="col">{{ t('objects.field.inputTarget') }}</th>
              <th scope="col">{{ t('objects.field.inputType') }}</th>
              <th scope="col"><span class="visually-hidden">{{ t('admin.remove') }}</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(inp, i) in expr.inputs" :key="inp.id ?? 'n' + i">
              <td class="obj-input-var">
                <input type="text" :value="inp.identifier" :readonly="ro" :aria-label="t('objects.field.identifier')" @input="setInput(i, { identifier: ($event.target as HTMLInputElement).value })" />
              </td>
              <td>
                <span class="obj-inline obj-input-target">
                  <RouterLink
                    v-if="inp.target && canLinkObjects && inputTargetId(inp) != null"
                    class="obj-target-text obj-target-link"
                    :to="{ name: 'adminObjects', params: { id: inputTargetId(inp)! } }"
                    :title="t('objects.origin.open', { name: inputTargetText(inp) }) + ' (' + inp.target + ')'"
                    >{{ inputTargetText(inp) }}</RouterLink
                  >
                  <span v-else-if="inp.target" class="obj-target-text" :title="inp.target">{{ inputTargetText(inp) }}</span>
                  <span v-else class="muted">{{ t('objects.noTarget') }}</span>
                  <button
                    v-if="!ro"
                    type="button"
                    class="btn btn-secondary btn-sm"
                    :aria-label="t('objects.chooseInputTarget', { name: inp.identifier || '–' })"
                    @click="picking = { kind: 'input', index: i }"
                  >
                    {{ t('objects.choose') }}
                  </button>
                </span>
              </td>
              <td>
                <select :value="inp.inputType ?? ''" :disabled="ro" :aria-label="t('objects.field.inputType')" @change="setInput(i, { inputType: ($event.target as HTMLSelectElement).value })">
                  <option v-if="inp.inputType && !inputTypes.some((x) => x.value === inp.inputType)" :value="inp.inputType">{{ inp.inputType }}</option>
                  <option v-for="x in inputTypes" :key="x.value" :value="x.value">{{ x.label }}</option>
                </select>
              </td>
              <td>
                <button v-if="!ro" type="button" class="btn btn-secondary btn-sm" :aria-label="t('objects.removeInput', { name: inp.identifier })" @click="removeInput(i)">{{ t('admin.remove') }}</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="!expr.inputs.length" class="muted">{{ t('objects.noInputs') }}</p>
      <button v-if="!ro" type="button" class="btn btn-secondary btn-sm" @click="addInput">{{ t('objects.addInput') }}</button>
      <p v-if="unusedInputs.length" class="edit-hint">{{ t('objects.unusedInputs', { names: unusedInputs.join(', ') }) }}</p>
    </div>

    <input v-else :id="id()" type="text" :value="text" :readonly="ro" :aria-describedby="describedBy" @input="setText" />

    <div v-if="needsValidFrom(f) && !ro && !create" class="obj-valid-from">
      <label :for="id('from')" class="obj-sub-label">{{ t('objects.validFrom') }}</label>
      <input :id="id('from')" type="datetime-local" :value="validFrom" @input="emit('update:validFrom', ($event.target as HTMLInputElement).value)" />
      <span class="edit-hint">{{ t('objects.validFromHint') }}</span>
    </div>

    <!-- sanitized by descriptionHtml: only p, br, ul, ol, li, b, i, em, strong, code without attributes -->
    <div v-if="descHtml" :id="id('d')" class="edit-hint obj-desc" v-html="descHtml"></div>
    <p v-if="!create" class="obj-field-meta muted">
      {{ f.ts ? t('objects.since', { time: tsText(f.ts, locale) }) : t('objects.noValue') }}
    </p>
    <p v-if="error" :id="id('e')" class="iso-field-error" role="alert">{{ error }}</p>

    <ObjectPickerDialog
      v-if="picking"
      :title="t('objects.pickTarget')"
      :mode="(picking.kind === 'input' || f.editor === 'attributeTarget') ? 'attribute' : 'object'"
      :open="pickerOpen"
      @pick="onPick"
      @close="picking = null"
    />
  </div>
</template>
