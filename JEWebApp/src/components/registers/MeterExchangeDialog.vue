<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { HttpError } from '../../api/http'
import { saveMeterExchange, type RegisterRow } from '../../api/registers'
import { fromDateTimeInput, isoWithOffset, toDateTimeInput, toMinute, useBusy, writeErrorKind, writeErrorText } from '../../edit/edit'
import { formatNumber } from '../../analysis/format'
import { checkExchange, warningsOf, type ExchangeInput, type RegisterProblem } from '../../registers/edit'
import { targetText } from '../../registers/format'
import { checkExchangeRegisters, exchangeLast, exchangeRegistersOf, type ExchangeRegisterInput, type ExchangeRegisterProblems } from '../../registers/meterRegisters'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'
import '../../styles/isoEdit.css'
import '../../styles/registersEdit.css'

/*
 * "Zählerwechsel" (E5) as the Control Center's MeterFormReadingsTab: the time of the exchange (not in the future),
 * the old meter's final reading (written one second before) and the new meter's first reading, both into the
 * meter's data row with the note "Meter Tausch". Plausibility warnings of the server (409) can be overridden with
 * "Trotzdem speichern" as in the entry dialog (E1). `initial` prefills the inputs (E8.5: the time and value of a reviewed
 * reading as the new meter's first reading).
 * R05: a meter with registers gets an old and a new reading per further read register (`exchangeRegisters`); all are
 * required and sent together, the server writes all or nothing. `initialRegisters` prefills them by row id.
 */

const props = defineProps<{
  row: RegisterRow
  initial?: Partial<ExchangeInput> | null
  initialRegisters?: Record<number, Partial<ExchangeRegisterInput>> | null
}>()
const emit = defineEmits<{ close: []; saved: [time: string] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `reg-xchg-${Math.random().toString(36).slice(2, 9)}`

const input = ref<ExchangeInput>({ when: toDateTimeInput(toMinute(Date.now())), oldReading: '', newReading: '', ...props.initial })
const problems = ref<Partial<Record<keyof ExchangeInput, RegisterProblem>>>({})
const warnings = ref<string[]>([])
const error = ref<string | null>(null)
const maxTime = computed(() => toDateTimeInput(Date.now()))
const unit = computed(() => props.row.last?.unit || '')
const rowName = computed(() => targetText(props.row.target, (k) => t(k)))

/* ---- R05: further read registers ---- */
const registers = computed(() => exchangeRegistersOf(props.row))
const regInputs = ref<Record<number, ExchangeRegisterInput>>(
  Object.fromEntries(registers.value.map((r) => [r.row, { oldReading: '', newReading: '', ...props.initialRegisters?.[r.row] }])),
)
const regProblems = ref<ExchangeRegisterProblems>({})
const regId = (row: number, field: keyof ExchangeRegisterInput) => `${uid}-r${row}-${field}`
const regLast = (r: (typeof registers.value)[number]) => {
  const v = exchangeLast(r)
  return v == null ? '' : formatNumber(v, locale.value, { min: 0, max: 3 }) + (r.unit ? ' ' + r.unit : '')
}

function setReg(row: number, field: keyof ExchangeRegisterInput, e: Event) {
  regInputs.value = { ...regInputs.value, [row]: { ...regInputs.value[row], [field]: (e.target as HTMLInputElement).value } }
  warnings.value = []
  const p = regProblems.value[row]
  if (p?.[field]) {
    const rest = { ...p }
    delete rest[field]
    regProblems.value = { ...regProblems.value, [row]: rest }
  }
}

const regProblemText = (row: number, field: keyof ExchangeRegisterInput) => {
  const p = regProblems.value[row]?.[field]
  return p ? t(p.key, p.params ?? {}) : ''
}

function changed(field: keyof ExchangeInput) {
  /* a changed input needs a new plausibility check */
  warnings.value = []
  if (problems.value[field]) {
    const next = { ...problems.value }
    delete next[field]
    problems.value = next
  }
}

function set(field: keyof ExchangeInput, e: Event) {
  input.value = { ...input.value, [field]: (e.target as HTMLInputElement).value }
  changed(field)
}

const fieldId = (field: keyof ExchangeInput) => `${uid}-${field}`

async function save(confirm: boolean) {
  error.value = null
  const check = checkExchange(input.value, locale.value, Date.now(), fromDateTimeInput)
  problems.value = Object.fromEntries(Object.entries(check.problems).filter(([, p]) => !!p)) as Partial<Record<keyof ExchangeInput, RegisterProblem>>
  const regCheck = checkExchangeRegisters(registers.value, regInputs.value, locale.value)
  regProblems.value = regCheck.problems
  if (!check.values || !regCheck.values) {
    const first = (['when', 'oldReading', 'newReading'] as const).find((f) => problems.value[f])
    await nextTick()
    if (first) document.getElementById(fieldId(first))?.focus()
    else {
      const r = registers.value.find((x) => regCheck.problems[x.row])
      if (r) document.getElementById(regId(r.row, regCheck.problems[r.row].oldReading ? 'oldReading' : 'newReading'))?.focus()
    }
    return
  }
  const values = check.values
  const regValues = regCheck.values
  const timestamp = isoWithOffset(values.timestamp)
  await run(async () => {
    try {
      await saveMeterExchange(
        auth.http,
        props.row.id,
        {
          timestamp,
          oldReading: values.oldReading,
          newReading: values.newReading,
          confirm,
          ...(registers.value.length ? { registers: regValues } : {}),
        },
        locale.value,
      )
      warnings.value = []
      emit('saved', timestamp)
    } catch (e) {
      if (writeErrorKind(e) === 'conflict') {
        const list = warningsOf(e instanceof HttpError ? e.json() : null)
        warnings.value = list.length ? list : [t('entry.warningUnknown')]
        return
      }
      error.value = writeErrorText(e, t)
    }
  })
}

const problemText = (field: keyof ExchangeInput) => {
  const p = problems.value[field]
  return p ? t(p.key, p.params ?? {}) : ''
}
const describedBy = (field: keyof ExchangeInput, hint?: string) => [problems.value[field] ? fieldId(field) + '-err' : '', hint ?? ''].filter(Boolean).join(' ') || undefined
</script>

<template>
  <EditDialog :title="t('registerEdit.exchange.title')" :busy="busy" class="reg-edit-backdrop" :described-by="uid + '-intro'" @close="emit('close')">
    <form :id="uid + '-form'" novalidate @submit.prevent="save(false)">
      <p :id="uid + '-intro'" class="edit-message">{{ t('registerEdit.exchange.intro') }}</p>
      <p v-if="registers.length" class="edit-hint reg-xchg-registers-hint">{{ t('meterRegisters.exchange.hint') }}</p>
      <dl class="edit-facts">
        <dt>{{ t('registers.col.name') }}</dt>
        <dd>{{ row.name }}</dd>
        <dt>{{ t('registers.detail.target') }}</dt>
        <dd>{{ rowName }}</dd>
      </dl>

      <div class="edit-field">
        <label :for="fieldId('when')">{{ t('registerEdit.exchange.time') }}</label>
        <input
          :id="fieldId('when')"
          :value="input.when"
          type="datetime-local"
          step="60"
          :max="maxTime"
          required
          :disabled="busy"
          :aria-invalid="problems.when ? 'true' : undefined"
          :aria-describedby="describedBy('when', uid + '-when-hint')"
          @input="set('when', $event)"
        />
        <p :id="uid + '-when-hint'" class="edit-hint">{{ t('registerEdit.exchange.timeHint') }}</p>
        <p v-if="problems.when" :id="fieldId('when') + '-err'" class="iso-field-error">{{ problemText('when') }}</p>
      </div>

      <div class="edit-field">
        <label :for="fieldId('oldReading')">{{ t('registerEdit.exchange.oldReading') }}<template v-if="unit"> [{{ unit }}]</template></label>
        <input
          :id="fieldId('oldReading')"
          :value="input.oldReading"
          type="text"
          inputmode="decimal"
          autocomplete="off"
          required
          autofocus
          :disabled="busy"
          :aria-invalid="problems.oldReading ? 'true' : undefined"
          :aria-describedby="describedBy('oldReading', uid + '-old-hint')"
          @input="set('oldReading', $event)"
        />
        <p :id="uid + '-old-hint'" class="edit-hint">{{ t('registerEdit.exchange.oldHint') }}</p>
        <p v-if="problems.oldReading" :id="fieldId('oldReading') + '-err'" class="iso-field-error">{{ problemText('oldReading') }}</p>
      </div>

      <div class="edit-field">
        <label :for="fieldId('newReading')">{{ t('registerEdit.exchange.newReading') }}<template v-if="unit"> [{{ unit }}]</template></label>
        <input
          :id="fieldId('newReading')"
          :value="input.newReading"
          type="text"
          inputmode="decimal"
          autocomplete="off"
          required
          :disabled="busy"
          :aria-invalid="problems.newReading ? 'true' : undefined"
          :aria-describedby="describedBy('newReading', uid + '-new-hint')"
          @input="set('newReading', $event)"
        />
        <p :id="uid + '-new-hint'" class="edit-hint">{{ t('registerEdit.exchange.newHint') }}</p>
        <p v-if="problems.newReading" :id="fieldId('newReading') + '-err'" class="iso-field-error">{{ problemText('newReading') }}</p>
      </div>

      <fieldset v-for="r in registers" :key="r.row" class="reg-xchg-register">
        <legend>
          {{ t('meterRegisters.exchange.register', { name: r.name }) }}<span v-if="r.code" class="muted"> ({{ r.code }})</span>
        </legend>
        <p v-if="regLast(r)" :id="regId(r.row, 'oldReading') + '-last'" class="edit-hint">{{ t('meterRegisters.exchange.last', { value: regLast(r) }) }}</p>
        <div class="reg-xchg-pair">
          <div v-for="f in (['oldReading', 'newReading'] as const)" :key="f" class="edit-field">
            <label :for="regId(r.row, f)">{{ t('registerEdit.exchange.' + f) }}<template v-if="r.unit"> [{{ r.unit }}]</template></label>
            <input
              :id="regId(r.row, f)"
              :value="regInputs[r.row]?.[f] ?? ''"
              type="text"
              inputmode="decimal"
              autocomplete="off"
              required
              :disabled="busy"
              :aria-invalid="regProblems[r.row]?.[f] ? 'true' : undefined"
              :aria-describedby="
                [regProblems[r.row]?.[f] ? regId(r.row, f) + '-err' : '', f === 'oldReading' && regLast(r) ? regId(r.row, 'oldReading') + '-last' : ''].filter(Boolean).join(' ') ||
                undefined
              "
              @input="setReg(r.row, f, $event)"
            />
            <p v-if="regProblems[r.row]?.[f]" :id="regId(r.row, f) + '-err'" class="iso-field-error">{{ regProblemText(r.row, f) }}</p>
          </div>
        </div>
      </fieldset>

      <div v-if="warnings.length" class="alert alert-error entry-warnings" role="alert">
        <strong>{{ t('entry.warningsTitle') }}</strong>
        <ul class="edit-warnings">
          <li v-for="(w, i) in warnings" :key="i">{{ w }}</li>
        </ul>
      </div>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>
    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button v-if="warnings.length" type="button" class="btn btn-primary is-danger entry-force" :disabled="busy" @click="save(true)">
        {{ busy ? t('edit.saving') : t('entry.saveAnyway') }}
      </button>
      <button v-else type="submit" class="btn btn-primary edit-submit" :form="uid + '-form'" :disabled="busy">{{ busy ? t('edit.saving') : t('edit.save') }}</button>
    </template>
  </EditDialog>
</template>
