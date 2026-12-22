<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { objectVideoPath, type WidgetConfig } from '../../api/dashboard'
import { useAuthBlob } from '../../dashboard/authBlob'
import { videoSettings } from '../../dashboard/video'
import { useAuthStore } from '../../stores/auth'

/**
 * Video widget (tender point 05): an uploaded MP4/WebM file of the dashboard, loaded with the token as blob URL.
 * Browsers only autoplay muted videos, so autoplay always starts muted; the controls are shown then to switch the
 * sound on (and whenever they are switched on).
 */
const props = defineProps<{ widget: WidgetConfig }>()
const { t } = useI18n()
const auth = useAuthStore()

const settings = computed(() => videoSettings(props.widget.config))
const path = computed(() => (settings.value.objectId ? objectVideoPath(settings.value.objectId) : null))
const video = useAuthBlob(auth.http, path)
</script>

<template>
  <div class="video">
    <video
      v-if="video.url.value"
      :key="video.url.value"
      :src="video.url.value"
      :autoplay="settings.autoplay"
      :loop="settings.loop"
      :muted="settings.muted"
      :controls="settings.controls"
      playsinline
      preload="auto"
      :aria-label="widget.title || widget.tooltip || t('dashboard.video.label')"
    ></video>
    <p v-else-if="video.state.value === 'loading'" class="msg" role="status">{{ t('dashboard.video.loading') }}</p>
    <p v-else-if="video.state.value === 'error'" class="msg">{{ t('dashboard.video.error') }}</p>
    <p v-else class="msg">{{ t('dashboard.video.none') }}</p>
  </div>
</template>

<style scoped>
.video {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #000;
}

video {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.msg {
  margin: 0;
  padding: 0.5em;
  color: #ddd;
  font-size: 0.9em;
  text-align: center;
}
</style>
