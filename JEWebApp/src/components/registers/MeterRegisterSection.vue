<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatNumber } from '../../analysis/format'
import { deleteMeterRegister, type MeterRegister, type RegisterRow } from '../../api/registers'
import { useBusy, writeErrorKind, writeErrorText } from '../../edit/edit'
import { formatLocal } from '../../modules/dates'
import { doubleCounted, kindKey, registersOf } from '../../registers/meterRegisters'
import { useAuthStore } from '../../stores/auth'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import MeterRegisterCandidates from './MeterRegisterCandidates.vue'
import MeterRegisterDialog from './MeterRegisterDialog.vue'

/*
 * Section "Zählwerke" of a meter's details (R05): the registers (name, code, kind, counts to consumption, data row,
 * last value), a hint when HT / NT and the total register are all counted, and with `canEditRegisters` add, edit,
 * delete (recycle bin; the data row stays) and "Aus Datenquelle übernehmen".
 */

const props = defineProps<{ row: RegisterRow }>()
/** something was written: the view reloads the list */
const emit = defineEmits<{ changed: [] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()

const registers = computed(() => registersOf(props.row))
const canEdit = computed(() => props.row.canEditRegisters === true)
const doubled = computed(() => doubleCounted(registers.value))
const message = ref<{ ok: boolean; text: string } | null>(null)

/* ---- add / edit ---- */
const editing = shallowRef<{ register: MeterRegister | null } | null>(null)
const candidatesOpen = ref(false)

function openAdd() {
  message.value = null
  editing.value = { register: null }
}

function openEdit(register: MeterRegister) {
  message.value = null
  editing.value = { register }
}

function onSaved(_register: MeterRegister | null, created: boolean, name: string) {
  editing.value = null
  message.value = { ok: true, text: t(created ? 'meterRegisters.created' : 'meterRegisters.saved', { name }) }
  emit('changed')
}

function onCandidates(count: number) {
  candidatesOpen.value = false
  message.value = { ok: true, text: t('meterRegisters.candidates.created', count) }
  emit('changed')
}

/* ---- delete ---- */
const deleting = shallowRef<MeterRegister | null>(null)
const deleteError = ref<string | null>(null)
const { busy: deleteBusy, run } = useBusy()

function askDelete(register: MeterRegister) {
  message.value = null
  deleteError.value = null
  deleting.value = register
}

async function confirmDelete() {
  const register = deleting.value
  if (!register || register.id == null) return
  await run(async () => {
    try {
      await deleteMeterRegister(auth.http, props.row.id, register.id!, register.version || 'none')
      deleting.value = null
      message.value = { ok: true, text: t('meterRegisters.deleted', { name: register.name }) }
      emit('changed')
    } catch (e) {
      const kind = writeErrorKind(e)
      if (kind === 'conflict' || kind === 'notFound') {
        /* changed or gone in the meantime: show the current list */
        deleting.value = null
        message.value = { ok: false, text: t('meterRegisters.deleteConflict', { name: register.name }) }
        emit('changed')
        return
      }
      deleteError.value = writeErrorText(e, t)
    }
  })
}

/* ---- texts ---- */
function lastText(r: MeterRegister): string {
  const v = r.last?.value
  if (v == null || v === '') return ''
  const decimals = typeof r.decimals === 'number' ? { min: r.decimals, max: r.decimals } : { min: 0, max: 3 }
  const value = typeof v === 'number' ? formatNumber(v, locale.value, decimals) : String(v)
  return r.row?.unit ? `${value} ${r.row.unit}` : value
}
const lastTime = (r: MeterRegister) => (r.last?.timestamp ? formatLocal(r.last.timestamp, locale.value) : '')
const rowText = (r: MeterRegister) => r.row?.name ?? t('meterRegisters.noRow')
const sid = (suffix: string) => `mreg-${props.row.id}-${suffix}`
</script>

<template>
  <section class="iso-section mreg-section" :aria-labelledby="sid('title')">
    <h3 :id="sid('title')">{{ t('meterRegisters.title') }}</h3>
    <p v-if="!registers.length" class="muted mreg-empty">{{ t('meterRegisters.empty') }}</p>
    <div v-else class="iso-mini-wrap">
      <table class="iso-mini mreg-table">
        <caption class="visually-hidden">{{ t('meterRegisters.caption', { name: row.name }) }}</caption>
        <thead>
          <tr>
            <th scope="col">{{ t('meterRegisters.col.name') }}</th>
            <th scope="col">{{ t('meterRegisters.col.code') }}</th>
            <th scope="col">{{ t('meterRegisters.col.kind') }}</th>
            <th scope="col">{{ t('meterRegisters.col.counts') }}</th>
            <th scope="col">{{ t('meterRegisters.col.row') }}</th>
            <th scope="col" class="num">{{ t('meterRegisters.col.last') }}</th>
            <th v-if="canEdit" scope="col"><span class="visually-hidden">{{ t('alarmEdit.actions') }}</span></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(r, i) in registers" :key="r.id ?? 'main-' + i" class="mreg-row" :class="{ 'is-duplicate': r.duplicate }">
            <td>
              <strong class="mreg-name">{{ r.name }}</strong>{{ ' ' }}<span v-if="r.main" class="mod-badge is-dueSoon mreg-main">{{ t('meterRegisters.main') }}</span>
              <span v-if="r.duplicate" class="mod-badge is-overdue mreg-duplicate" :title="t('meterRegisters.duplicateHint')">{{ t('meterRegisters.duplicate') }}</span>
              <span v-if="!r.read" class="mreg-sub muted">{{ t('meterRegisters.notRead') }}</span>
            </td>
            <td class="nowrap">{{ r.code }}</td>
            <td>{{ t(kindKey(r.kind)) }}</td>
            <td>{{ r.countsToConsumption ? t('meterRegisters.countsYes') : t('meterRegisters.countsNo') }}</td>
            <td :class="{ muted: !r.row }">{{ rowText(r) }}</td>
            <td class="num num-text nowrap">
              {{ lastText(r) }}
              <span v-if="lastTime(r)" class="mreg-sub muted">{{ lastTime(r) }}</span>
            </td>
            <td v-if="canEdit" class="nowrap">
              <template v-if="r.id != null">
                <button type="button" class="btn btn-secondary btn-sm mreg-edit" :aria-label="t('meterRegisters.editLabel', { name: r.name })" @click="openEdit(r)">
                  {{ t('registerEdit.edit') }}
                </button>
                <button type="button" class="btn btn-secondary btn-sm is-danger mreg-delete" :aria-label="t('meterRegisters.deleteLabel', { name: r.name })" @click="askDelete(r)">
                  {{ t('registerEdit.delete') }}
                </button>
              </template>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-if="doubled.length" class="alert mreg-double" role="status">{{ t('meterRegisters.doubleCounted', { names: doubled.join(', ') }) }}</p>
    <div v-if="canEdit" class="edit-actions">
      <button type="button" class="btn btn-secondary mreg-add" :aria-label="t('meterRegisters.addLabel', { name: row.name })" @click="openAdd">{{ t('meterRegisters.add') }}</button>
      <button type="button" class="btn btn-secondary mreg-take" :aria-label="t('meterRegisters.candidates.actionLabel', { name: row.name })" @click="candidatesOpen = true">
        {{ t('meterRegisters.candidates.action') }}
      </button>
    </div>
    <p v-if="message" class="alert edit-result mreg-message" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">{{ message.text }}</p>

    <MeterRegisterDialog
      v-if="editing"
      :key="editing.register?.id ?? 'new'"
      :meter-id="row.id"
      :meter-name="row.name"
      :register="editing.register"
      :others="registers"
      @close="editing = null"
      @saved="onSaved"
      @changed="emit('changed')"
    />
    <MeterRegisterCandidates v-if="candidatesOpen" :meter-id="row.id" :meter-name="row.name" @close="candidatesOpen = false" @created="onCandidates" />
    <ConfirmDialog
      v-if="deleting"
      :title="t('meterRegisters.deleteTitle')"
      :message="t('meterRegisters.deleteQuestion', { name: deleting.name })"
      :confirm-label="t('registerEdit.delete')"
      :busy="deleteBusy"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="deleting = null"
    />
  </section>
</template>
