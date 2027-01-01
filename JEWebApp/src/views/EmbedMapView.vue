<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'
import { HttpClient, HttpError } from '../api/http'
import { loadMap, type MapData, type MapPlace } from '../api/map'
import MapPanel from '../components/map/MapPanel.vue'
import { EmbedToken, takeTokenFromLocation } from '../map/embedToken'
import { parseMapBlock } from '../dashboard/mapWidget'

/*
 * Tender point 06: `/embed/map?scope=&zoom=&lat=&lon=&status=` without the app frame, for the Control Center's map
 * widget (JavaFX WebView). Token from `#token=…` (read once, removed from the address), renewed via
 * `window.jevisToken()`. "Dashboard öffnen" / "Übersicht" only when the CC offers the bridge `window.jevisOpen`
 * (the CC opens them in its own plugins).
 */
const { t } = useI18n()
const route = useRoute()

const token = new EmbedToken(typeof window !== 'undefined' ? takeTokenFromLocation(window.location, window.history) : null, () =>
  typeof window !== 'undefined' ? window.jevisToken : undefined,
)
const state = ref<'loading' | 'ready' | 'error' | 'expired'>('loading')
const http = new HttpClient({
  accessToken: () => token.get(),
  refresh: async () => token.refresh(),
  onUnauthorized: () => {
    state.value = 'expired'
  },
})

const one = (v: unknown) => (Array.isArray(v) ? v[0] : v)
const block = computed(() =>
  parseMapBlock({ objectID: one(route.query.scope), zoom: one(route.query.zoom), lat: one(route.query.lat), lon: one(route.query.lon), showStatus: one(route.query.status) !== 'false' }),
)
const data = shallowRef<MapData | null>(null)

async function load() {
  if (!token.get()) {
    state.value = 'expired'
    return
  }
  state.value = 'loading'
  try {
    data.value = await loadMap(http, block.value.objectId)
    state.value = 'ready'
  } catch (e) {
    /* onUnauthorized may have set 'expired' meanwhile */
    const current = state.value as string
    if (current === 'expired' || (e instanceof HttpError && e.status === 401)) state.value = 'expired'
    else state.value = 'error'
  }
}
onMounted(load)

/* the CC may add its bridge only after the page has loaded: check again when the map is shown and on focus */
const bridge = ref(false)
const checkBridge = () => { bridge.value = typeof window !== 'undefined' && typeof window.jevisOpen === 'function' }
onMounted(() => { checkBridge(); window.addEventListener('focus', checkBridge) })
watch(state, checkBridge)
onBeforeUnmount(() => window.removeEventListener('focus', checkBridge))
function openInCc(kind: 'dashboard' | 'overview', place: MapPlace) {
  const id = kind === 'dashboard' ? place.dashboard?.id : place.site?.id ?? place.id
  if (id != null) window.jevisOpen?.(kind, id)
}
</script>

<template>
  <main class="embed-map" :aria-label="t('map.label')">
    <p v-if="state === 'loading'" class="embed-msg" role="status">{{ t('map.loading') }}</p>
    <p v-else-if="state === 'expired'" class="embed-msg" role="alert">{{ t('map.embed.expired') }}</p>
    <p v-else-if="state === 'error'" class="embed-msg" role="alert">
      {{ t('map.loadError') }} <button type="button" class="btn-link" @click="load">{{ t('analysis.retry') }}</button>
    </p>
    <MapPanel
      v-else
      :data="data"
      :token="() => token.get()"
      :zoom="block.zoom"
      :lat="block.lat"
      :lon="block.lon"
      :show-status="block.showStatus"
      :links="bridge"
      @dashboard="openInCc('dashboard', $event)"
      @overview="openInCc('overview', $event)"
    />
  </main>
</template>

<style scoped>
.embed-map {
  position: fixed;
  inset: 0;
  margin: 0;
  font-size: var(--font-sm);
  background: var(--surface);
}

.embed-msg {
  margin: 1rem;
}
</style>
