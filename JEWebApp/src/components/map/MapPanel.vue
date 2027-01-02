<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { API } from '../../api/http'
import { placeState, TILES_PATH, type MapData, type MapPlace } from '../../api/map'
import { createMapRenderer, type MapRenderer } from '../../map/mapRenderer'
import type { LatLon } from '../../map/projection'
import '../../map/map.css'

/*
 * Tender point 06: the map of sites and buildings (map page, Map widget, embed page for the Control Center). Markers
 * coloured by state (alarm red, overdue orange, otherwise green); a marker opens a small box with the state and, with
 * `links`, "Dashboard öffnen" / "Übersicht". With `picking` a click on the map chooses a position (Position setzen).
 */
const props = withDefaults(
  defineProps<{
    data: MapData | null
    token: () => string | null
    zoom?: number | null
    lat?: number | null
    lon?: number | null
    showStatus?: boolean
    links?: boolean
    picking?: boolean
  }>(),
  { zoom: -1, lat: null, lon: null, showStatus: true, links: true, picking: false },
)
const emit = defineEmits<{ dashboard: [place: MapPlace]; overview: [place: MapPlace]; pick: [p: LatLon] }>()
const { t } = useI18n()

const el = ref<HTMLElement | null>(null)
const selected = ref<MapPlace | null>(null)
let renderer: MapRenderer | null = null
let observer: ResizeObserver | null = null

const attribution = computed(() => props.data?.attribution || t('map.attribution'))
const places = computed(() => props.data?.places ?? [])

function markerLabel(p: MapPlace): string {
  if (!props.showStatus) return p.name
  return `${p.name} – ${statusText(p)}`
}

function statusText(p: MapPlace): string {
  const s = p.status
  const parts: string[] = []
  if (s?.alarms) parts.push(t('map.status.alarms', { n: s.alarms }, s.alarms))
  if (s?.overdue) parts.push(t('map.status.overdue', { n: s.overdue }, s.overdue))
  if (s?.limits) parts.push(t('map.status.limits', { n: s.limits }, s.limits))
  return parts.length ? parts.join(', ') : t('map.status.ok')
}

function markers() {
  return places.value.map((p) => ({ id: p.id, lat: p.lat, lon: p.lon, state: props.showStatus ? placeState(p) : 'ok', label: markerLabel(p) }) as const)
}

/* the tiles file could not be read: plain background with the note */
const tilesFailed = ref(false)
let buildSeq = 0

async function build() {
  const seq = ++buildSeq
  renderer?.destroy()
  renderer = null
  if (!el.value) return
  const next = await createMapRenderer({
    container: el.value,
    tilesUrl: props.data?.tiles && !tilesFailed.value ? API + TILES_PATH : null,
    token: props.token,
    attribution: attribution.value,
    zoom: props.zoom,
    lat: props.lat,
    lon: props.lon,
    labels: { zoomIn: t('map.zoomIn'), zoomOut: t('map.zoomOut'), map: t('map.label') },
    onMarker: (id) => {
      if (props.picking) return
      selected.value = places.value.find((p) => p.id === id) ?? null
    },
    onClick: (p) => {
      if (props.picking) {
        renderer?.setPin(p)
        emit('pick', p)
      } else selected.value = null
    },
    onTilesFailed: () => {
      if (seq !== buildSeq || tilesFailed.value) return
      tilesFailed.value = true
      void build()
    },
  })
  if (seq !== buildSeq || !el.value) {
    next.destroy()
    return
  }
  renderer = next
  renderer.setMarkers(markers().map((m) => ({ ...m })))
  renderer.fit()
}

onMounted(() => {
  void build()
  if (typeof ResizeObserver !== 'undefined' && el.value) {
    observer = new ResizeObserver(() => renderer?.resize())
    observer.observe(el.value)
  }
})
onBeforeUnmount(() => {
  buildSeq++
  observer?.disconnect()
  renderer?.destroy()
  renderer = null
})
watch(
  () => [props.data, props.zoom, props.lat, props.lon, props.showStatus] as const,
  () => {
    tilesFailed.value = false
    void build()
  },
)
watch(
  () => props.picking,
  (on) => {
    if (!on) renderer?.setPin(null)
    selected.value = null
  },
)
</script>

<template>
  <div class="map-panel" :class="{ picking }">
    <div ref="el" class="map-area" />
    <p v-if="data && (!data.tiles || tilesFailed)" class="map-note">{{ t('map.noTiles') }}</p>
    <div v-if="selected" class="map-box" role="dialog" :aria-label="selected.name">
      <button type="button" class="map-box-close" :aria-label="t('map.close')" :title="t('map.close')" @click="selected = null">×</button>
      <strong>{{ selected.name }}</strong>
      <span v-if="selected.site && selected.site.id !== selected.id" class="map-box-site">{{ selected.site.name }}</span>
      <span v-if="showStatus" class="map-box-status" :class="'st-' + placeState(selected)">{{ statusText(selected) }}</span>
      <span v-if="links" class="map-box-actions">
        <button v-if="selected.dashboard" type="button" class="btn btn-secondary btn-sm" @click="emit('dashboard', selected)">{{ t('map.openDashboard') }}</button>
        <button type="button" class="btn btn-secondary btn-sm" @click="emit('overview', selected)">{{ t('map.overview') }}</button>
      </span>
    </div>
  </div>
</template>

<style scoped>
.map-panel {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 0;
  /* Leaflet panes use z-index up to 1000: keep them inside (below the editor overlay and sticky bars) */
  isolation: isolate;
}

.map-area {
  position: absolute;
  inset: 0;
}

.picking .map-area :deep(.jm-map) {
  cursor: crosshair;
}

.map-note {
  position: absolute;
  z-index: 1000;
  left: 8px;
  top: 8px;
  max-width: calc(100% - 60px);
  margin: 0;
  padding: 0.25rem 0.5rem;
  font-size: var(--font-xs);
  background: rgba(255, 255, 255, 0.9);
  border-radius: var(--radius-sm);
}

.map-box {
  position: absolute;
  left: 8px;
  bottom: 24px;
  z-index: 1000;
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  max-width: min(22rem, calc(100% - 16px));
  padding: 0.6rem 2rem 0.6rem 0.75rem;
  font-size: var(--font-sm);
  background: var(--surface);
  border-radius: var(--radius-md);
  box-shadow: 0 2px 10px rgba(0, 0, 0, 0.25);
}

.map-box-close {
  position: absolute;
  top: 2px;
  right: 4px;
  width: 1.6rem;
  height: 1.6rem;
  font-size: var(--font-md);
  background: none;
  border: none;
  cursor: pointer;
}

.map-box-site {
  color: var(--text-muted);
}

.st-alarm {
  color: var(--error);
}

.st-overdue {
  color: var(--warn);
}

.map-box-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.4rem;
  margin-top: 0.2rem;
}
</style>
