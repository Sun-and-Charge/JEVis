<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { createMeterRegister, loadRegisterCandidates, type RegisterCandidate } from '../../api/registers'
import { useBusy, writeErrorText } from '../../edit/edit'
import { candidateBody, candidateKey, kindKey, preselectedCandidates } from '../../registers/meterRegisters'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'
import '../../styles/isoEdit.css'
import '../../styles/registersEdit.css'

/*
 * "Aus Datenquelle übernehmen" (R05): the registers the server proposes from the channels next to the meter's channel
 * (same device first, preselected; same data source only, not preselected). The chosen ones are created one after
 * the other with POST …/meter-registers; failures are listed, the created ones stay.
 */

const props = defineProps<{ meterId: number; meterName: string }>()
/** created: number of registers created (the list is reloaded) */
const emit = defineEmits<{ close: []; created: [count: number] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `mreg-cand-${Math.random().toString(36).slice(2, 9)}`

const state = ref<'loading' | 'ready' | 'error'>('loading')
const candidates = shallowRef<RegisterCandidate[]>([])
const canCreate = ref(false)
const chosen = ref<Set<string>>(new Set())
const failures = ref<string[]>([])
const created = ref(0)

async function load() {
  state.value = 'loading'
  try {
    const answer = await loadRegisterCandidates(auth.http, props.meterId, locale.value)
    candidates.value = Array.isArray(answer?.candidates) ? answer.candidates : []
    canCreate.value = answer?.canCreate !== false
    chosen.value = preselectedCandidates(candidates.value)
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}
onMounted(load)

function toggle(c: RegisterCandidate, e: Event) {
  const next = new Set(chosen.value)
  if ((e.target as HTMLInputElement).checked) next.add(candidateKey(c))
  else next.delete(candidateKey(c))
  chosen.value = next
}

const selected = computed(() => candidates.value.filter((c) => chosen.value.has(candidateKey(c))))

async function take() {
  failures.value = []
  const list = selected.value
  if (!list.length) return
  await run(async () => {
    const left = new Set(chosen.value)
    for (const c of list) {
      const body = candidateBody(c)
      try {
        await createMeterRegister(auth.http, props.meterId, body, locale.value)
        created.value++
        left.delete(candidateKey(c))
      } catch (e) {
        failures.value = [...failures.value, t('meterRegisters.candidates.failed', { name: body.name, reason: writeErrorText(e, t) })]
      }
    }
    chosen.value = left
    if (!failures.value.length) emit('created', created.value)
  })
}

function close() {
  if (busy.value) return
  /* some were created before a failure: the list must show them */
  if (created.value) emit('created', created.value)
  else emit('close')
}

const id = (c: RegisterCandidate) => `${uid}-${candidateKey(c).replace(':', '-')}`
const rowText = (c: RegisterCandidate) => (c.row?.unit ? `${c.row.name} [${c.row.unit}]` : (c.row?.name ?? ''))
</script>

<template>
  <EditDialog :title="t('meterRegisters.candidates.title')" :busy="busy" wide class="reg-edit-backdrop mreg-candidates" :described-by="uid + '-intro'" @close="close">
    <p :id="uid + '-intro'" class="edit-message">{{ t('meterRegisters.candidates.intro', { name: meterName }) }}</p>
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('meterRegisters.candidates.loading') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('meterRegisters.candidates.error') }}
      <button type="button" class="btn-link" @click="load">{{ t('modules.retry') }}</button>
    </p>
    <p v-else-if="!candidates.length" class="muted mreg-candidates-none">{{ t('meterRegisters.candidates.none') }}</p>
    <template v-else>
      <p v-if="!canCreate" class="alert alert-error" role="alert">{{ t('meterRegisters.candidates.noRight') }}</p>
      <fieldset class="mreg-candidate-list">
        <legend class="visually-hidden">{{ t('meterRegisters.candidates.title') }}</legend>
        <label v-for="c in candidates" :key="candidateKey(c)" class="mreg-candidate" :class="{ 'is-selected': chosen.has(candidateKey(c)) }">
          <input
            :id="id(c)"
            type="checkbox"
            :checked="chosen.has(candidateKey(c))"
            :disabled="busy || !canCreate"
            :aria-describedby="id(c) + '-info'"
            @change="toggle(c, $event)"
          />
          <span class="mreg-candidate-text">
            <strong class="mreg-candidate-name">{{ c.name || c.row?.name }}</strong>
            <span class="mod-badge" :class="c.match === 'DEVICE' ? 'is-ok' : 'is-unknown'">{{ t('meterRegisters.candidates.match.' + (c.match === 'DEVICE' ? 'DEVICE' : 'SOURCE')) }}</span>
            <span v-if="c.main" class="mod-badge is-dueSoon">{{ t('meterRegisters.main') }}</span>
            <span :id="id(c) + '-info'" class="mreg-candidate-info muted">
              {{ t(kindKey(c.kind)) }}<template v-if="c.code"> · {{ c.code }}</template> · {{ rowText(c) }} ·
              {{ c.countsToConsumption ? t('meterRegisters.countsYes') : t('meterRegisters.countsNo') }}
              <span class="mreg-candidate-channel">· {{ t('meterRegisters.candidates.channel', { name: c.channel?.name ?? '', className: c.channel?.className ?? '' }) }}</span>
            </span>
          </span>
        </label>
      </fieldset>
    </template>
    <div v-if="failures.length" class="alert alert-error iso-messages" role="alert">
      <ul class="edit-warnings">
        <li v-for="(f, i) in failures" :key="i">{{ f }}</li>
      </ul>
    </div>
    <template #footer>
      <span v-if="state === 'ready' && candidates.length" class="edit-left" role="status">{{ t('meterRegisters.candidates.chosen', { n: selected.length }) }}</span>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="close">{{ created ? t('edit.close') : t('edit.cancel') }}</button>
      <button
        v-if="state === 'ready' && candidates.length"
        type="button"
        class="btn btn-primary mreg-candidates-take"
        :disabled="busy || !canCreate || !selected.length"
        @click="take"
      >
        {{ busy ? t('edit.saving') : t('meterRegisters.candidates.take', { n: selected.length }) }}
      </button>
    </template>
  </EditDialog>
</template>
