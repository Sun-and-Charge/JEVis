<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { useLinkedSiteRef } from '../nav/useLinkedSite'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { listGroups, type AdminGroup } from '../api/admin'
import { groupDirectories, refId, refName, sortByName } from '../admin/admin'
import GroupEditDialog from '../components/admin/GroupEditDialog.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import TableCount from '../components/page/TableCount.vue'
import { matchesTerms, searchTerms } from '../modules/search'
import { useAdminStore } from '../stores/admin'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/admin.css'

/*
 * "Gruppen" (E10.1): the readable groups with site and member count; "Neue Gruppe" (with a writable group directory)
 * and a click on a group open the side panel (rename, members, delete).
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const admin = useAdminStore()

const groups = shallowRef<AdminGroup[]>([])
const state = ref<'loading' | 'ready' | 'error' | 'forbidden'>('loading')
const text = ref('')
const site = ref<number | null>(null)
const message = ref<string | null>(null)
let seq = 0

const sites = computed(() => sortByName(admin.scope?.sites ?? [], (s) => s.name, locale.value))
/* linked with the site picker in the top bar */
useLinkedSiteRef(site, () => sites.value)
const canCreate = computed(() => groupDirectories(admin.scope).length > 0)
const rows = computed(() => {
  const terms = searchTerms(text.value, locale.value)
  return sortByName(
    groups.value.filter((g) => matchesTerms(terms, [g.name, refName(g.site), g.path], locale.value)),
    (g) => g.name,
    locale.value,
  )
})

async function fetchList() {
  const current = ++seq
  state.value = 'loading'
  try {
    const list = await listGroups(auth.http, null, site.value)
    if (current !== seq) return
    groups.value = Array.isArray(list) ? list : []
    state.value = 'ready'
    if (editing.value && editing.value !== 'new') {
      const fresh = groups.value.find((g) => g.id === (editing.value as AdminGroup).id)
      if (fresh) editing.value = fresh
    }
  } catch (e) {
    if (current !== seq) return
    state.value = (e as { status?: number })?.status === 403 ? 'forbidden' : 'error'
  }
}

onMounted(async () => {
  await admin.load()
  await fetchList()
})
watch(site, fetchList)

const editing = shallowRef<AdminGroup | 'new' | null>(null)
const newDirectory = computed(() => {
  if (site.value == null) return null
  const s = admin.scope?.sites.find((x) => x.id === site.value)
  return s ? refId(s.groupDirectory) : null
})

function onSaved(g: AdminGroup, created: boolean) {
  if (created) message.value = t('admin.groups.created', { name: g.name })
  editing.value = g
  void fetchList()
}

function onDeleted(name: string) {
  editing.value = null
  message.value = t('admin.groups.deleted', { name })
  void fetchList()
}
</script>

<template>
  <section class="admin-page" aria-labelledby="adm-groups-title">
    <PageHeader :title="t('admin.nav.adminGroups')" title-id="adm-groups-title" :description="t('admin.groups.description')">
      <template v-if="canCreate" #primary>
        <button type="button" class="btn btn-primary" @click="editing = 'new'">{{ t('admin.groups.new') }}</button>
      </template>
    </PageHeader>

    <PageToolbar :label="t('modules.filters')">
      <div v-if="sites.length > 1" class="control">
        <label for="adm-groups-site">{{ t('modules.site') }}</label>
        <select id="adm-groups-site" v-model="site">
          <option :value="null">{{ t('modules.allSites') }}</option>
          <option v-for="s in sites" :key="s.id" :value="s.id">{{ s.name }}</option>
        </select>
      </div>
      <div class="control search">
        <label for="adm-groups-search">{{ t('modules.search') }}</label>
        <input id="adm-groups-search" v-model="text" type="search" :placeholder="t('admin.groups.searchPlaceholder')" />
      </div>
    </PageToolbar>
    <p v-if="message" class="alert alert-ok edit-result" role="status">{{ message }}</p>

    <LoadingState v-if="state === 'loading' && !groups.length" />
    <ErrorState v-else-if="state === 'forbidden'" :retry="false">{{ t('admin.forbidden') }}</ErrorState>
    <ErrorState v-else-if="state === 'error'" @retry="fetchList">{{ t('modules.loadError') }}</ErrorState>

    <template v-if="state === 'ready' || groups.length">
      <TableCount v-if="groups.length" :shown="rows.length" :total="groups.length" />
      <EmptyState v-if="!groups.length">
        {{ t('admin.groups.none') }}
        <template v-if="canCreate" #action><button type="button" class="btn btn-primary" @click="editing = 'new'">{{ t('admin.groups.new') }}</button></template>
      </EmptyState>
      <EmptyState v-else-if="!rows.length" kind="filtered">{{ t('admin.groups.empty') }}</EmptyState>
      <div v-else class="mod-table-wrap">
        <table class="mod-table">
          <caption class="visually-hidden">{{ t('admin.nav.adminGroups') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('admin.col.group') }}</th>
              <th scope="col">{{ t('admin.col.site') }}</th>
              <th scope="col">{{ t('admin.col.path') }}</th>
              <th scope="col" class="adm-num">{{ t('admin.col.members') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="g in rows" :key="g.id" class="mod-row">
              <th scope="row" class="adm-name">
                <button type="button" class="btn-link" @click="editing = g">{{ g.name }}</button>
              </th>
              <td>{{ refName(g.site) || '–' }}</td>
              <td class="muted">{{ g.path || '–' }}</td>
              <td class="adm-num">{{ g.members }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>

    <GroupEditDialog
      v-if="editing && admin.scope"
      :key="editing === 'new' ? 'new' : 'g' + editing.id"
      :group="editing === 'new' ? null : editing"
      :scope="admin.scope"
      :directory="newDirectory"
      @close="editing = null"
      @saved="onSaved"
      @deleted="onDeleted"
      @changed="fetchList"
    />
  </section>
</template>
