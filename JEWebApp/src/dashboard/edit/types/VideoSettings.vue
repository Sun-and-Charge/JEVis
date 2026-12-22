<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { HttpError } from '../../../api/http'
import { useAuthStore } from '../../../stores/auth'
import { uploadVideo } from '../typeApi'
import { objectId, useBlock, type TypeEditorProps } from './shared'
import './types.css'

/*
 * Video (tender point 05, block `video`): the video file (`objectID`, a "File" child of the dashboard, written as a
 * string like the Image widget) uploaded with POST /web/dashboards/{id}/videos — only for a saved dashboard, MP4 or
 * WebM up to 50 MB, no links to other sites — and the playback settings.
 */

const props = defineProps<TypeEditorProps>()
const { t } = useI18n()
const tt = (k: string, p?: Record<string, unknown>) => t('dashboardEdit.types.' + k, p ?? {})
const uid = useId()
const http = useAuthStore().http
const b = useBlock(props, 'video')

const videoId = computed(() => objectId(b.cfg.value.objectID))
const uploading = ref(false)
const uploadError = ref('')
const uploadedName = ref('')
watch(
  () => props.widget,
  () => {
    uploadError.value = ''
    uploadedName.value = ''
  },
)

async function onFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file || props.dashboardId == null) return
  uploading.value = true
  uploadError.value = ''
  try {
    const answer = await uploadVideo(http, props.dashboardId, file)
    b.set('objectID', String(answer.objectId))
    uploadedName.value = answer.name
  } catch (e) {
    const status = e instanceof HttpError ? e.status : 0
    uploadError.value = status === 413 ? tt('video.tooLarge') : status === 403 ? tt('video.forbidden') : status === 400 ? tt('video.noVideo') : tt('video.uploadError')
  } finally {
    uploading.value = false
    input.value = ''
  }
}

const FLAGS = ['autoplay', 'loop', 'muted', 'controls'] as const
const DEFAULTS: Record<(typeof FLAGS)[number], boolean> = { autoplay: true, loop: true, muted: true, controls: false }
</script>

<template>
  <fieldset class="ae-section dt-settings">
    <legend>{{ tt('video.tab') }}</legend>
    <p v-if="uploadedName" class="ae-hint" role="status">{{ tt('video.uploaded', { name: uploadedName }) }}</p>
    <p v-else-if="videoId" class="ae-hint">{{ tt('video.current', { id: videoId }) }}</p>
    <p v-else class="ae-hint">{{ tt('video.none') }}</p>

    <div v-if="dashboardId != null" class="edit-field">
      <label :for="uid + '-file'">{{ videoId ? tt('video.replace') : tt('video.file') }}</label>
      <div class="dt-file">
        <input
          :id="uid + '-file'"
          type="file"
          accept="video/mp4,video/webm,.mp4,.m4v,.webm"
          :disabled="uploading"
          :aria-describedby="uid + '-file-hint'"
          @change="onFile"
        />
      </div>
      <p :id="uid + '-file-hint'" class="ae-hint">{{ uploading ? tt('video.uploading') : tt('video.fileHint') }}</p>
      <p v-if="uploadError" class="ae-error" role="alert">{{ uploadError }}</p>
    </div>
    <p v-else class="ae-hint">{{ tt('video.saveFirst') }}</p>

    <label v-for="f in FLAGS" :key="f" class="ae-check">
      <input type="checkbox" :checked="b.bool(f, DEFAULTS[f])" @change="b.set(f, ($event.target as HTMLInputElement).checked)" />
      <span>{{ tt('video.' + f) }}</span>
    </label>
    <p v-if="b.bool('autoplay', true) && !b.bool('muted', true)" class="ae-hint">{{ tt('video.autoplayMuted') }}</p>
  </fieldset>
</template>
