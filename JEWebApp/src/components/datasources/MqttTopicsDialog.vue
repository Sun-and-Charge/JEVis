<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { browseMqtt, type MqttBrowseResult } from '../../api/datasources'
import { dataSourceErrorText } from '../../admin/datasources'
import { browseErrorText, browseResultOf, browseSeconds, channelPrefill, DEFAULT_FILTER, DEFAULT_SECONDS, filterProblem, MAX_SECONDS, valueText, type ChannelPrefill, type MqttPick } from '../../admin/mqtt'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'

/*
 * "Topics anzeigen" of an MQTT Broker source: listens on the broker for a few seconds (server side, with the source's
 * connection settings) and lists the topics with their last payload. A click on a plain value, a JSON path or a
 * Sparkplug metric opens "Neuer Kanal mit Datenreihe" with class, name, topic, format and path filled in.
 */

const props = defineProps<{ source: { id: number; name: string } }>()
const emit = defineEmits<{ close: []; pick: [prefill: ChannelPrefill] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `mqtt-${Math.random().toString(36).slice(2, 9)}`
const id = (s: string) => `${uid}-${s}`

const filter = ref(DEFAULT_FILTER)
const seconds = ref<number | string>(DEFAULT_SECONDS)
const result = shallowRef<MqttBrowseResult | null>(null)
const error = ref<string | null>(null)
const problem = computed(() => {
  const key = filterProblem(filter.value)
  return key ? t(key) : null
})

async function browse() {
  if (problem.value) return
  error.value = null
  await run(async () => {
    try {
      const answer = await browseMqtt(auth.http, props.source.id, { filter: filter.value.trim() || DEFAULT_FILTER, seconds: browseSeconds(seconds.value) })
      result.value = browseResultOf(answer)
    } catch (e) {
      error.value = browseErrorText(e, t, (x) => dataSourceErrorText(x, t))
    }
  })
}

function pick(p: MqttPick) {
  emit('pick', channelPrefill(p))
}
</script>

<template>
  <EditDialog :title="t('datasources.mqtt.title', { name: source.name })" :busy="busy" wide :described-by="id('hint')" @close="emit('close')">
    <form :id="id('form')" class="mqtt-browse-form" novalidate @submit.prevent="browse">
      <p :id="id('hint')" class="edit-hint">{{ t('datasources.mqtt.hint') }}</p>
      <div class="obj-clean-grid">
        <span class="edit-field">
          <label :for="id('filter')">{{ t('datasources.mqtt.filter') }}</label>
          <input :id="id('filter')" v-model="filter" type="text" maxlength="500" placeholder="werk/#" :disabled="busy" :aria-invalid="problem ? 'true' : undefined" :aria-describedby="id('filterh')" />
          <span :id="id('filterh')" class="edit-hint">{{ t('datasources.mqtt.filterHint') }}</span>
        </span>
        <span class="edit-field">
          <label :for="id('seconds')">{{ t('datasources.mqtt.seconds') }}</label>
          <input :id="id('seconds')" v-model="seconds" type="number" min="1" :max="MAX_SECONDS" step="1" :disabled="busy" />
        </span>
      </div>
      <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
      <p v-if="busy" class="muted" role="status">{{ t('datasources.mqtt.listening', { n: browseSeconds(seconds) }) }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>

    <template v-if="result">
      <p class="muted" role="status">
        {{ t('datasources.mqtt.summary', { topics: result.topics.length, messages: result.messages, seconds: result.seconds }) }}
        <template v-if="result.more"> {{ t('datasources.mqtt.more') }}</template>
      </p>
      <p v-if="!result.topics.length" class="edit-hint">{{ t('datasources.mqtt.none') }}</p>
      <div v-else class="mod-table-wrap mqtt-topics">
        <table class="mod-table">
          <caption class="visually-hidden">{{ t('datasources.mqtt.caption', { name: source.name }) }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('datasources.mqtt.col.topic') }}</th>
              <th scope="col">{{ t('datasources.mqtt.col.payload') }}</th>
              <th scope="col">{{ t('datasources.mqtt.col.values') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="x in result.topics" :key="x.topic" class="mod-row mqtt-topic" :data-topic="x.topic">
              <th scope="row">
                <code>{{ x.topic }}</code>
                <span class="muted adm-reason-line">
                  {{ t('datasources.mqtt.count', { n: x.count }) }}<template v-if="x.retained"> · {{ t('datasources.mqtt.retained') }}</template> · {{ t('datasources.mqtt.format.' + x.format) }}
                </span>
              </th>
              <td>
                <code class="mqtt-payload">{{ x.payload }}<template v-if="x.truncated">…</template></code>
                <span v-if="x.encoding === 'hex'" class="muted adm-reason-line">{{ t('datasources.mqtt.hex') }}</span>
              </td>
              <td>
                <ul class="mqtt-picks">
                  <li v-if="x.format === 'PLAIN'">
                    <button type="button" class="btn-link" data-pick="topic" @click="pick({ kind: 'topic', topic: x.topic })">
                      {{ x.numeric !== null ? valueText(x.numeric, locale) : t('datasources.mqtt.asText') }}
                    </button>
                  </li>
                  <li v-for="p in x.paths" :key="'p:' + p.path">
                    <button type="button" class="btn-link" data-pick="path" @click="pick({ kind: 'path', topic: x.topic, path: p.path })">
                      <code>{{ p.path }}</code> = {{ valueText(p.value, locale) }}
                    </button>
                  </li>
                  <li v-for="m in x.metrics" :key="'m:' + m.name">
                    <button type="button" class="btn-link" data-pick="metric" @click="pick({ kind: 'metric', topic: x.topic, metric: m.name })">
                      <code>{{ m.name }}</code> = {{ valueText(m.value, locale) }}
                    </button>
                  </li>
                </ul>
                <span v-if="x.format === 'JSON' && !x.paths.length" class="muted">{{ t('datasources.mqtt.noNumbers') }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="result.topics.length" class="edit-hint">{{ t('datasources.mqtt.pickHint') }}</p>
    </template>

    <template #footer>
      <button type="button" class="edit-btn edit-left" :disabled="busy" @click="emit('close')">{{ t('edit.close') }}</button>
      <button type="submit" :form="id('form')" class="btn btn-primary edit-submit" :disabled="busy || !!problem">
        {{ busy ? t('datasources.mqtt.busy') : result ? t('datasources.mqtt.again') : t('datasources.mqtt.browse') }}
      </button>
    </template>
  </EditDialog>
</template>
