<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import type { WidgetConfig, WidgetData } from '../../api/dashboard'
import type { MapPlace } from '../../api/map'
import { mapBlock } from '../../dashboard/mapWidget'
import { useNavPrefsStore } from '../../stores/navPrefs'
import { useAuthStore } from '../../stores/auth'
import MapPanel from '../map/MapPanel.vue'

/* Tender point 06: Map widget (block `map`); the data answer carries the GET /web/map answer of its scope. */
const props = defineProps<{ widget: WidgetConfig; data: WidgetData | undefined }>()
const auth = useAuthStore()
const navPrefs = useNavPrefsStore()
const router = useRouter()

const block = computed(() => mapBlock(props.widget))
const token = () => auth.accessToken()

function openDashboard(place: MapPlace) {
  if (place.dashboard) void router.push({ name: 'dashboard', params: { id: place.dashboard.id } })
}
function openOverview(place: MapPlace) {
  navPrefs.setSite(place.site ? place.site.id : place.id)
  void router.push({ name: 'home' })
}
</script>

<template>
  <div class="mapw" :aria-label="widget.title || undefined" role="group">
    <MapPanel
      :data="data?.map ?? null"
      :token="token"
      :zoom="block.zoom"
      :lat="block.lat"
      :lon="block.lon"
      :show-status="block.showStatus"
      @dashboard="openDashboard"
      @overview="openOverview"
    />
  </div>
</template>

<style scoped>
.mapw {
  position: relative;
  width: 100%;
  height: 100%;
  font-size: 13px;
}
</style>
