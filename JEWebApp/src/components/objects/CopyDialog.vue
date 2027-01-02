<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { cancelJob, loadJob, startCopy, type CopyJob, type TreeNode } from '../../api/objects'
import { jobFinished, jobProgress, nodeName, objectErrorText, validCount } from '../../admin/objects'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'
import ObjectTree from './ObjectTree.vue'

/*
 * "Kopieren" (E10.2, with data): target, name, count and the options Unterstruktur / Messwerte / Einstellungen /
 * Verweise anpassen; the copy runs as a job on the server, the dialog shows its progress (GET jobs/{id} every second),
 * can cancel it (created objects stay) and lists the created objects.
 */

const props = defineProps<{ source: { id: number; name: string; hasChildren?: boolean }; open?: number | null }>()
const emit = defineEmits<{ close: []; done: [parent: number, created: { id: number; name: string }[]] }>()

const POLL_MS = 1000

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `obj-copy-${Math.random().toString(36).slice(2, 9)}`
const id = (s: string) => `${uid}-${s}`

const target = shallowRef<TreeNode | null>(null)
const name = ref(props.source.name)
const count = ref(1)
const recursive = ref(true)
const withValues = ref(false)
const withSettings = ref(true)
const remapTargets = ref(true)
const problem = ref<string | null>(null)
const error = ref<string | null>(null)

const jobId = ref<string | number | null>(null)
const job = shallowRef<CopyJob | null>(null)
const pollError = ref(false)
const cancelling = ref(false)
let timer: ReturnType<typeof setTimeout> | null = null
let stopped = false

const progress = computed(() => jobProgress(job.value))
const finished = computed(() => jobFinished(job.value))
const created = computed(() => job.value?.created ?? [])

async function start() {
  problem.value = null
  error.value = null
  if (!target.value) return void (problem.value = t('objects.problem.target'))
  if (!name.value.trim()) return void (problem.value = t('admin.problem.name'))
  if (!validCount(count.value)) return void (problem.value = t('objects.problem.count'))
  const parent = target.value
  await run(async () => {
    try {
      const answer = await startCopy(auth.http, props.source.id, {
        parent: parent.id,
        name: name.value.trim(),
        count: count.value,
        recursive: recursive.value,
        withValues: withValues.value,
        withSettings: withSettings.value,
        remapTargets: remapTargets.value,
      })
      jobId.value = answer.job
      job.value = { state: 'running', created: [] }
      await poll()
    } catch (e) {
      error.value = objectErrorText(e, t)
    }
  })
}

async function poll() {
  if (jobId.value == null || stopped) return
  try {
    job.value = await loadJob(auth.http, jobId.value)
    pollError.value = false
  } catch {
    pollError.value = true
  }
  if (stopped) return
  if (finished.value) {
    emit('done', target.value!.id, created.value.map((c) => ({ id: c.id, name: c.name })))
    return
  }
  timer = setTimeout(poll, POLL_MS)
}

async function cancel() {
  if (jobId.value == null) return
  cancelling.value = true
  try {
    await cancelJob(auth.http, jobId.value)
  } catch {
    /* the next poll shows the state */
  } finally {
    cancelling.value = false
  }
}

onBeforeUnmount(() => {
  stopped = true
  if (timer) clearTimeout(timer)
})

const numberText = (n: number | null | undefined) => (n == null ? '–' : n.toLocaleString(locale.value))
</script>

<template>
  <EditDialog :title="t('objects.copyTitle', { name: source.name })" :busy="busy" wide @close="(!jobId || finished) && emit('close')">
    <form v-if="!jobId" :id="id('form')" novalidate @submit.prevent="start">
      <p class="edit-hint">{{ t('objects.copyHint') }}</p>
      <ObjectTree class="obj-picker-tree" :label="t('objects.targetTree')" :selected="target?.id ?? null" :open="open ?? null" :pickable="(n) => n.canCreate" @select="target = $event" />
      <p class="obj-picked" role="status">{{ target ? t('objects.targetChosen', { name: nodeName(target) }) : t('objects.pickHint') }}</p>
      <div class="iso-edit-grid">
        <div class="edit-field">
          <label :for="id('name')">{{ t('objects.field.name') }}<span class="iso-req" aria-hidden="true"> *</span></label>
          <input :id="id('name')" v-model="name" type="text" maxlength="200" :disabled="busy" />
        </div>
        <div class="edit-field">
          <label :for="id('count')">{{ t('objects.field.count') }}</label>
          <input :id="id('count')" v-model.number="count" type="number" min="1" max="99" step="1" :disabled="busy" />
        </div>
      </div>
      <fieldset class="edit-field adm-checks obj-copy-options">
        <legend>{{ t('objects.copyOptions') }}</legend>
        <label class="adm-check"><input v-model="recursive" type="checkbox" :disabled="busy" /> {{ t('objects.opt.recursive') }}</label>
        <label class="adm-check"><input v-model="withValues" type="checkbox" :disabled="busy" /> {{ t('objects.opt.withValues') }}</label>
        <label class="adm-check"><input v-model="withSettings" type="checkbox" :disabled="busy" /> {{ t('objects.opt.withSettings') }}</label>
        <label class="adm-check"><input v-model="remapTargets" type="checkbox" :disabled="busy" /> {{ t('objects.opt.remapTargets') }}</label>
        <span class="edit-hint">{{ t('objects.copyOptionsHint') }}</span>
      </fieldset>
      <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>

    <section v-else class="obj-job" :aria-label="t('objects.progress')">
      <p role="status" class="obj-job-state">
        {{ t('objects.job.' + (job?.state ?? 'running')) }}
        <template v-if="job && (job.objects != null || job.samples != null)">
          · {{ t('objects.jobCounts', { objects: numberText(job.objects), samples: numberText(job.samples) }) }}
        </template>
      </p>
      <progress class="obj-progress" max="100" :value="progress ?? undefined" :aria-label="t('objects.progress')">{{ progress ?? '' }}</progress>
      <p v-if="progress != null" class="muted">{{ progress }} %<template v-if="job?.current && !finished"> · {{ job.current }}</template></p>
      <p v-if="pollError" class="alert alert-error" role="alert">{{ t('objects.jobPollError') }}</p>
      <ul v-if="job?.errors?.length" class="obj-job-errors">
        <li v-for="(e, i) in job.errors" :key="i" class="iso-field-error">{{ e }}</li>
      </ul>
      <template v-if="created.length">
        <h3 class="adm-subtitle">{{ t('objects.created') }}</h3>
        <ul class="obj-created">
          <li v-for="c in created" :key="c.id">{{ c.name }} <span class="muted">({{ c.id }})</span></li>
        </ul>
      </template>
    </section>

    <template #footer>
      <template v-if="!jobId">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
        <button type="submit" class="btn btn-primary edit-submit" :form="id('form')" :disabled="busy || !target">{{ busy ? t('edit.saving') : t('objects.copy') }}</button>
      </template>
      <template v-else>
        <button v-if="!finished" type="button" class="btn btn-secondary is-danger edit-left" :disabled="cancelling" @click="cancel">{{ t('objects.cancelCopy') }}</button>
        <button v-else type="button" class="btn btn-primary edit-submit" @click="emit('close')">{{ t('edit.close') }}</button>
      </template>
    </template>
  </EditDialog>
</template>
