<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { acceptMasterData, dismissMasterData, loadMasterData, type MasterDataList, type MasterDataRecord } from '../../api/datasources'
import { changeText, documentText, nothingToDo, splitRecords } from '../../admin/masterData'
import { tsText } from '../../admin/objects'
import { useBusy, writeErrorText } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'

/*
 * R08: UTILMD master data of the data source as suggestions for the meters of its site. Each open transaction shows
 * the matched meter (or a meter picker) and its differences as check boxes; "Ausgewählte übernehmen" writes only the
 * checked ones (valid from the transaction date), "Verwerfen" closes the transaction. Hidden without a UTILMD parser.
 */
const props = defineProps<{ sourceId: number; readOnly?: boolean }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()

const data = shallowRef<MasterDataList | null>(null)
const failed = ref(false)
const message = ref<string | null>(null)
const error = ref<string | null>(null)
/* per record (parser|ts): checked change ids and the chosen meter */
const checked = reactive<Record<string, string[]>>({})
const chosenMeter = reactive<Record<string, number | null>>({})

const key = (r: MasterDataRecord) => `${r.parser}|${r.ts}`

async function load() {
  try {
    data.value = await loadMasterData(auth.http, props.sourceId)
    failed.value = false
    for (const r of data.value.records) {
      if (!(key(r) in checked)) checked[key(r)] = r.changes.map((c) => c.id)
      else checked[key(r)] = checked[key(r)].filter((id) => r.changes.some((c) => c.id === id))
    }
  } catch {
    failed.value = true
  }
}
onMounted(load)

const parts = computed(() => splitRecords(data.value?.records ?? []))

function dateOf(iso: string | null | undefined): string {
  return iso ? tsText(iso, locale.value) : '–'
}

async function accept(r: MasterDataRecord) {
  message.value = null
  error.value = null
  await run(async () => {
    try {
      const reply = await acceptMasterData(auth.http, props.sourceId, {
        parser: r.parser,
        ts: r.ts,
        meter: r.meter ? null : chosenMeter[key(r)] ?? null,
        changes: checked[key(r)] ?? [],
      })
      message.value = reply.status === 'accepted' ? t('datasources.masterData.accepted') : t('datasources.masterData.acceptedPartly')
      /* what was left out stays unticked; the reload drops the ids that were applied */
      await load()
    } catch (e) {
      error.value = t('datasources.masterData.error', { message: writeErrorText(e, t) })
    }
  })
}

async function dismiss(r: MasterDataRecord) {
  message.value = null
  error.value = null
  await run(async () => {
    try {
      await dismissMasterData(auth.http, props.sourceId, { parser: r.parser, ts: r.ts })
      message.value = t('datasources.masterData.dismissed')
      await load()
    } catch (e) {
      error.value = t('datasources.masterData.error', { message: writeErrorText(e, t) })
    }
  })
}

/* with a chosen meter the server compares again: reload the record's differences for that meter on accept only;
   the meter itself is the first change ("Zählpunkt") the user confirms */
const canAccept = (r: MasterDataRecord) => (r.meter ? (checked[key(r)]?.length ?? 0) > 0 : chosenMeter[key(r)] != null)
</script>

<template>
  <section v-if="data && data.parsers > 0" class="ds-md" data-test="master-data">
    <h2 class="adm-subtitle">{{ t('datasources.masterData.title') }}</h2>
    <p class="muted">{{ t('datasources.masterData.hint') }}</p>
    <p v-if="message" class="alert alert-ok edit-result" role="status">{{ message }}</p>
    <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>
    <p v-if="!parts.open.length" class="muted">{{ t('datasources.masterData.none') }}</p>
    <ul class="ds-md-list">
      <li v-for="r in parts.open" :key="key(r)" class="ds-md-record" :data-transaction="r.transaction">
        <div class="ds-md-head">
          <strong>{{ t('datasources.masterData.transaction', { id: r.transaction || '–' }) }}</strong>
          <span>· {{ documentText(r.document, t) }}<template v-if="r.checkId"> ({{ r.checkId }})</template></span>
          <span>· {{ t('datasources.masterData.validFrom', { date: dateOf(r.validFrom) }) }}</span>
        </div>
        <p class="muted ds-md-ids">
          <template v-if="r.marketLocation">MaLo {{ r.marketLocation }}</template>
          <template v-for="m in r.meteringLocations" :key="m"> · MeLo {{ m }}</template>
          <template v-for="(m, i) in r.meters" :key="'m' + i"> · {{ m.type || '' }} {{ m.number || '' }}</template>
        </p>
        <p v-if="r.meter" class="ds-md-meter">
          {{ t('datasources.masterData.meter') }}:
          <span v-if="readOnly">{{ r.meter.name }}</span>
          <RouterLink v-else :to="{ name: 'adminObjects', params: { id: r.meter.id } }">{{ r.meter.name }}</RouterLink>
        </p>
        <div v-else class="ds-md-meter">
          <label :for="'md-meter-' + key(r)">{{ t('datasources.masterData.noMeter') }}</label>
          <select :id="'md-meter-' + key(r)" v-model="chosenMeter[key(r)]" :disabled="readOnly || busy">
            <option :value="null">{{ t('datasources.masterData.chooseMeter') }}</option>
            <option v-for="c in r.candidates ?? []" :key="c.id" :value="c.id">{{ c.name }}</option>
          </select>
        </div>
        <p v-if="nothingToDo(r)" class="muted">{{ t('datasources.masterData.noChanges') }}</p>
        <ul v-else-if="r.meter" class="ds-md-changes">
          <li v-for="c in r.changes" :key="c.id">
            <label>
              <input v-model="checked[key(r)]" type="checkbox" :value="c.id" :disabled="readOnly || busy" />
              {{ changeText(c, t) }}
            </label>
          </li>
        </ul>
        <p v-if="r.skipped.length" class="muted adm-reason-line">{{ t('datasources.masterData.skipped', { list: r.skipped.join(', ') }) }}</p>
        <div v-if="!readOnly" class="ds-md-actions">
          <button type="button" class="btn btn-secondary" data-action="dismiss" :disabled="busy" @click="dismiss(r)">
            {{ nothingToDo(r) ? t('datasources.masterData.close') : t('datasources.masterData.dismiss') }}
          </button>
          <button v-if="!nothingToDo(r)" type="button" class="btn btn-primary" data-action="accept" :disabled="busy || !canAccept(r)" @click="accept(r)">
            {{ t('datasources.masterData.accept') }}
          </button>
        </div>
      </li>
    </ul>
    <details v-if="parts.done.length" class="ds-md-done">
      <summary>{{ t('datasources.masterData.done', { n: parts.done.length }) }}</summary>
      <ul>
        <li v-for="r in parts.done" :key="key(r)">
          {{ t('datasources.masterData.transaction', { id: r.transaction || '–' }) }} · {{ documentText(r.document, t) }} ·
          {{ t('datasources.masterData.validFrom', { date: dateOf(r.validFrom) }) }} · {{ t(`datasources.masterData.status.${r.status}`) }}
          <template v-if="r.meter"> · {{ r.meter.name }}</template>
        </li>
      </ul>
    </details>
  </section>
  <p v-else-if="failed" class="muted">{{ t('datasources.masterData.loadError') }}</p>
</template>
