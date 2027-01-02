<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, getCurrentInstance, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadObject, setCalculationOutput, uploadAttributeFile, writeAttribute, type AttributeField as Field, type ObjectDetail, type TreeNode } from '../../api/objects'
import { draftValue, initialDraft, isDraftDirty, isObjectDetail, nodeName, objectErrorText, tsText, unitText, validFromIso, type Draft } from '../../admin/objects'
import { CLEAN_DATA_CLASS, formSections, pathText, RECALC_CLASSES } from '../../admin/cleanData'
import { useBusy, writeErrorKind } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import RowAlarmSettingsDialog from '../alarms/RowAlarmSettingsDialog.vue'
import AttributeField from './AttributeField.vue'
import AttributeHistory from './AttributeHistory.vue'
import AttributeSettingsDialog from './AttributeSettingsDialog.vue'
import BulkDialog from './BulkDialog.vue'
import ObjectPickerDialog from './ObjectPickerDialog.vue'
import PlanMediaEditor from './PlanMediaEditor.vue'
import RecalcDialog from './RecalcDialog.vue'
import TargetsEditor from './TargetsEditor.vue'
import { parsePlanMedia } from '../../co2/planMedia'
import { loadConnections } from '../../api/operation'
import { connectionChoices, isConnectionField, CONTROL_POINT_CLASS } from '../../operation/operation'

/*
 * Generic attribute form of one object (E10.2, GET /web/admin/objects/{id}): all attributes in the order of the class,
 * one editor each. "Speichern" writes only the changed attributes, one request each with the version of that field
 * (a 409 means the field changed meanwhile; the form reloads and keeps the input), files are uploaded; problems and
 * refusals are shown at the attribute. A link shows its target's attributes (`attributesOf`, writes go there).
 * E10.3: Clean Data in sections (Allgemein, Grenzwerte, Delta-Prüfung, Lückenfüllung, Alarm, Weitere Eigenschaften),
 * the output of a calculation, the "Stand" of data rows, and "Neu berechnen …" / "Massenänderung …" in the head.
 * E10.4: "Quelle: <channel> (<data source>)" of Data / String Data rows and "CSV importieren …" for Data rows.
 * R17: "Targets" of Data / Clean Data rows in an own editor (saved on its own), "Custom Medium" of action plans as a
 * table with "Datenmedium" and the CO₂ factor (a factor of the site table read-only).
 */

const props = defineProps<{ objectId: number }>()
const emit = defineEmits<{ loaded: [detail: ObjectDetail]; dirty: [dirty: boolean]; gone: [] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()

const detail = shallowRef<ObjectDetail | null>(null)
const state = ref<'loading' | 'ready' | 'error' | 'notFound'>('loading')
const drafts = ref<Record<string, Draft>>({})
const validFrom = ref<Record<string, string>>({})
const errors = ref<Record<string, string>>({})
const info = ref<string | null>(null)
const error = ref<string | null>(null)
const history = shallowRef<Field | null>(null)
const settings = shallowRef<Field | null>(null)

const fields = computed(() => detail.value?.attributes ?? [])
/* "Decimal Places" of a data row: the history shows its numbers with that many decimals */
const decimals = computed<number | null>(() => {
  const v = fields.value.find((f) => f.name === 'Decimal Places')?.value
  const n = typeof v === 'number' ? v : typeof v === 'string' && v.trim() !== '' ? Number(v) : NaN
  return Number.isInteger(n) && n >= 0 ? n : null
})
const linkGone = computed(() => detail.value?.object.isLink === true && detail.value.object.link?.deleted === true)
const linkMissing = computed(() => detail.value?.object.isLink === true && !detail.value.object.link)
/* a link edits its target: the fields carry the target's right (readOnly) */
const canWriteObject = computed(() => (detail.value?.attributesOf ? fields.value.some((f) => !f.readOnly) : detail.value?.canWrite === true))
/*
 * the form is editable when the object is, or (finer site roles: "Konfiguration" without write on the row) when some
 * fields are: the server marks each field readOnly, e.g. the settings of a row editable and "Value" not
 */
const canWrite = computed(() => canWriteObject.value || fields.value.some((f) => f.readOnly === false))
const dirtyNames = computed(() => fields.value.filter((f) => drafts.value[f.name] !== undefined && isDraftDirty(f, drafts.value[f.name], locale.value)).map((f) => f.name))
const dirty = computed(() => dirtyNames.value.length > 0)

/* ---------- E10.3: class, sections, progress, recalculation, bulk changes ---------- */
/** the class whose attributes are shown (a link: its target's) */
const className = computed(() => {
  const d = detail.value
  if (!d) return null
  return d.object.isLink ? (d.attributesOf?.jevisClass ?? d.object.link?.jevisClass ?? null) : d.object.jevisClass
})
/** the object the attributes belong to (a link: its target) */
const ownerId = computed(() => detail.value?.attributesOf?.id ?? props.objectId)
const sections = computed(() => formSections(className.value, fields.value))
const valueUnit = computed(() => {
  const v = fields.value.find((f) => f.name === 'Value')
  return v ? unitText(v.displayUnit) || unitText(v.inputUnit) || null : null
})
const progress = computed(() => detail.value?.progress ?? null)
/* "Konfiguration" (edit) without write on the row may recalculate too: the preview marks the rows it may not reset */
const canRecalc = computed(() => RECALC_CLASSES.includes(className.value ?? '') && canWrite.value && !linkGone.value && !linkMissing.value)
const canBulk = computed(() => !!detail.value && !detail.value.object.isLink && detail.value.object.hasChildren)
const recalcOpen = ref(false)
const bulkOpen = ref(false)
const alarmOpen = ref(false)
const isSectioned = (key: string) => !!key && key !== 'calcMain' && key !== 'calcRest'

/* E10.4: the sources of a data row and the CSV import (links only inside the app's router) */
const appRouter = getCurrentInstance()?.appContext.config.globalProperties.$router as { hasRoute?: (name: string) => boolean } | undefined
const hasRoute = (name: string) => !!appRouter && typeof appRouter.hasRoute === 'function' && appRouter.hasRoute(name)
const hasRouter = hasRoute('adminObjects') && hasRoute('adminDataSources')
const sources = computed(() => (Array.isArray(detail.value?.sources) ? detail.value!.sources! : []))
/* origin of a row: the calculations writing into it and the calculations using it (links like the Control Center's "Gehe zu") */
const canLinkObjects = hasRoute('adminObjects')
const calculatedBy = computed(() => (Array.isArray(detail.value?.calculatedBy) ? detail.value!.calculatedBy! : []))
const usedIn = computed(() => (Array.isArray(detail.value?.usedIn) ? detail.value!.usedIn! : []))
const canImport = computed(() => hasRoute('adminImport') && className.value === 'Data' && canWriteObject.value && !linkGone.value && !linkMissing.value)

/* ---------- R17: targets and action plan media ---------- */
const TARGET_CLASSES = ['Data', CLEAN_DATA_CLASS]
const PLAN_CLASS = 'Action Plan v2'
const rawMedia = ref(false)
const isTargets = (f: Field) => f.name === 'Targets' && TARGET_CLASSES.includes(className.value ?? '') && !linkGone.value && !linkMissing.value
const isPlanMedia = (f: Field) =>
  f.name === 'Custom Medium' && className.value === PLAN_CLASS && !rawMedia.value && typeof drafts.value[f.name] === 'string' && parsePlanMedia(drafts.value[f.name] as string) !== null

function onRecalcFromBulk() {
  bulkOpen.value = false
  recalcOpen.value = true
}

/* the output of a calculation (its first Output child) */
const calc = computed(() => detail.value?.calculation ?? null)
const canSetOutput = computed(() => !!calc.value && calc.value.canWrite !== false && canWriteObject.value)
const outputPick = ref<null | 'target' | 'directory'>(null)
const outputInfo = ref<string | null>(null)
const outputError = ref<string | null>(null)
const canCreateIn = (n: TreeNode) => n.canCreate

async function setOutput(body: { target: string } | { createIn: number }) {
  outputPick.value = null
  outputInfo.value = null
  outputError.value = null
  if (!detail.value) return
  const version = detail.value.version
  await run(async () => {
    try {
      const answer = await setCalculationOutput(auth.http, ownerId.value, { ...body, version })
      const keep = new Set(dirtyNames.value)
      if (isObjectDetail(answer)) take(answer, keep)
      else await load(keep)
      outputInfo.value = 'createIn' in body ? t('objects.calc.created') : t('objects.calc.outputSet')
    } catch (e) {
      outputError.value = objectErrorText(e, t)
    }
  })
}

function onOutputPick(target: { id: number; attribute: string | null }) {
  if (outputPick.value === 'directory') void setOutput({ createIn: target.id })
  else void setOutput({ target: target.attribute ? `${target.id}:${target.attribute}` : String(target.id) })
}
watch(dirty, (d) => emit('dirty', d), { immediate: true })

/*
 * Tender point 14: "Connection" of a control point chooses from the OPC UA servers, MQTT brokers and Modbus masters the
 * user can read (GET /web/operation/connections, all sites: the data sources often lie at the organisation, the
 * points at a building). Without an answer the field stays the generic object target.
 */
const connections = shallowRef<{ value: string; label: string }[] | null>(null)
let connectionsSeq = 0
watch(
  className,
  async (cls) => {
    const mine = ++connectionsSeq
    connections.value = null
    if (cls !== CONTROL_POINT_CLASS) return
    try {
      const answer = await loadConnections(auth.http, null, locale.value)
      if (mine === connectionsSeq) connections.value = connectionChoices(answer)
    } catch {
      /* the generic object target stays */
    }
  },
  { immediate: true },
)
const choicesOf = (f: Field) => (isConnectionField(className.value, f.name) ? connections.value : null)

/** Takes an object state; drafts of `keep` stay (unsaved input). */
function take(d: ObjectDetail, keep: ReadonlySet<string> = new Set()) {
  detail.value = d
  const next: Record<string, Draft> = {}
  for (const f of d.attributes) next[f.name] = keep.has(f.name) && drafts.value[f.name] !== undefined ? drafts.value[f.name] : initialDraft(f, locale.value)
  drafts.value = next
  const from: Record<string, string> = {}
  for (const name of keep) if (validFrom.value[name]) from[name] = validFrom.value[name]
  validFrom.value = from
  emit('loaded', d)
}

async function load(keep: ReadonlySet<string> = new Set()) {
  if (!detail.value) state.value = 'loading'
  try {
    const d = await loadObject(auth.http, props.objectId)
    take(d, keep)
    state.value = 'ready'
  } catch (e) {
    if (writeErrorKind(e) === 'notFound' || writeErrorKind(e) === 'forbidden') {
      state.value = 'notFound'
      emit('gone')
    } else if (!detail.value) state.value = 'error'
  }
}

onMounted(() => load())

function setDraft(name: string, v: Draft) {
  drafts.value = { ...drafts.value, [name]: v }
  if (errors.value[name]) {
    const e = { ...errors.value }
    delete e[name]
    errors.value = e
  }
  info.value = null
}

function setValidFrom(name: string, v: string) {
  validFrom.value = { ...validFrom.value, [name]: v }
}

function reset() {
  if (detail.value) take(detail.value)
  errors.value = {}
  error.value = null
}

async function save() {
  if (!detail.value) return
  info.value = null
  error.value = null
  const problems: Record<string, string> = {}
  const writes: { field: Field; value: unknown; from: string | null }[] = []
  for (const name of dirtyNames.value) {
    const field = fields.value.find((f) => f.name === name)!
    const conv = draftValue(field, drafts.value[name], locale.value)
    const from = validFromIso(validFrom.value[name] ?? '')
    if ('problem' in conv) problems[name] = t(conv.problem, conv.values ?? {})
    else if (from === undefined) problems[name] = t('objects.problem.validFrom')
    else writes.push({ field, value: conv.value, from })
  }
  errors.value = problems
  if (Object.keys(problems).length) {
    error.value = t('objects.checkFields')
    return
  }
  await run(async () => {
    const id = props.objectId
    const failed = new Set<string>()
    const failedErrors: Record<string, string> = {}
    for (const w of writes) {
      try {
        if (w.value instanceof Blob) await uploadAttributeFile(auth.http, id, w.field.name, w.value, (w.value as File).name || w.field.name, w.from)
        else await writeAttribute(auth.http, id, w.field.name, { value: w.value, from: w.from, version: w.field.version ?? null })
      } catch (e) {
        failed.add(w.field.name)
        failedErrors[w.field.name] = objectErrorText(e, t)
      }
    }
    await load(failed)
    errors.value = failedErrors
    if (failed.size) error.value = t('objects.saveFailed', { n: failed.size }, failed.size)
    else info.value = t('objects.saved', { n: writes.length }, writes.length)
  })
}

function onHistoryChanged() {
  void load(new Set(dirtyNames.value))
}

defineExpose({ dirty, reload: () => load(new Set(dirtyNames.value)), reset })
</script>

<template>
  <div class="obj-form">
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
    <p v-else-if="state === 'notFound'" class="alert alert-error" role="alert">{{ t('objects.notFound') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('modules.loadError') }} <button type="button" class="btn-link" @click="load()">{{ t('modules.retry') }}</button>
    </p>
    <template v-else-if="detail">
      <header class="obj-form-head">
        <div class="obj-form-top">
          <h2>{{ nodeName(detail.object) }}</h2>
          <!-- the actions of the object (the page's toolbar), sticky with the name while the form scrolls -->
          <slot name="actions" />
          <span v-if="canRecalc || canBulk || canImport" class="adm-actions obj-form-extra">
            <button v-if="canRecalc" type="button" class="btn btn-secondary" data-action="recalc" :disabled="busy" @click="recalcOpen = true">{{ t('objects.recalc.button') }}</button>
            <button v-if="canBulk" type="button" class="btn btn-secondary" data-action="bulk" :disabled="busy" @click="bulkOpen = true">{{ t('objects.bulk.button') }}</button>
            <RouterLink v-if="canImport" :to="{ name: 'adminImport', query: { row: String(ownerId) } }" class="btn btn-secondary" data-action="import">{{ t('csvImport.fromRow') }}</RouterLink>
          </span>
        </div>
        <dl class="edit-facts obj-facts">
          <dt>{{ t('objects.col.class') }}</dt>
          <dd>{{ detail.object.classLabel || detail.object.jevisClass }}</dd>
          <dt>{{ t('objects.col.id') }}</dt>
          <dd>{{ detail.object.id }}</dd>
          <template v-if="detail.object.parent">
            <dt>{{ t('objects.col.parent') }}</dt>
            <dd>{{ detail.object.parent.name }}</dd>
          </template>
          <template v-if="progress">
            <dt>{{ t('objects.progressLast') }}</dt>
            <dd class="obj-progress-last">{{ progress.last ? tsText(progress.last, locale) : t('objects.noValue') }}</dd>
            <template v-if="className === CLEAN_DATA_CLASS">
              <dt>{{ t('objects.progressRaw') }}</dt>
              <dd class="obj-progress-raw">{{ progress.raw ? tsText(progress.raw, locale) : t('objects.noValue') }}</dd>
            </template>
          </template>
          <template v-if="sources.length">
            <dt>{{ t('datasources.sourceLabel') }}</dt>
            <dd class="obj-sources">
              <span v-for="src in sources" :key="src.id + '-' + (src.attribute ?? '')" class="obj-source">
                <RouterLink v-if="hasRouter" :to="{ name: 'adminObjects', params: { id: src.id } }">{{ src.name }}</RouterLink>
                <template v-else>{{ src.name }}</template>
                <template v-if="src.dataSource">
                  (<RouterLink v-if="hasRouter" :to="{ name: 'adminDataSources', params: { id: src.dataSource.id } }">{{ src.dataSource.name }}</RouterLink
                  ><template v-else>{{ src.dataSource.name }}</template>)
                </template>
                <span v-if="src.attribute && src.attribute !== 'Value'" class="muted"> · {{ src.attribute }}</span>
              </span>
            </dd>
          </template>
          <template v-if="calculatedBy.length">
            <dt>{{ t('objects.origin.calculatedBy') }}</dt>
            <dd class="obj-calculated-by">
              <span v-for="c in calculatedBy" :key="c.id" class="obj-calc-link">
                <RouterLink v-if="canLinkObjects" :to="{ name: 'adminObjects', params: { id: c.id } }" :title="pathText(c.path ?? [])">{{ c.name }}</RouterLink>
                <template v-else>{{ c.name }}</template>
                <span v-if="c.via" class="muted">{{ ' · ' + t('objects.origin.via', { name: c.via.name }) }}</span>
              </span>
            </dd>
          </template>
          <template v-if="usedIn.length">
            <dt>{{ t('objects.origin.usedIn') }}</dt>
            <dd class="obj-used-in">
              <span v-for="(c, i) in usedIn" :key="c.id + '-' + i" class="obj-calc-link">
                <RouterLink v-if="canLinkObjects" :to="{ name: 'adminObjects', params: { id: c.id } }" :title="pathText(c.path ?? [])">{{ c.name }}</RouterLink>
                <template v-else>{{ c.name }}</template>
                <span v-if="c.variable" class="muted">{{ ' ' + t('objects.origin.variable', { name: c.variable }) }}</span>
                <span v-if="c.via" class="muted">{{ ' · ' + t('objects.origin.via', { name: c.via.name }) }}</span>
              </span>
            </dd>
          </template>
        </dl>
        <p v-if="linkGone" class="obj-link-note is-gone" role="note">
          {{ t('objects.linkTargetDeleted', { name: detail.object.link!.name, id: detail.object.link!.id }) }}
        </p>
        <p v-else-if="linkMissing" class="obj-link-note is-gone" role="note">{{ t('objects.linkTargetMissing') }}</p>
        <p v-else-if="detail.object.isLink && detail.object.link" class="obj-link-note" role="note">
          {{ t('objects.linkTo', { name: detail.object.link.name, id: detail.object.link.id }) }}
        </p>
        <p v-if="!canWrite && !linkGone && !linkMissing" class="muted">{{ t('objects.readOnly') }}</p>
      </header>

      <form class="obj-attrs" novalidate :aria-label="t('objects.attributes')" @submit.prevent="save">
        <p v-if="!fields.length && !linkGone && !linkMissing" class="muted">{{ t('objects.noAttributes') }}</p>
        <component
          :is="isSectioned(s.key) ? 'fieldset' : 'div'"
          v-for="s in sections"
          :key="s.key || 'all'"
          class="obj-section"
          :class="s.key ? 'obj-section-' + s.key : null"
          :data-section="s.key || undefined"
        >
          <legend v-if="isSectioned(s.key)">{{ t('objects.section.' + s.key) }}</legend>
          <!-- the output of a calculation (first Output child) -->
          <template v-if="s.key === 'calcOutput'">
            <p v-if="calc?.output" class="obj-calc-output">
              <RouterLink v-if="canLinkObjects" :to="{ name: 'adminObjects', params: { id: calc.output.id } }">{{ calc.output.name }}</RouterLink
              ><template v-else>{{ calc.output.name }}</template> <span class="muted">({{ calc.output.id }}{{ calc.output.attribute ? ' · ' + calc.output.attribute : '' }})</span>
              <span v-if="pathText(calc.output.path)" class="muted obj-recalc-path">{{ pathText(calc.output.path) }}</span>
            </p>
            <p v-else class="muted obj-calc-output">{{ t('objects.calc.noOutput') }}</p>
            <p v-if="(calc?.outputs ?? 0) > 1" class="edit-hint" role="note">{{ t('objects.calc.moreOutputs', { n: calc?.outputs }) }}</p>
            <p v-if="canSetOutput" class="obj-inline">
              <button type="button" class="btn btn-secondary btn-sm" data-action="output" :disabled="busy" @click="outputPick = 'target'">{{ t('objects.choose') }}</button>
              <button type="button" class="btn btn-secondary btn-sm" data-action="output-new" :disabled="busy" @click="outputPick = 'directory'">{{ t('objects.calc.createRow') }}</button>
            </p>
            <p v-if="outputInfo" class="alert alert-ok edit-result" role="status">{{ outputInfo }}</p>
            <p v-if="outputError" class="alert alert-error" role="alert">{{ outputError }}</p>
          </template>
          <template v-for="f in s.fields" :key="f.name">
            <TargetsEditor v-if="isTargets(f)" :row-id="ownerId" :row-name="nodeName(detail.object)" :can-write="canWrite && f.readOnly !== true" @saved="onHistoryChanged" />
            <template v-else-if="isPlanMedia(f)">
              <PlanMediaEditor
                :plan-id="ownerId"
                :draft="drafts[f.name] as string"
                :disabled="!canWrite || busy || f.readOnly === true"
                @update:draft="setDraft(f.name, $event)"
                @raw="rawMedia = true"
              />
              <p v-if="errors[f.name]" class="alert alert-error" role="alert">{{ errors[f.name] }}</p>
            </template>
            <AttributeField
              v-else
              :field="f"
              :object-id="objectId"
              :draft="drafts[f.name]"
              :valid-from="validFrom[f.name] ?? ''"
              :disabled="!canWrite || busy"
              :dirty="dirtyNames.includes(f.name)"
              :error="errors[f.name]"
              :value-unit="valueUnit"
              :choices="choicesOf(f)"
              @update:draft="setDraft(f.name, $event)"
              @update:valid-from="setValidFrom(f.name, $event)"
              @history="history = f"
              @settings="settings = f"
            />
          </template>
          <p v-if="s.key === 'alarm'" class="obj-inline obj-alarm-link">
            <button type="button" class="btn btn-secondary btn-sm" data-action="alarm" @click="alarmOpen = true">{{ t('objects.clean.alarmSettings') }}</button>
            <span class="edit-hint">{{ t('objects.clean.alarmHint') }}</span>
          </p>
        </component>
        <div v-if="canWrite && fields.length" class="obj-form-foot">
          <p v-if="info" class="alert alert-ok edit-result" role="status">{{ info }}</p>
          <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
          <div class="edit-actions">
            <button type="button" class="btn btn-secondary" :disabled="busy || !dirty" @click="reset">{{ t('objects.discard') }}</button>
            <button type="submit" class="btn btn-primary" :disabled="busy || !dirty">{{ busy ? t('edit.saving') : t('edit.save') }}</button>
          </div>
        </div>
      </form>
    </template>

    <AttributeHistory
      v-if="history && detail"
      :object-id="objectId"
      :field="history"
      :version="history.version ?? null"
      :can-write="canWrite && history.readOnly !== true"
      :can-delete="detail.canDelete"
      :decimals="decimals"
      @close="history = null"
      @changed="onHistoryChanged"
    />
    <AttributeSettingsDialog
      v-if="settings && detail"
      :object-id="objectId"
      :field="settings"
      :can-write="canWrite && settings.readOnly !== true"
      @close="settings = null"
      @saved="settings = null; onHistoryChanged()"
    />
    <RecalcDialog v-if="recalcOpen && detail" :object-id="ownerId" :name="nodeName(detail.object)" @close="recalcOpen = false" @done="onHistoryChanged" />
    <BulkDialog
      v-if="bulkOpen && detail"
      :object-id="objectId"
      :name="nodeName(detail.object)"
      :can-recalc="canRecalc"
      @close="bulkOpen = false"
      @done="onHistoryChanged"
      @recalc="onRecalcFromBulk"
    />
    <RowAlarmSettingsDialog v-if="alarmOpen && detail" :row-id="ownerId" :row-name="nodeName(detail.object)" @close="alarmOpen = false" @saved="onHistoryChanged" />
    <ObjectPickerDialog
      v-if="outputPick"
      :title="outputPick === 'directory' ? t('objects.calc.pickDirectory') : t('objects.calc.pickOutput')"
      :mode="outputPick === 'directory' ? 'object' : 'attribute'"
      :open="outputPick === 'target' ? (calc?.output?.id ?? null) : (detail?.object.parent?.id ?? null)"
      :pickable="outputPick === 'directory' ? canCreateIn : undefined"
      :hint="outputPick === 'directory' ? t('objects.calc.createHint') : null"
      @pick="onOutputPick"
      @close="outputPick = null"
    />
  </div>
</template>
