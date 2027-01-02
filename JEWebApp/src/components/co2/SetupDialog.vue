<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { previewSetup, runSetup, type Co2Row, type SetupPreviewItem, type SetupResult } from '../../api/co2'
import { co2ErrorText } from '../../co2/co2'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'

/*
 * R17 wizard "CO₂-Zeilen anlegen": first the preview (POST …/setup/preview: what would be created, updated or
 * skipped), then "Ausführen" (POST …/setup) with the same rows. No rows = all MISSING / CHANGED rows of the site.
 */

const props = defineProps<{ siteId: number; rowIds: number[]; rows: readonly Co2Row[] }>()
const emit = defineEmits<{ close: []; done: [result: SetupResult] }>()
const { t, te, locale } = useI18n()

/** readable reason of a skipped row; unknown codes as they are */
const reasonText = (reason: string | null | undefined) =>
  !reason ? '' : te('co2.setup.reason.' + reason) ? t('co2.setup.reason.' + reason) : reason
const auth = useAuthStore()
const { busy, run } = useBusy()

const items = shallowRef<SetupPreviewItem[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const error = ref<string | null>(null)
const names = computed(() => new Map(props.rows.map((r) => [r.id, r.name])))
const rowName = (item: SetupPreviewItem) => item.name ?? names.value.get(item.rowId) ?? String(item.rowId)
const actionable = computed(() => items.value.some((i) => i.action === 'CREATE' || i.action === 'UPDATE'))
const actionText = (a: string) => (['CREATE', 'UPDATE', 'SKIP'].includes(a) ? t('co2.setup.action.' + a) : a)
const actionClass = (a: string) => (a === 'CREATE' ? 'is-inProgress' : a === 'UPDATE' ? 'is-dueSoon' : 'is-unknown')

async function load() {
  state.value = 'loading'
  error.value = null
  try {
    items.value = await previewSetup(auth.http, props.siteId, props.rowIds, locale.value)
    state.value = 'ready'
  } catch (e) {
    error.value = co2ErrorText(e, t)
    state.value = 'error'
  }
}

onMounted(load)

async function apply() {
  error.value = null
  await run(async () => {
    try {
      emit('done', await runSetup(auth.http, props.siteId, props.rowIds, locale.value))
    } catch (e) {
      error.value = co2ErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="t('co2.setup.title')" :busy="busy" wide class="co2-setup-backdrop" @close="emit('close')">
    <p class="edit-hint">{{ t('co2.setup.hint') }}</p>
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('co2.setup.loading') }}</p>
    <template v-else-if="state === 'ready'">
      <p v-if="!items.length" class="muted co2-setup-empty">{{ t('co2.setup.empty') }}</p>
      <div v-else class="mod-table-wrap">
        <table class="mod-table co2-setup-table">
          <caption class="visually-hidden">{{ t('co2.setup.title') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('co2.setup.col.row') }}</th>
              <th scope="col">{{ t('co2.setup.col.action') }}</th>
              <th scope="col">{{ t('co2.setup.col.calc') }}</th>
              <th scope="col">{{ t('co2.setup.col.output') }}</th>
              <th scope="col">{{ t('co2.setup.col.expression') }}</th>
              <th scope="col">{{ t('co2.setup.col.reason') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in items" :key="item.rowId" class="co2-setup-item" :data-action="item.action">
              <th scope="row">{{ rowName(item) }}</th>
              <td><span class="mod-badge" :class="actionClass(item.action)">{{ actionText(item.action) }}</span></td>
              <td>{{ item.calcName ?? '–' }}</td>
              <td>{{ item.outputName ?? '–' }}</td>
              <td><code v-if="item.expression">{{ item.expression }}</code><template v-else>–</template></td>
              <td>{{ reasonText(item.reason) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
    <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>

    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="button" class="btn btn-primary edit-submit co2-setup-apply" :disabled="busy || state !== 'ready' || !actionable" @click="apply">
        {{ busy ? t('co2.setup.applying') : t('co2.setup.apply') }}
      </button>
    </template>
  </EditDialog>
</template>

<style>
/* the preview has six columns (row, action, calculation, output, formula, reason): wider than a normal dialog */
.co2-setup-backdrop .edit-dialog.is-wide {
  width: min(72rem, 100%);
}
</style>
