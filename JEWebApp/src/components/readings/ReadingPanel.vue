<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, inject, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { matchedRouteKey, onBeforeRouteLeave } from 'vue-router'
import {
  MAX_PHOTO_BYTES,
  NOTE_MAX,
  readingWarnings,
  saveReading,
  uploadReadingPhoto,
  type ExpectedRange,
  type ReadingMeter,
  type ReadingRegister,
  type SavedReading,
} from '../../api/readings'
import { browserTimeZone } from '../../analysis/settings'
import { useBusy, writeErrorText } from '../../edit/edit'
import { toEntryInput } from '../../edit/entry'
import { outsideExpected, parseNumber } from '../../readings/expected'
import {
  canRead,
  defaultReadingInput,
  expectedAt,
  formatRange,
  formatReading,
  formatReadingTime,
  noteProblem,
  readingInputMode,
  readingTimestamp,
  userNote,
  type ReadingSavedEvent,
} from '../../readings/readings'
import { canReadRegister, prefixedWarnings, registerEntries, registerKey, registerLabel, registerMeter, registersOf } from '../../readings/registers'
import { mediumLabel } from '../../registers/format'
import { useAuthStore } from '../../stores/auth'
import { isReasonRequired, overwriteConflict, reasonField, reasonOk } from '../../corrections/corrections'
import CorrectionReason from '../corrections/CorrectionReason.vue'
import RowAlarmSettingsDialog from '../alarms/RowAlarmSettingsDialog.vue'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EditDialog from '../edit/EditDialog.vue'
import MediumIcon from '../registers/MediumIcon.vue'
import DueBadge from './DueBadge.vue'
import ReadingPhoto from './ReadingPhoto.vue'
import '../../styles/edit.css'
import '../../styles/isoEdit.css'
import '../../styles/registersEdit.css'
import '../../styles/readings.css'

/*
 * Entry panel of a meter (E8.1): the last readings, the time (date or date-time by the row's mode, prefilled with the
 * suggestion or now), the reading (with "," or "."), the expected value and range at the chosen time, a note and a
 * photo (uploaded after the reading was saved). Plausibility warnings of the server (409) are confirmed with
 * "Trotzdem speichern" as in E1. "Speichern & weiter" asks the page to open the next due meter. Closing or leaving
 * the page with unsaved input asks first. Side panel on wide screens, full-width sheet on phones.
 * E8.5 correction mode (`correction`): the time is fixed to the reviewed sample's timestamp (sent as listed), the old
 * value, the previous value and the server's expected range are shown, and the reading is saved with `confirm`.
 * E7: "Alarmeinstellungen" opens the limits and alarm rules of the meter's data row.
 * R05: a meter with registers gets one input per read register (expected value, range and last reading each) for
 * one time and note; "Speichern" writes each filled register (one POST with its row), the plausibility warnings of
 * all registers are confirmed together and only the registers not saved yet are sent again. The photo is uploaded
 * once. Registers that are not read (flow, temperature) are listed with their last value.
 */

export interface ReadingCorrection {
  /** ISO with offset, as listed by the review */
  timestamp: string
  value: number | string | null
  previous: { timestamp: string; value: number | string | null } | null
  expected: ExpectedRange | null
  /** R05: the register row of the reviewed sample (sent as `row`), absent for the main register */
  row?: number | null
}

const props = defineProps<{ meter: ReadingMeter; nextName?: string | null; correction?: ReadingCorrection | null }>()
const emit = defineEmits<{ close: []; saved: [event: ReadingSavedEvent]; exchange: []; changed: [] }>()

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `rd-panel-${Math.random().toString(36).slice(2, 9)}`
const id = (suffix: string) => `${uid}-${suffix}`

/* R05: registers (not in correction mode, which writes one sample of one row) */
const registers = computed(() => (props.correction ? [] : registersOf(props.meter)))
const multi = computed(() => registers.value.length > 0)
const readRegs = computed(() => registers.value.filter((r) => r.read))
const shownRegs = computed(() => registers.value.filter((r) => !r.read))
/* the meter's row; a meter with registers whose main row is unusable takes the time mode of its first read register */
const row = computed(() => props.meter.row ?? (multi.value ? (readRegs.value.find((r) => r.row)?.row ?? null) : null))
/** E7: the alarm settings of the meter's data row are open */
const alarmOpen = ref(false)
/* a correction writes the reviewed row only */
const readable = computed(() => (props.correction ? canRead({ row: props.meter.row, problem: props.meter.problem }) : canRead(props.meter)))
const unit = computed(() => row.value?.unit || '')
const inputMode = computed(() => readingInputMode(row.value?.mode))
const inputType = computed(() => (inputMode.value === 'DAY' ? 'date' : 'datetime-local'))

/* ---- form ---- */
const fixed = computed(() => props.correction ?? null)
const initialWhen = props.correction
  ? toEntryInput(props.correction.timestamp, inputMode.value, row.value?.timeZone)
  : defaultReadingInput(props.meter, Date.now())
const when = ref(initialWhen)
const value = ref('')
const note = ref('')
const photo = ref<File | null>(null)
const photoUrl = ref<string | null>(null)
const warnings = ref<string[]>([])
/* R11: an existing reading is overwritten (always in correction mode): "Grund der Korrektur" is required */
const reasonNeeded = ref(!!props.correction)
const reason = ref('')
const reasonMissing = computed(() => reasonNeeded.value && !reasonOk(reason.value))
const pendingNext = ref(false)
const error = ref<string | null>(null)
const problems = ref<{ when?: string; value?: string; note?: string; photo?: string }>({})
/* saved, but the photo upload failed: retry or go on without */
const photoFailed = ref<{ result: SavedReading; next: boolean; count?: number } | null>(null)

/* ---- R05: one input per read register ---- */
const regValues = ref<Record<string, string>>({})
const regProblems = ref<Record<string, string>>({})
/* registers saved in this panel (not sent again after warnings), in save order */
const regSaved = ref<{ key: string; register: ReadingRegister; result: SavedReading }[]>([])
const regKey = (r: ReadingRegister) => registerKey(r, readRegs.value.indexOf(r))
const regId = (r: ReadingRegister) => id('reg-' + regKey(r))
const isSaved = (r: ReadingRegister) => regSaved.value.some((s) => s.key === regKey(r))
const regMeter = (r: ReadingRegister) => registerMeter(props.meter, r)
const regExpected = (r: ReadingRegister) => expectedAt(regMeter(r), when.value)
function regWarn(r: ReadingRegister): 'below' | 'outside' | null {
  const n = parseNumber(regValues.value[regKey(r)])
  if (n == null) return null
  const lastValue = r.readings?.[0]?.value
  if (r.row?.counter && typeof lastValue === 'number' && n < lastValue) return 'below'
  return outsideExpected(n, regExpected(r)) ? 'outside' : null
}
function regProblemText(r: ReadingRegister): string {
  if (r.row && !r.row.canEnter) return t('readings.problem.NO_RIGHT')
  const p = r.problem ?? 'NO_TARGET'
  return te('readings.problem.' + p) ? t('readings.problem.' + p) : t('readings.problem.NO_TARGET')
}
function onRegInput(r: ReadingRegister, e: Event) {
  const key = regKey(r)
  regValues.value = { ...regValues.value, [key]: (e.target as HTMLInputElement).value }
  if (regProblems.value[key]) {
    const next = { ...regProblems.value }
    delete next[key]
    regProblems.value = next
  }
  changed()
}
const anyRegValue = computed(() => Object.entries(regValues.value).some(([k, v]) => v.trim() !== '' && !regSaved.value.some((s) => s.key === k)))
const firstReadable = computed(() => readRegs.value.find(canReadRegister) ?? null)

const dirty = computed(
  () => !photoFailed.value && (value.value.trim() !== '' || anyRegValue.value || note.value.trim() !== '' || photo.value !== null || when.value !== initialWhen),
)

/* ---- expected value at the chosen time ---- */
/* a correction uses the server's expectation from the samples before the reviewed one (the list has the wrong value) */
const expected = computed(() => (fixed.value ? fixed.value.expected : expectedAt(props.meter, when.value)))
const parsed = computed(() => parseNumber(value.value))
const outside = computed(() => parsed.value != null && outsideExpected(parsed.value, expected.value))
const last = computed(() => (fixed.value ? fixed.value.previous : (props.meter.readings[0] ?? null)))
const belowLast = computed(() => !!row.value?.counter && parsed.value != null && typeof last.value?.value === 'number' && parsed.value < last.value.value)
const expectedNone = computed(() => {
  if (!row.value) return ''
  if (!row.value.counter && !row.value.period) return t('readings.expected.noPeriod')
  return t('readings.expected.none')
})
const timeHint = computed(() => (te('entry.modeHint.' + (row.value?.mode ?? '')) ? t('entry.modeHint.' + row.value!.mode) : t('entry.modeHint.SPECIFIC_DATETIME')))
const otherZone = computed(() => {
  const zone = row.value?.timeZone
  return zone && zone !== browserTimeZone() ? zone : null
})

const facts = computed(() =>
  [
    { key: 'location', label: t('readings.col.location'), value: props.meter.location },
    { key: 'serial', label: t('readings.col.serial'), value: props.meter.serialNumber },
    { key: 'point', label: t('readings.col.meterPoint'), value: props.meter.meterPoint },
    { key: 'row', label: t('entry.row'), value: row.value?.name ?? null },
  ].filter((f) => !!f.value),
)
const kind = computed(() => mediumLabel(props.meter, (k) => t(k), (k) => te(k)))
const problemText = computed(() => {
  if (row.value && !row.value.canEnter) return t('readings.problem.NO_RIGHT')
  const p = props.meter.problem ?? 'NO_TARGET'
  return te('readings.problem.' + p) ? t('readings.problem.' + p) : t('readings.problem.NO_TARGET')
})

function changed(field?: keyof typeof problems.value) {
  /* a changed input needs a new plausibility check */
  warnings.value = []
  reasonNeeded.value = !!props.correction
  error.value = null
  if (field && problems.value[field]) {
    const next = { ...problems.value }
    delete next[field]
    problems.value = next
  }
}

/* ---- photo ---- */
const fileInput = ref<HTMLInputElement | null>(null)

function releasePhoto() {
  if (photoUrl.value && typeof URL.revokeObjectURL === 'function') URL.revokeObjectURL(photoUrl.value)
  photoUrl.value = null
}

function onPhoto(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0] ?? null
  input.value = ''
  changed('photo')
  if (!file) return
  if (file.type && !file.type.startsWith('image/')) {
    problems.value = { ...problems.value, photo: t('readings.photo.notImage') }
    return
  }
  if (file.size > MAX_PHOTO_BYTES) {
    problems.value = { ...problems.value, photo: t('readings.photo.tooLarge') }
    return
  }
  releasePhoto()
  photo.value = file
  photoUrl.value = typeof URL.createObjectURL === 'function' ? URL.createObjectURL(file) : null
}

function removePhoto() {
  releasePhoto()
  photo.value = null
  changed('photo')
}

/* ---- save ---- */
async function save(confirm: boolean, next: boolean) {
  error.value = null
  const r = row.value
  if (!r || !readable.value) return
  if (multi.value) return saveRegisters(confirm, next)
  const found: typeof problems.value = {}
  /* a correction is written at exactly the listed timestamp and confirmed (the user reviewed the value) */
  const timestamp = fixed.value ? fixed.value.timestamp : readingTimestamp(when.value, r.mode)
  if (fixed.value) {
    confirm = true
    next = false
  }
  if (!timestamp) found.when = t('entry.timeRequired')
  if (reasonMissing.value) {
    error.value = t('corrections.reason.required')
    return
  }
  const number = parsed.value
  if (number == null) found.value = t('entry.valueRequired')
  const np = noteProblem(note.value, NOTE_MAX)
  if (np) found.note = t('readings.note.' + np, { max: NOTE_MAX })
  problems.value = found
  if (Object.keys(found).length) {
    await nextTick()
    const first = (['when', 'value', 'note'] as const).find((f) => found[f])
    if (first) document.getElementById(id(first))?.focus()
    return
  }
  pendingNext.value = next
  await run(async () => {
    let result: SavedReading
    try {
      const text = note.value.trim()
      /* R05: a reviewed register sample is corrected in its own row */
      const target = fixed.value?.row ? { row: fixed.value.row } : {}
      const answer = await saveReading(
        auth.http,
        props.meter.id,
        { timestamp: timestamp!, value: number!, note: text || null, confirm, ...target, ...reasonField(reasonNeeded.value, reason.value), ...(props.correction ? { source: 'web:review' } : {}) },
        locale.value,
      )
      result = answer ?? { timestamp: timestamp!, value: number!, warnings: [] }
      warnings.value = []
    } catch (e) {
      if (isReasonRequired(e)) {
        reasonNeeded.value = true
        if (!warnings.value.length) warnings.value = [t('corrections.reason.overwriteWarning')]
        error.value = t('corrections.reason.required')
        return
      }
      const list = readingWarnings(e)
      if (list) {
        warnings.value = list.length ? list : [t('entry.warningUnknown')]
        if (overwriteConflict(e)?.reasonRequired) reasonNeeded.value = true
        return
      }
      error.value = writeErrorText(e, t)
      return
    }
    if (photo.value) {
      try {
        await uploadReadingPhoto(auth.http, props.meter.id, result.timestamp, photo.value)
      } catch (e) {
        photoFailed.value = { result, next }
        error.value = t('readings.photo.uploadError', { reason: writeErrorText(e, t) })
        emit('changed')
        return
      }
    }
    emit('saved', { meter: props.meter, result, next, photoSkipped: false })
  })
}

/** R05: the filled registers, each with its row; warnings of all registers are collected and confirmed together. */
async function saveRegisters(confirm: boolean, next: boolean) {
  const found: typeof problems.value = {}
  const timeOk = !!readingTimestamp(when.value, row.value?.mode)
  if (!timeOk) found.when = t('entry.timeRequired')
  const np = noteProblem(note.value, NOTE_MAX)
  if (np) found.note = t('readings.note.' + np, { max: NOTE_MAX })
  if (reasonMissing.value) {
    error.value = t('corrections.reason.required')
    return
  }
  const open = readRegs.value.filter((reg) => !isSaved(reg))
  const { entries, problems: invalid, empty } = registerEntries(readRegs.value, regValues.value)
  const todo = entries.filter((e) => open.includes(e.register))
  const regFound: Record<string, string> = {}
  for (const key of invalid) regFound[key] = t('entry.valueRequired')
  if (empty && !regSaved.value.length && firstReadable.value) regFound[regKey(firstReadable.value)] = t('meterRegisters.reading.oneRequired')
  problems.value = found
  regProblems.value = regFound
  if (Object.keys(found).length || Object.keys(regFound).length) {
    await nextTick()
    const firstReg = readRegs.value.find((reg) => regFound[regKey(reg)])
    if (found.when) document.getElementById(id('when'))?.focus()
    else if (firstReg) document.getElementById(regId(firstReg))?.focus()
    else if (found.note) document.getElementById(id('note'))?.focus()
    return
  }
  pendingNext.value = next
  await run(async () => {
    const text = note.value.trim()
    const warned: { register: ReadingRegister; warnings: string[] }[] = []
    const failed: string[] = []
    for (const entry of todo) {
      const reg = entry.register
      const timestamp = readingTimestamp(when.value, reg.row!.mode)!
      try {
        const answer = await saveReading(
          auth.http,
          props.meter.id,
          { timestamp, value: entry.value, note: text || null, confirm, row: reg.row!.id, ...reasonField(reasonNeeded.value, reason.value), ...(props.correction ? { source: 'web:review' } : {}) },
          locale.value,
        )
        regSaved.value = [...regSaved.value, { key: entry.key, register: reg, result: answer ?? { timestamp, value: entry.value, warnings: [] } }]
      } catch (e) {
        const list = readingWarnings(e)
        if (isReasonRequired(e) || overwriteConflict(e)?.reasonRequired) reasonNeeded.value = true
        if (isReasonRequired(e)) warned.push({ register: reg, warnings: [t('corrections.reason.overwriteWarning')] })
        else if (list) warned.push({ register: reg, warnings: list.length ? list : [t('entry.warningUnknown')] })
        else failed.push(`${reg.name}: ${writeErrorText(e, t)}`)
      }
    }
    warnings.value = prefixedWarnings(warned)
    if (failed.length) error.value = failed.join(' ')
    if (warned.length || failed.length) {
      /* the saved ones stay saved: the list shows them after closing */
      if (regSaved.value.length) emit('changed')
      return
    }
    const saved = regSaved.value
    if (!saved.length) return
    const main = saved.find((s) => s.register.main) ?? saved[0]
    if (photo.value) {
      try {
        await uploadReadingPhoto(auth.http, props.meter.id, main.result.timestamp, photo.value)
      } catch (e) {
        photoFailed.value = { result: main.result, next, count: saved.length }
        error.value = t('readings.photo.uploadError', { reason: writeErrorText(e, t) })
        emit('changed')
        return
      }
    }
    emit('saved', { meter: main.register.main ? props.meter : regMeter(main.register), result: main.result, next, photoSkipped: false, count: saved.length })
  })
}

async function retryPhoto() {
  const failed = photoFailed.value
  if (!failed || !photo.value) return
  await run(async () => {
    try {
      await uploadReadingPhoto(auth.http, props.meter.id, failed.result.timestamp, photo.value!)
      emit('saved', { meter: props.meter, result: failed.result, next: failed.next, photoSkipped: false, ...(failed.count ? { count: failed.count } : {}) })
    } catch (e) {
      error.value = t('readings.photo.uploadError', { reason: writeErrorText(e, t) })
    }
  })
}

function skipPhoto() {
  const failed = photoFailed.value
  if (failed) emit('saved', { meter: props.meter, result: failed.result, next: failed.next, photoSkipped: true, ...(failed.count ? { count: failed.count } : {}) })
}

/* ---- guard ---- */
const leaveAsk = ref<((drop: boolean) => void) | null>(null)
function confirmDrop(): Promise<boolean> {
  if (!dirty.value) return Promise.resolve(true)
  leaveAsk.value?.(false)
  return new Promise((resolve) => {
    leaveAsk.value = (drop: boolean) => {
      leaveAsk.value = null
      resolve(drop)
    }
  })
}

async function requestClose() {
  if (busy.value) return
  if (photoFailed.value) return skipPhoto()
  if (await confirmDrop()) {
    /* R05: some registers were saved before a warning: the list must show them */
    if (regSaved.value.length) emit('changed')
    emit('close')
  }
}

defineExpose({ confirmDrop })

const routeRecord = inject(matchedRouteKey, null)
if (routeRecord?.value) onBeforeRouteLeave(() => confirmDrop())

function beforeUnload(e: BeforeUnloadEvent) {
  if (dirty.value) {
    e.preventDefault()
    e.returnValue = ''
  }
}
onMounted(() => window.addEventListener('beforeunload', beforeUnload))
onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', beforeUnload)
  releasePhoto()
})

const timeOf = (timestamp: string) => formatReadingTime(timestamp, props.meter, locale.value)
/* R05: the history table shows the main register */
const mainName = computed(() => registers.value.find((r) => r.main)?.name ?? null)
/* no "Speichern & weiter" when correcting */
const next = computed(() => (fixed.value ? null : (props.nextName ?? null)))
const describedBy = (field: keyof typeof problems.value, hint?: string) => [problems.value[field] ? id(field) + '-err' : '', hint ?? ''].filter(Boolean).join(' ') || undefined
</script>

<template>
  <EditDialog :title="meter.name" :busy="busy" class="rd-panel-backdrop" @close="requestClose">
    <div class="rd-panel-meta">
      <span class="rd-kind"><MediumIcon :medium="meter.medium" />{{ kind }}</span>
      <span v-if="fixed" class="mod-badge is-dueSoon rd-correction-badge">{{ t('readings.review.correction') }}</span>
      <DueBadge v-else :due="meter.due" />
      <button v-if="row && !fixed" type="button" class="btn btn-secondary btn-sm rd-alarm-settings" :disabled="busy" @click="alarmOpen = true">
        {{ t('alarmSettings.rowSettings') }}
      </button>
      <button v-if="meter.canExchange && !fixed" type="button" class="btn btn-secondary btn-sm rd-exchange" :disabled="busy" @click="emit('exchange')">
        {{ t('registerEdit.exchange.action') }}
      </button>
    </div>
    <dl v-if="facts.length" class="edit-facts rd-facts">
      <template v-for="f in facts" :key="f.key">
        <dt>{{ f.label }}</dt>
        <dd>{{ f.value }}</dd>
      </template>
    </dl>

    <div v-if="fixed" class="rd-correction" role="note">
      <p>{{ t('readings.review.correctIntro', { time: timeOf(fixed.timestamp) }) }}</p>
      <dl class="edit-facts rd-correction-facts">
        <dt>{{ t('readings.review.oldValue') }}</dt>
        <dd class="rd-correction-old">{{ formatReading(fixed.value, meter, locale) }}</dd>
        <template v-if="fixed.previous">
          <dt>{{ t('readings.review.col.previous') }}</dt>
          <dd>{{ formatReading(fixed.previous.value, meter, locale) }} <span class="muted">· {{ timeOf(fixed.previous.timestamp) }}</span></dd>
        </template>
      </dl>
    </div>

    <p v-if="!readable" class="alert alert-error rd-problem" role="alert">{{ problemText }}</p>

    <form v-else :id="id('form')" class="rd-form" novalidate @submit.prevent="save(false, !!next)">
      <fieldset v-if="multi" class="rd-registers">
        <legend class="rd-registers-legend">{{ t('meterRegisters.reading.legend') }}</legend>
        <p class="edit-hint">{{ t('meterRegisters.reading.hint') }}</p>
        <div v-for="reg in readRegs" :key="regKey(reg)" class="edit-field rd-register" :class="{ 'is-saved': isSaved(reg) }">
          <template v-if="canReadRegister(reg)">
            <label :for="regId(reg)">
              {{ registerLabel(reg) }}<template v-if="reg.row?.unit"> [{{ reg.row.unit }}]</template>
              <span v-if="isSaved(reg)" class="mod-badge is-ok rd-register-saved">{{ t('meterRegisters.reading.saved') }}</span>
            </label>
            <input
              :id="regId(reg)"
              :value="regValues[regKey(reg)] ?? ''"
              class="rd-value rd-register-value"
              type="text"
              inputmode="decimal"
              autocomplete="off"
              :autofocus="reg === firstReadable"
              :disabled="busy || !!photoFailed || isSaved(reg)"
              :aria-invalid="regProblems[regKey(reg)] ? 'true' : undefined"
              :aria-describedby="[regProblems[regKey(reg)] ? regId(reg) + '-err' : '', regId(reg) + '-expected', regId(reg) + '-last'].filter(Boolean).join(' ')"
              @input="onRegInput(reg, $event)"
            />
            <p v-if="regProblems[regKey(reg)]" :id="regId(reg) + '-err'" class="iso-field-error">{{ regProblems[regKey(reg)] }}</p>
            <div :id="regId(reg) + '-expected'" class="rd-expected" :class="{ 'is-outside': !!regWarn(reg) }" aria-live="polite">
              <template v-if="regExpected(reg)">
                <span class="rd-expected-label">{{ t('readings.expected.label') }}</span>
                <strong>{{ formatReading(regExpected(reg)!.value, regMeter(reg), locale) }}</strong>
                <span class="rd-expected-range">{{ t('readings.expected.range', { range: formatRange(regExpected(reg)!, regMeter(reg), locale) }) }}</span>
              </template>
              <span v-else class="muted">{{ t('readings.expected.none') }}</span>
              <span v-if="regWarn(reg) === 'below'" class="rd-expected-warn">{{ t('readings.expected.belowLast') }}</span>
              <span v-else-if="regWarn(reg) === 'outside'" class="rd-expected-warn">{{ t('readings.expected.outside') }}</span>
            </div>
            <p :id="regId(reg) + '-last'" class="edit-hint rd-register-last">
              <template v-if="reg.readings?.[0]">
                {{ t('meterRegisters.reading.last', { value: formatReading(reg.readings[0].value, regMeter(reg), locale), time: timeOf(reg.readings[0].timestamp) }) }}
              </template>
              <template v-else>{{ t('readings.history.none') }}</template>
            </p>
          </template>
          <template v-else>
            <span class="reg-edit-label">{{ registerLabel(reg) }}</span>
            <p class="rd-problem-text rd-register-problem">{{ regProblemText(reg) }}</p>
          </template>
        </div>
      </fieldset>

      <div v-else class="edit-field">
        <label :for="id('value')">{{ t('readings.reading') }}<template v-if="unit"> [{{ unit }}]</template></label>
        <input
          :id="id('value')"
          v-model="value"
          class="rd-value"
          type="text"
          inputmode="decimal"
          autocomplete="off"
          required
          autofocus
          :disabled="busy || !!photoFailed"
          :aria-invalid="problems.value ? 'true' : undefined"
          :aria-describedby="describedBy('value', id('expected'))"
          @input="changed('value')"
        />
        <p v-if="problems.value" :id="id('value') + '-err'" class="iso-field-error">{{ problems.value }}</p>
        <div :id="id('expected')" class="rd-expected" :class="{ 'is-outside': outside || belowLast }" aria-live="polite">
          <template v-if="expected">
            <span class="rd-expected-label">{{ t('readings.expected.label') }}</span>
            <strong>{{ formatReading(expected.value, meter, locale) }}</strong>
            <span class="rd-expected-range">{{ t('readings.expected.range', { range: formatRange(expected, meter, locale) }) }}</span>
          </template>
          <span v-else class="muted">{{ expectedNone }}</span>
          <span v-if="belowLast" class="rd-expected-warn">{{ t('readings.expected.belowLast') }}</span>
          <span v-else-if="outside" class="rd-expected-warn">{{ t('readings.expected.outside') }}</span>
        </div>
      </div>

      <div v-if="fixed" class="edit-field">
        <span class="reg-edit-label">{{ inputType === 'date' ? t('readings.date') : t('readings.dateTime') }}</span>
        <p class="rd-field-static rd-correction-time">{{ timeOf(fixed.timestamp) }}</p>
        <p class="edit-hint">{{ t('readings.review.fixedTime') }}</p>
      </div>
      <div v-else class="edit-field">
        <label :for="id('when')">{{ inputType === 'date' ? t('readings.date') : t('readings.dateTime') }}</label>
        <input
          :id="id('when')"
          v-model="when"
          :type="inputType"
          :step="inputType === 'datetime-local' ? 60 : undefined"
          required
          :disabled="busy || !!photoFailed"
          :aria-invalid="problems.when ? 'true' : undefined"
          :aria-describedby="describedBy('when', id('when-hint'))"
          @input="changed('when')"
        />
        <p :id="id('when-hint')" class="edit-hint">
          {{ timeHint }}<template v-if="otherZone"> {{ t('entry.zoneHint', { zone: otherZone }) }}</template>
        </p>
        <p v-if="problems.when" :id="id('when') + '-err'" class="iso-field-error">{{ problems.when }}</p>
      </div>

      <div class="edit-field">
        <label :for="id('note')">{{ t('readings.note.label') }}</label>
        <input
          :id="id('note')"
          v-model="note"
          type="text"
          autocomplete="off"
          :maxlength="NOTE_MAX"
          :placeholder="t('readings.note.placeholder')"
          :disabled="busy || !!photoFailed"
          :aria-invalid="problems.note ? 'true' : undefined"
          :aria-describedby="describedBy('note')"
          @input="changed('note')"
        />
        <p v-if="problems.note" :id="id('note') + '-err'" class="iso-field-error">{{ problems.note }}</p>
      </div>

      <div v-if="meter.canPhoto" class="edit-field rd-photo-field">
        <span class="reg-edit-label" :id="id('photo-label')">{{ t('readings.photo.label') }}</span>
        <div class="rd-photo-take">
          <input
            :id="id('photo')"
            ref="fileInput"
            class="rd-file"
            type="file"
            accept="image/*"
            capture="environment"
            :disabled="busy || !!photoFailed"
            :aria-labelledby="id('photo-label') + ' ' + id('photo-btn')"
            @change="onPhoto"
          />
          <button :id="id('photo-btn')" type="button" class="btn btn-secondary" :disabled="busy || !!photoFailed" @click="fileInput?.click()">
            {{ photo ? t('readings.photo.retake') : t('readings.photo.take') }}
          </button>
          <button v-if="photo && !photoFailed" type="button" class="btn btn-secondary btn-sm is-danger" :disabled="busy" @click="removePhoto">
            {{ t('readings.photo.remove') }}
          </button>
        </div>
        <img v-if="photoUrl" :src="photoUrl" :alt="t('readings.photo.preview')" class="rd-photo-preview" />
        <p class="edit-hint">{{ t('readings.photo.hint') }}</p>
        <p v-if="problems.photo" class="iso-field-error" role="alert">{{ problems.photo }}</p>
      </div>

      <div v-if="warnings.length" class="alert alert-error entry-warnings" role="alert">
        <strong>{{ t('entry.warningsTitle') }}</strong>
        <ul class="edit-warnings">
          <li v-for="(w, i) in warnings" :key="i">{{ w }}</li>
        </ul>
      </div>
      <CorrectionReason v-if="reasonNeeded && !photoFailed" v-model="reason" :disabled="busy" />
      <div v-if="photoFailed" class="alert alert-error rd-photo-failed" role="alert">
        <p>{{ t('readings.photo.savedWithout') }}</p>
        <p v-if="error" class="rd-photo-reason">{{ error }}</p>
        <div class="edit-actions">
          <button type="button" class="btn btn-secondary rd-photo-retry" :disabled="busy" @click="retryPhoto">{{ t('readings.photo.retry') }}</button>
          <button type="button" class="btn btn-secondary rd-photo-skip" :disabled="busy" @click="skipPhoto">{{ t('readings.photo.skip') }}</button>
        </div>
      </div>
      <p v-else-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>

    <section v-if="shownRegs.length" class="rd-history rd-other-registers" :aria-labelledby="id('other')">
      <h3 :id="id('other')">{{ t('meterRegisters.reading.others') }}</h3>
      <table class="rd-history-table">
        <thead>
          <tr>
            <th scope="col">{{ t('meterRegisters.col.name') }}</th>
            <th scope="col" class="num">{{ t('meterRegisters.col.last') }}</th>
            <th scope="col">{{ t('readings.col.date') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(reg, i) in shownRegs" :key="'o' + i">
            <td>{{ registerLabel(reg) }}</td>
            <td class="num nowrap">{{ reg.readings?.[0] ? formatReading(reg.readings[0].value, regMeter(reg), locale) : '' }}</td>
            <td class="nowrap">{{ reg.readings?.[0] ? timeOf(reg.readings[0].timestamp) : t('readings.history.none') }}</td>
          </tr>
        </tbody>
      </table>
    </section>

    <section class="rd-history" :aria-labelledby="id('history')">
      <h3 :id="id('history')">
        {{ t('readings.history.title') }}<template v-if="multi && mainName"> – {{ mainName }}</template>
      </h3>
      <p v-if="!meter.readings.length" class="muted">{{ t('readings.history.none') }}</p>
      <table v-else class="rd-history-table">
        <thead>
          <tr>
            <th scope="col">{{ t('readings.col.date') }}</th>
            <th scope="col" class="num">{{ t('readings.reading') }}</th>
            <th scope="col">{{ t('readings.note.label') }}</th>
            <th scope="col"><span class="visually-hidden">{{ t('readings.photo.label') }}</span></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="s in meter.readings" :key="s.timestamp">
            <td class="nowrap">{{ timeOf(s.timestamp) }}</td>
            <td class="num nowrap">{{ formatReading(s.value, meter, locale) }}</td>
            <td class="rd-note">
              <span v-if="s.manual" class="rd-manual" :title="t('readings.history.manual')">{{ t('readings.history.manualShort') }}</span>
              {{ userNote(s) }}
            </td>
            <td class="rd-photo-col">
              <ReadingPhoto v-if="s.photo" :meter-id="meter.id" :timestamp="s.timestamp" :label="timeOf(s.timestamp)" />
            </td>
          </tr>
        </tbody>
      </table>
    </section>

    <template #footer>
      <span class="edit-left rd-state" :class="{ 'is-dirty': dirty }" role="status">
        {{ dirty ? t('registerEdit.unsaved') : '' }}
      </span>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="requestClose">{{ readable ? t('edit.cancel') : t('edit.close') }}</button>
      <template v-if="readable && !photoFailed">
        <button v-if="warnings.length" type="button" class="btn btn-primary is-danger entry-force" :disabled="busy || reasonMissing" @click="save(true, pendingNext)">
          {{ busy ? t('edit.saving') : t('entry.saveAnyway') }}
        </button>
        <template v-else>
          <button v-if="next" type="button" class="btn btn-secondary rd-save-only" :disabled="busy" @click="save(false, false)">{{ t('edit.save') }}</button>
          <button type="submit" class="btn btn-primary edit-submit rd-save" :form="id('form')" :disabled="busy || reasonMissing" :title="next ? t('readings.nextTitle', { name: next }) : undefined">
            {{ busy ? t('edit.saving') : next ? t('readings.saveNext') : fixed ? t('readings.review.saveCorrection') : t('edit.save') }}
          </button>
        </template>
      </template>
    </template>
  </EditDialog>

  <RowAlarmSettingsDialog v-if="alarmOpen && row" :row-id="row.id" :row-name="row.name" @close="alarmOpen = false" />
  <ConfirmDialog
    v-if="leaveAsk"
    :title="t('registerEdit.leave.title')"
    :message="t('readings.leave')"
    :confirm-label="t('registerEdit.leave.confirm')"
    danger
    @confirm="leaveAsk?.(true)"
    @cancel="leaveAsk?.(false)"
  />
</template>
