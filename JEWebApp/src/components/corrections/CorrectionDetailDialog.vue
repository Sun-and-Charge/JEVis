<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadRowCorrections, type Correction } from '../../api/corrections'
import { tsText } from '../../admin/objects'
import { correctionsAt, kindText, sourceText, valueText } from '../../corrections/corrections'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'
import '../../styles/modules.css'
import '../../styles/corrections.css'

/*
 * R11: the changes of one value of a row ("Änderungsverlauf"): old → new value, Art, Benutzer, Geändert am, Grund,
 * Quelle; newest change first. `from` is the sample's time stamp; `until` the end of an aggregated value's period.
 */

const props = defineProps<{ rowId: number; from: string; until?: string | null; rowName?: string | null; time?: string | null }>()
const emit = defineEmits<{ close: [] }>()
const { t, te, locale } = useI18n()
const auth = useAuthStore()

const list = shallowRef<Correction[]>([])
const unit = ref<string | null>(null)
const name = ref<string | null>(props.rowName ?? null)
const state = ref<'loading' | 'ready' | 'error'>('loading')

async function load() {
  state.value = 'loading'
  try {
    const answer = await loadRowCorrections(auth.http, props.rowId, { from: props.from, until: props.until ?? props.from }, locale.value)
    list.value = correctionsAt(Array.isArray(answer?.corrections) ? answer.corrections : [], props.from, props.until ?? undefined)
    unit.value = answer?.unit ?? null
    name.value = props.rowName || answer?.name || null
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}

onMounted(load)

const title = computed(() => t('corrections.detail.title', { time: props.time || tsText(props.from, locale.value) }))
const value = (v: unknown) => valueText(v, unit.value)
</script>

<template>
  <EditDialog :title="title" class="corr-detail-backdrop" @close="emit('close')">
    <p v-if="name" class="muted corr-detail-row">{{ name }}</p>
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('corrections.loading') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('corrections.loadError') }} <button type="button" class="btn-link" @click="load">{{ t('modules.retry') }}</button>
    </p>
    <p v-else-if="!list.length" class="muted">{{ t('corrections.detail.empty') }}</p>
    <ol v-else class="corr-detail-list">
      <li v-for="c in list" :key="c.id + c.changedAt" class="corr-detail-item">
        <p class="corr-change">
          <span class="corr-old">{{ value(c.oldValue) }}</span>
          <span aria-hidden="true"> → </span><span class="visually-hidden"> {{ t('corrections.detail.to') }} </span>
          <span class="corr-new">{{ c.kind === 'DELETE' ? t('corrections.detail.deleted') : value(c.newValue) }}</span>
          <span class="mod-badge" :class="c.kind === 'DELETE' ? 'is-overdue' : 'is-dueSoon'">{{ kindText(c.kind, t) }}</span>
        </p>
        <dl class="mod-dl corr-facts">
          <dt>{{ t('corrections.col.user') }}</dt>
          <dd>{{ c.user || t('modules.none') }}</dd>
          <dt>{{ t('corrections.col.changedAt') }}</dt>
          <dd>{{ tsText(c.changedAt, locale) }}</dd>
          <dt>{{ t('corrections.col.reason') }}</dt>
          <dd class="corr-reason-text">{{ c.reason || t('modules.none') }}</dd>
          <dt>{{ t('corrections.col.source') }}</dt>
          <dd>{{ sourceText(c.source, t, te) || t('modules.none') }}</dd>
          <template v-if="c.oldNote || c.newNote">
            <dt>{{ t('corrections.col.note') }}</dt>
            <dd>{{ c.oldNote || '–' }} → {{ c.newNote || '–' }}</dd>
          </template>
        </dl>
      </li>
    </ol>
    <template #footer>
      <button type="button" class="btn btn-secondary" @click="emit('close')">{{ t('edit.close') }}</button>
    </template>
  </EditDialog>
</template>
