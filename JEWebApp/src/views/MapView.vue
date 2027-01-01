<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, useId } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { HttpError } from '../api/http'
import { loadMap, setPosition, validLatitude, validLongitude, type MapData, type MapMissing, type MapPlace } from '../api/map'
import MapPanel from '../components/map/MapPanel.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import type { LatLon } from '../map/projection'
import { useAuthStore } from '../stores/auth'
import { useNavPrefsStore } from '../stores/navPrefs'
import '../styles/edit.css'

/*
 * Tender point 06: "Anlagen → Karte". Sites and buildings with coordinates as markers (state colours), the places
 * without coordinates below with "Position setzen": click on the map, check the numbers, save (writes the attributes
 * Latitude and Longitude, write right needed).
 */
const { t } = useI18n()
const auth = useAuthStore()
const navPrefs = useNavPrefsStore()
const router = useRouter()
const uid = useId()

const data = shallowRef<MapData | null>(null)
const state = ref<'loading' | 'ready' | 'error'>('loading')
const token = () => auth.accessToken()

async function load() {
  state.value = 'loading'
  try {
    data.value = await loadMap(auth.http)
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}
onMounted(load)

/* ---- Position setzen ---- */
const target = ref<MapMissing | null>(null)
const lat = ref('')
const lon = ref('')
const saving = ref(false)
const error = ref('')
const done = ref('')

function start(place: MapMissing) {
  target.value = place
  lat.value = ''
  lon.value = ''
  error.value = ''
  done.value = ''
}
function cancel() {
  target.value = null
  error.value = ''
}
const fmt = (v: number) => v.toFixed(6)
function onPick(p: LatLon) {
  lat.value = fmt(p.lat)
  lon.value = fmt(p.lon)
}
const parse = (s: string) => Number(String(s).trim().replace(',', '.'))
const latValid = computed(() => lat.value.trim() !== '' && validLatitude(parse(lat.value)))
const lonValid = computed(() => lon.value.trim() !== '' && validLongitude(parse(lon.value)))

async function save() {
  if (!target.value || !latValid.value || !lonValid.value) return
  saving.value = true
  error.value = ''
  try {
    await setPosition(auth.http, target.value.id, parse(lat.value), parse(lon.value))
    done.value = t('map.position.saved', { name: target.value.name })
    target.value = null
    await load()
  } catch (e) {
    error.value = e instanceof HttpError && e.status === 403 ? t('map.position.forbidden') : e instanceof HttpError && e.status === 409 ? t('map.position.conflict') : t('map.position.error')
  } finally {
    saving.value = false
  }
}

function openDashboard(place: MapPlace) {
  if (place.dashboard) void router.push({ name: 'dashboard', params: { id: place.dashboard.id } })
}
function openOverview(place: MapPlace) {
  navPrefs.setSite(place.site ? place.site.id : place.id)
  void router.push({ name: 'home' })
}
const missing = computed(() => data.value?.missing ?? [])
const className = (c: string) => (c === 'Organization' ? t('map.kinds.site') : c === 'Building' ? t('map.kinds.building') : c)
</script>

<template>
  <section class="map-page" :aria-labelledby="uid + '-title'">
    <PageHeader :title="t('modules.map')" :title-id="uid + '-title'" :description="t('map.description')" />
    <LoadingState v-if="state === 'loading'" kind="chart" />
    <ErrorState v-else-if="state === 'error'" @retry="load">{{ t('map.loadError') }}</ErrorState>
    <template v-else>
      <p v-if="done" class="alert alert-ok" role="status">{{ done }}</p>
      <div v-if="target" class="map-pick" role="group" :aria-labelledby="uid + '-pick'">
        <p :id="uid + '-pick'"><strong>{{ t('map.position.title', { name: target.name }) }}</strong> {{ t('map.position.hint') }}</p>
        <div class="map-pick-fields">
          <div class="edit-field">
            <label :for="uid + '-lat'">{{ t('map.position.lat') }}</label>
            <input :id="uid + '-lat'" v-model="lat" inputmode="decimal" :aria-invalid="lat !== '' && !latValid" />
          </div>
          <div class="edit-field">
            <label :for="uid + '-lon'">{{ t('map.position.lon') }}</label>
            <input :id="uid + '-lon'" v-model="lon" inputmode="decimal" :aria-invalid="lon !== '' && !lonValid" />
          </div>
          <button type="button" class="btn btn-primary" :disabled="saving || !latValid || !lonValid" @click="save">{{ saving ? t('map.position.saving') : t('map.position.save') }}</button>
          <button type="button" class="btn btn-secondary" :disabled="saving" @click="cancel">{{ t('edit.cancel') }}</button>
        </div>
        <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>
      </div>
      <div class="map-frame">
        <MapPanel :data="data" :token="token" :picking="!!target" @pick="onPick" @dashboard="openDashboard" @overview="openOverview" />
      </div>
      <EmptyState v-if="!data?.places.length">{{ t('map.noPlaces') }}</EmptyState>
      <section v-if="missing.length" class="map-missing" :aria-labelledby="uid + '-missing'">
        <h2 :id="uid + '-missing'">{{ t('map.missing.title') }}</h2>
        <ul>
          <li v-for="m in missing" :key="m.id">
            <span>{{ m.name }} <span class="muted">· {{ className(m.className) }}</span></span>
            <button type="button" class="btn btn-secondary btn-sm" :aria-pressed="target?.id === m.id ? 'true' : 'false'" @click="start(m)">{{ t('map.position.set') }}</button>
          </li>
        </ul>
      </section>
    </template>
  </section>
</template>

<style scoped>
.map-frame {
  position: relative;
  height: min(70vh, 640px);
  min-height: 320px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  overflow: hidden;
}

.map-pick {
  margin: 0 0 0.75rem;
  padding: 0.75rem;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.map-pick p {
  margin: 0 0 0.5rem;
}

.map-pick-fields {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 0.5rem 0.75rem;
}

.map-missing ul {
  margin: 0;
  padding: 0;
  list-style: none;
}

.map-missing li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
  padding: 0.4rem 0;
  border-bottom: 1px solid var(--line);
}

.map-missing h2 {
  margin: 1.25rem 0 0.4rem;
  font-size: var(--font-md);
}
</style>
