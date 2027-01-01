<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadDataSource, triggerDataSource, type DataSourceDetail, type FailedFile, type NewTargetObjectResult, type TargetObject } from '../../api/datasources'
import { downloadAttributeFile, loadObject, writeAttribute } from '../../api/objects'
import { saveBlob } from '../../iso/download'
import { channelParents, cycleText, dataSourceErrorText, missingDaysText, objectPath, overdueReasonText, sourceDetailOf, stateBadge, targetField, targetText, targetValue } from '../../admin/datasources'
import { tsText } from '../../admin/objects'
import { pathText } from '../../admin/cleanData'
import { useBusy, writeErrorKind } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import ObjectPickerDialog from '../objects/ObjectPickerDialog.vue'
import EmptyState from '../page/EmptyState.vue'
import ErrorState from '../page/ErrorState.vue'
import LoadingState from '../page/LoadingState.vue'
import PageHeader from '../page/PageHeader.vue'
import StatusBadge from '../page/StatusBadge.vue'
import type { BadgeVariant } from '../page/badge'
import NewChannelDialog from './NewChannelDialog.vue'
import MqttTopicsDialog from './MqttTopicsDialog.vue'
import MasterDataSection from './MasterDataSection.vue'
import { isMqttSource, type ChannelPrefill } from '../../admin/mqtt'

/*
 * Detail of a data source (E10.4): its state and the channel ↔ data row mapping — every target object below it
 * (channels and data points) with its path, its target row(s) (links to the object form), the last readout and
 * whether it is overdue. "Ziel ändern" picks a new target ("<id>:<attribute>") and writes it with the generic
 * attribute write; "Neuer Kanal mit Datenreihe …" creates a target object with its data row. MQTT Broker sources
 * have "Topics anzeigen": a click on a topic there opens "Neuer Kanal mit Datenreihe" filled in.
 */

/* readOnly: readouts seen through the areas (no administration): no links into the object tree */
const props = defineProps<{ sourceId: number; readOnly?: boolean }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()

const detail = shallowRef<DataSourceDetail | null>(null)
const state = ref<'loading' | 'ready' | 'error' | 'notFound'>('loading')
const message = ref<string | null>(null)
const error = ref<string | null>(null)
const picking = shallowRef<TargetObject | null>(null)
const creating = ref(false)
/* MQTT: the topic browser and what it fills into the new channel */
const browsing = ref(false)
const prefill = shallowRef<ChannelPrefill | null>(null)

async function load() {
  if (!detail.value) state.value = 'loading'
  try {
    const d = sourceDetailOf(await loadDataSource(auth.http, props.sourceId))
    if (!d) throw new Error('no source')
    detail.value = d
    state.value = 'ready'
  } catch (e) {
    const kind = writeErrorKind(e)
    if (kind === 'notFound' || kind === 'forbidden') state.value = 'notFound'
    else if (!detail.value) state.value = 'error'
  }
}
onMounted(load)

const badge = computed(() => stateBadge(detail.value?.lastRunState))
const STATE_VARIANT: Record<string, BadgeVariant> = { ok: 'ok', error: 'error', idle: 'neutral', none: 'neutral' }
const badgeVariant = computed<BadgeVariant>(() => STATE_VARIANT[badge.value.key] ?? 'neutral')
const breadcrumb = computed(() => [{ label: t('nav.groups.admin') }, { label: t('admin.nav.adminDataSources'), to: { name: 'adminDataSources' } }])
const failedFiles = computed(() => detail.value?.failedFiles ?? [])

async function downloadFailed(f: FailedFile) {
  error.value = null
  await run(async () => {
    try {
      saveBlob(await downloadAttributeFile(auth.http, f.channel.id, 'Failed Files', f.ts), f.name)
    } catch {
      error.value = t('datasources.failedFiles.downloadError')
    }
  })
}
const parents = computed(() => (detail.value ? channelParents(detail.value) : []))
const canCreate = computed(() => detail.value?.canWrite === true)
const canBrowse = computed(() => canCreate.value && isMqttSource(detail.value?.className))

function newChannel(p: ChannelPrefill | null) {
  browsing.value = false
  prefill.value = p
  creating.value = true
}
function closeNew() {
  creating.value = false
  prefill.value = null
}

async function trigger() {
  message.value = null
  error.value = null
  await run(async () => {
    try {
      await triggerDataSource(auth.http, props.sourceId)
      message.value = t('datasources.triggered')
    } catch (e) {
      error.value = dataSourceErrorText(e, t)
    }
  })
}

/** "Ziel ändern": the target attribute of the object with its version, written with the generic attribute write. */
async function setTarget(x: TargetObject, pick: { id: number; attribute: string | null }) {
  picking.value = null
  message.value = null
  error.value = null
  await run(async () => {
    try {
      const d = await loadObject(auth.http, x.id)
      const field = targetField(d.attributes, x.targetAttribute)
      if (!field) {
        error.value = t('datasources.noTargetAttribute', { name: x.name })
        return
      }
      await writeAttribute(auth.http, x.id, field.name, { value: targetValue(field, pick), version: field.version ?? null })
      message.value = t('datasources.targetSet', { name: x.name })
    } catch (e) {
      error.value = dataSourceErrorText(e, t)
    }
    await load()
  })
}

function onCreated(result: NewTargetObjectResult) {
  closeNew()
  error.value = null
  message.value = t('datasources.channelCreated', { name: result.object?.name ?? '', row: result.row?.name ?? '' })
  void load()
}

const firstTarget = (x: TargetObject) => x.targets?.find((r) => !r.missing)?.id ?? null
</script>

<template>
  <div class="ds-detail">
    <LoadingState v-if="state === 'loading'" />
    <ErrorState v-else-if="state === 'notFound'" :retry="false">{{ t('datasources.notFound') }}</ErrorState>
    <ErrorState v-else-if="state === 'error'" @retry="load">{{ t('modules.loadError') }}</ErrorState>
    <p v-if="state !== 'ready' || !detail" class="ds-back"><RouterLink :to="{ name: 'adminDataSources' }" class="btn-link">← {{ t('datasources.back') }}</RouterLink></p>
    <template v-else-if="detail">
      <PageHeader :title="detail.name" title-id="ds-title" :breadcrumb="breadcrumb">
        <template #title-after>
          <StatusBadge :variant="badgeVariant" class="ds-state ds-title-badge" :data-state="badge.key" :title="t('datasources.col.state')">{{ t('datasources.state.' + badge.key) }}</StatusBadge>
          <StatusBadge v-if="detail.enabled === false" variant="neutral" class="ds-title-badge">{{ t('datasources.disabled') }}</StatusBadge>
        </template>
        <template #actions>
          <button v-if="detail.canWrite && detail.hasManualTrigger" type="button" class="btn btn-secondary" data-action="trigger" :disabled="busy" @click="trigger">{{ t('datasources.trigger') }}</button>
          <button v-if="canBrowse" type="button" class="btn btn-secondary" data-action="mqtt-topics" :disabled="busy" @click="browsing = true">{{ t('datasources.mqtt.open') }}</button>
        </template>
        <template v-if="!readOnly" #more>
          <RouterLink role="menuitem" :to="{ name: 'adminObjects', params: { id: detail.id } }" data-action="open">{{ t('datasources.open') }}</RouterLink>
        </template>
        <template v-if="canCreate" #primary>
          <button type="button" class="btn btn-primary" data-action="new-channel" :disabled="busy" @click="newChannel(null)">{{ t('datasources.newChannel') }}</button>
        </template>
      </PageHeader>
      <dl class="edit-facts obj-facts ds-facts">
        <dt>{{ t('datasources.col.type') }}</dt>
        <dd>{{ detail.classLabel || detail.className }}</dd>
        <template v-if="pathText(detail.path)">
          <dt>{{ t('datasources.col.path') }}</dt>
          <dd>{{ pathText(detail.path) }}</dd>
        </template>
        <dt>{{ t('datasources.col.lastRun') }}</dt>
        <dd>{{ tsText(detail.lastRun, locale) }}</dd>
        <dt>{{ t('datasources.col.nextRun') }}</dt>
        <dd>{{ tsText(detail.nextRun, locale) }}</dd>
        <dt>{{ t('datasources.col.cycle') }}</dt>
        <dd>{{ cycleText(detail.cycleMs, t, locale) }}</dd>
        <template v-if="detail.timezone">
          <dt>{{ t('datasources.timezone') }}</dt>
          <dd>{{ detail.timezone }}</dd>
        </template>
      </dl>
      <p v-if="badge.key === 'error' && detail.lastRunMessage" class="alert alert-error ds-error" role="note">{{ detail.lastRunMessage }}</p>
      <p v-if="message" class="alert alert-ok edit-result" role="status">{{ message }}</p>
      <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>

      <h2 class="adm-subtitle">{{ t('datasources.channels') }}</h2>
      <EmptyState v-if="!detail.targets.length">{{ t('datasources.noChannels') }}</EmptyState>
      <div v-else class="mod-table-wrap">
        <table class="mod-table ds-channel-table">
          <caption class="visually-hidden">{{ t('datasources.channelsOf', { name: detail.name }) }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('datasources.col.object') }}</th>
              <th scope="col">{{ t('datasources.col.path') }}</th>
              <th scope="col">{{ t('datasources.col.target') }}</th>
              <th scope="col">{{ t('datasources.col.lastReadout') }}</th>
              <th scope="col">{{ t('datasources.col.overdue') }}</th>
              <th scope="col"><span class="visually-hidden">{{ t('datasources.col.actions') }}</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="x in detail.targets" :key="x.id" class="mod-row" :data-id="x.id">
              <th scope="row">
                <span v-if="readOnly">{{ x.name }}</span>
                <RouterLink v-else :to="{ name: 'adminObjects', params: { id: x.id } }">{{ x.name }}</RouterLink>
                <span class="muted adm-reason-line">{{ x.classLabel || x.className }}</span>
              </th>
              <td>{{ objectPath(x) || '–' }}</td>
              <td class="ds-targets">
                <span v-if="!x.targets?.length" class="ds-without">{{ t('datasources.noTarget') }}</span>
                <ul v-else class="ds-target-list">
                  <li v-for="(r, i) in x.targets" :key="i">
                    <span v-if="r.missing" class="iso-field-error">{{ t('datasources.targetMissing', { id: r.id }) }}</span>
                    <template v-else>
                      <span v-if="readOnly">{{ targetText(r) }}</span>
                      <RouterLink v-else :to="{ name: 'adminObjects', params: { id: r.id } }">{{ targetText(r) }}</RouterLink>
                      <span v-if="pathText(r.path)" class="muted obj-recalc-path">{{ pathText(r.path) }}</span>
                      <span
                        v-if="missingDaysText(r.missingDays, locale, t)"
                        class="adm-reason-line"
                        :class="missingDaysText(r.missingDays, locale, t)!.gaps ? 'ds-gaps' : 'muted'"
                        :title="missingDaysText(r.missingDays, locale, t)!.title ?? undefined"
                      >{{ missingDaysText(r.missingDays, locale, t)!.text }}</span>
                    </template>
                  </li>
                </ul>
              </td>
              <td class="nowrap">
                {{ x.lastReadout ? tsText(x.lastReadout, locale) : '–' }}
                <span v-if="x.channel && x.channel.id !== x.id" class="muted adm-reason-line">{{ t('datasources.readoutOf', { name: x.channel.name }) }}</span>
              </td>
              <td>
                <StatusBadge v-if="x.overdue" variant="warn" class="ds-overdue-badge" :title="overdueReasonText(x.overdueReason, detail.limitHours, t) ?? undefined">{{ t('datasources.overdue') }}</StatusBadge>
                <span v-else class="muted">{{ t('admin.no') }}</span>
              </td>
              <td>
                <button
                  v-if="x.canWrite"
                  type="button"
                  class="btn btn-secondary btn-sm"
                  data-action="target"
                  :disabled="busy"
                  :aria-label="t('datasources.changeTargetOf', { name: x.name })"
                  @click="picking = x"
                >
                  {{ t('datasources.changeTarget') }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <MasterDataSection :source-id="sourceId" :read-only="readOnly" />

      <h2 class="adm-subtitle">{{ t('datasources.failedFiles.title') }}</h2>
      <p class="muted">{{ t('datasources.failedFiles.hint') }}</p>
      <p v-if="!failedFiles.length" class="muted ds-failed-none">{{ t('datasources.failedFiles.none') }}</p>
      <div v-else class="mod-table-wrap">
        <table class="mod-table ds-failed-table">
          <caption class="visually-hidden">{{ t('datasources.failedFiles.title') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('datasources.failedFiles.col.time') }}</th>
              <th scope="col">{{ t('datasources.failedFiles.col.file') }}</th>
              <th scope="col">{{ t('datasources.failedFiles.col.channel') }}</th>
              <th scope="col">{{ t('datasources.failedFiles.col.errors') }}</th>
              <th scope="col"><span class="visually-hidden">{{ t('datasources.col.actions') }}</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="f in failedFiles" :key="f.channel.id + '|' + f.ts" class="mod-row">
              <td class="nowrap">{{ tsText(f.ts, locale) }}</td>
              <th scope="row">
                {{ f.name }}
                <span v-if="f.info" class="muted adm-reason-line">{{ f.info }}</span>
              </th>
              <td>
                <span v-if="readOnly">{{ f.channel.name }}</span>
                <RouterLink v-else :to="{ name: 'adminObjects', params: { id: f.channel.id } }">{{ f.channel.name }}</RouterLink>
              </td>
              <td><pre class="ds-failed-errors">{{ f.errors || '–' }}</pre></td>
              <td>
                <button v-if="!readOnly" type="button" class="btn btn-secondary btn-sm" data-action="download-failed" :disabled="busy" :aria-label="t('datasources.failedFiles.downloadOf', { name: f.name })" @click="downloadFailed(f)">
                  {{ t('datasources.failedFiles.download') }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>

    <ObjectPickerDialog
      v-if="picking"
      :title="t('datasources.pickTarget', { name: picking.name })"
      mode="attribute"
      :open="firstTarget(picking)"
      :selected="firstTarget(picking)"
      :hint="(picking.targets?.length ?? 0) > 1 ? t('datasources.replaceTargets') : null"
      @pick="setTarget(picking!, $event)"
      @close="picking = null"
    />
    <NewChannelDialog v-if="creating && detail" :source="{ id: detail.id, name: detail.name }" :parents="parents" :prefill="prefill" @close="closeNew" @created="onCreated" />
    <MqttTopicsDialog v-if="browsing && detail" :source="{ id: detail.id, name: detail.name }" @close="browsing = false" @pick="newChannel" />
  </div>
</template>
