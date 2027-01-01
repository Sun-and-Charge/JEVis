<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { useSiteScope } from '../nav/useLinkedSite'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import RightsMatrixPanel from '../components/admin/RightsMatrixPanel.vue'
import ErrorState from '../components/page/ErrorState.vue'
import EmptyState from '../components/page/EmptyState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import SegmentedControl from '../components/page/SegmentedControl.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import { listGroups, listUsers, loadObjectRights, loadUserRights, type AdminGroup, type AdminUser, type ObjectRights, type UserRights } from '../api/admin'
import { flagRights, groupWithArea, refName, rightReasons, RIGHTS, sortByName, userName } from '../admin/admin'
import { writeErrorText } from '../edit/edit'
import { useAdminStore } from '../stores/admin'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/isoEdit.css'
import '../styles/admin.css'

/*
 * "Rechte" (E10.1 "Wer darf was?" + tender point 15 "Rechteübersicht", merged 2026-12-28) with three tabs (?tab=):
 * "Standort" (default): all accounts of a site against the areas (RightsMatrixPanel), a click on an account opens
 * "Benutzer" with it (?tab=user&user=<id>); "Benutzer": group memberships and roles (GET /web/admin/rights?user=);
 * "Objekt": for a site, a group or any object id the users with their effective rights and where they come from.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const admin = useAdminStore()

type Mode = 'site' | 'object' | 'user'
const route = useRoute()
const router = useRouter()
const queryTab = route?.query.tab
const mode = ref<Mode>(queryTab === 'object' || queryTab === 'user' ? queryTab : 'site')
const objectChoice = ref<string>('')
const objectId = ref('')
const userChoice = ref<number | null>(null)
const users = shallowRef<AdminUser[]>([])
const groups = shallowRef<AdminGroup[]>([])
const objectResult = shallowRef<ObjectRights | null>(null)
const userResult = shallowRef<UserRights | null>(null)
const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const error = ref<string | null>(null)
const problem = ref<string | null>(null)
let seq = 0

const sites = computed(() => sortByName(admin.scope?.sites ?? [], (s) => s.name, locale.value))
const sortedGroups = computed(() => sortByName(groups.value, (g) => g.name, locale.value))
/* the site chosen in the top bar is preselected as object (unless a group is chosen) */
const scope = useSiteScope()
watch(
  [scope.choice, sites],
  () => {
    const c = scope.choice.value
    const isSite = objectChoice.value === '' || sites.value.some((s) => String(s.id) === objectChoice.value)
    if (c !== 'all' && isSite && sites.value.some((s) => s.id === c)) objectChoice.value = String(c)
  },
  { immediate: true },
)
const sortedUsers = computed(() => sortByName(users.value, (u) => u.account, locale.value))

onMounted(async () => {
  await admin.load()
  const [u, g] = await Promise.all([listUsers(auth.http).catch(() => [] as AdminUser[]), listGroups(auth.http).catch(() => [] as AdminGroup[])])
  users.value = Array.isArray(u) ? u : []
  groups.value = Array.isArray(g) ? g : []
  const wanted = Number(route?.query.user)
  if (mode.value === 'user' && Number.isInteger(wanted) && wanted > 0) {
    userChoice.value = wanted
    await show()
  }
})

function chosenObject(): number | null {
  const typed = objectId.value.trim()
  if (typed) return /^\d+$/.test(typed) ? Number(typed) : NaN
  return objectChoice.value ? Number(objectChoice.value) : null
}

async function show() {
  problem.value = null
  error.value = null
  const current = ++seq
  let target: number | null
  if (mode.value === 'object') {
    target = chosenObject()
    if (target == null || Number.isNaN(target)) {
      problem.value = target == null ? 'admin.rightsView.chooseObject' : 'admin.rightsView.badId'
      return
    }
  } else {
    target = userChoice.value
    if (target == null) {
      problem.value = 'admin.rightsView.chooseUser'
      return
    }
  }
  state.value = 'loading'
  objectResult.value = null
  userResult.value = null
  try {
    if (mode.value === 'object') {
      const r = await loadObjectRights(auth.http, target)
      if (current !== seq) return
      objectResult.value = r
    } else {
      const r = await loadUserRights(auth.http, target)
      if (current !== seq) return
      userResult.value = r
    }
    state.value = 'ready'
  } catch (e) {
    if (current !== seq) return
    error.value = writeErrorText(e, t)
    state.value = 'error'
  }
}

function setMode(m: Mode) {
  mode.value = m
  state.value = 'idle'
  problem.value = null
  error.value = null
  if (router && route) void router.replace({ query: { ...route.query, tab: m === 'site' ? undefined : m, user: m === 'user' && userChoice.value != null ? String(userChoice.value) : undefined } })
}

/* the three views answer the same question "wer darf was?": a segmented control (design system 11) */
const modeOptions = computed(() => (['site', 'user', 'object'] as const).map((value) => ({ value, label: t('admin.rightsView.' + value) })))
const modeModel = computed<Mode>({ get: () => mode.value, set: (m) => m !== mode.value && setMode(m) })

/** a click on an account in the site table: its groups and roles */
async function openUser(id: number) {
  userChoice.value = id
  setMode('user')
  await show()
}

const reasonText = (sources: { group: string; roles: string[] }[]) =>
  sources.map((s) => (s.roles.length ? t('admin.rightsView.viaRoles', { group: groupWithArea(s.group, t), roles: s.roles.join(', ') }) : groupWithArea(s.group, t))).join('; ')
const userLabel = (u: AdminUser) => u.account + (userName(u) !== u.account ? ' (' + userName(u) + ')' : '')
</script>

<template>
  <section class="admin-page" aria-labelledby="adm-rights-title">
    <PageHeader :title="t('admin.nav.adminRights')" title-id="adm-rights-title" :description="t('admin.rightsView.description')" />

    <PageToolbar class="adm-rights-tabs" :label="t('admin.rightsView.by')">
      <div class="control">
        <span class="adm-seg-label" aria-hidden="true">{{ t('admin.rightsView.by') }}</span>
        <SegmentedControl v-model="modeModel" :options="modeOptions" :label="t('admin.rightsView.by')" />
      </div>
    </PageToolbar>

    <RightsMatrixPanel v-if="mode === 'site'" @user="openUser" />

    <form v-else class="page-toolbar adm-rights-form" novalidate @submit.prevent="show">
      <template v-if="mode === 'object'">
        <div class="control">
          <label for="adm-rights-object">{{ t('admin.rightsView.siteOrGroup') }}</label>
          <select id="adm-rights-object" v-model="objectChoice">
            <option value="">–</option>
            <optgroup v-if="sites.length" :label="t('admin.col.site')">
              <option v-for="s in sites" :key="'s' + s.id" :value="String(s.id)">{{ s.name }}</option>
            </optgroup>
            <optgroup v-if="sortedGroups.length" :label="t('admin.col.group')">
              <option v-for="g in sortedGroups" :key="'g' + g.id" :value="String(g.id)">{{ g.name }}{{ refName(g.site) ? ' (' + refName(g.site) + ')' : '' }}</option>
            </optgroup>
          </select>
        </div>
        <div class="control">
          <label for="adm-rights-id">{{ t('admin.rightsView.objectId') }}</label>
          <input id="adm-rights-id" v-model="objectId" type="text" inputmode="numeric" autocomplete="off" />
        </div>
      </template>
      <div v-else class="control">
        <label for="adm-rights-user">{{ t('admin.rightsView.user') }}</label>
        <select id="adm-rights-user" v-model="userChoice">
          <option :value="null">–</option>
          <option v-for="u in sortedUsers" :key="u.id" :value="u.id">{{ userLabel(u) }}</option>
        </select>
      </div>
      <div class="control adm-submit">
        <button type="submit" class="btn btn-primary" :disabled="state === 'loading'">{{ t('admin.rightsView.show') }}</button>
      </div>
    </form>
    <p v-if="problem" class="iso-field-error" role="alert">{{ t(problem) }}</p>

    <LoadingState v-if="state === 'loading'" />
    <ErrorState v-else-if="state === 'error'" @retry="show">{{ error }}</ErrorState>

    <template v-if="state === 'ready' && objectResult">
      <h2 class="adm-subtitle">{{ objectResult.objectName ?? objectResult.objectId }} <span class="muted">({{ objectResult.jevisClass }}, {{ objectResult.objectId }})</span></h2>
      <p class="muted">
        {{ t('admin.rightsView.owners') }}: {{ objectResult.ownerGroups.map((g) => groupWithArea(refName(g), t)).join(', ') || '–' }}
        <template v-if="objectResult.publicObject"> · {{ t('admin.rightsView.public') }}</template>
      </p>
      <InfoStrip v-if="!objectResult.complete">{{ t('admin.rightsView.incomplete') }}</InfoStrip>
      <EmptyState v-if="!objectResult.users.length">{{ t('admin.rightsView.nobody') }}</EmptyState>
      <div v-else class="mod-table-wrap">
        <table class="mod-table adm-rights-table">
          <caption class="visually-hidden">{{ t('admin.nav.adminRights') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('admin.col.account') }}</th>
              <th v-for="r in RIGHTS" :key="r" scope="col" class="adm-right-cell">{{ t('admin.rights.' + r) }}</th>
              <th scope="col">{{ t('admin.rightsView.reason') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="u in objectResult.users" :key="u.userId" :class="{ 'adm-disabled': !u.enabled }">
              <th scope="row">
                {{ u.userName ?? u.userId }}
                <StatusBadge v-if="u.sysAdmin" variant="accent" class="adm-badge">{{ t('admin.col.sysAdmin') }}</StatusBadge>
                <StatusBadge v-if="!u.enabled" variant="neutral" class="adm-badge">{{ t('admin.rightsView.disabled') }}</StatusBadge>
              </th>
              <td v-for="r in rightReasons(u)" :key="r.right" class="adm-right-cell" :title="reasonText(r.sources) || undefined">
                <span v-if="r.granted" :aria-label="t('admin.rightsView.yes')">✓</span>
                <span v-else aria-hidden="true">–</span>
              </td>
              <td class="adm-reason">
                <template v-if="u.sysAdmin">{{ t('admin.rightsView.sysAdminReason') }}</template>
                <template v-else>
                  <span v-for="r in rightReasons(u).filter((x) => x.granted && x.sources.length)" :key="r.right" class="adm-reason-line">
                    {{ t('admin.rights.' + r.right) }}: {{ reasonText(r.sources) }}
                  </span>
                  <span v-if="u.ownObject" class="adm-reason-line">{{ t('admin.rightsView.own') }}</span>
                  <span v-if="u.publicObject" class="adm-reason-line">{{ t('admin.rightsView.public') }}</span>
                </template>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>

    <template v-if="state === 'ready' && userResult">
      <h2 class="adm-subtitle">
        {{ userResult.userName ?? userResult.userId }}
        <StatusBadge v-if="userResult.sysAdmin" variant="accent" class="adm-badge">{{ t('admin.col.sysAdmin') }}</StatusBadge>
        <StatusBadge v-if="!userResult.enabled" variant="neutral" class="adm-badge">{{ t('admin.rightsView.disabled') }}</StatusBadge>
      </h2>
      <p v-if="userResult.sysAdmin" class="muted">{{ t('admin.rightsView.sysAdminReason') }}</p>
      <EmptyState v-if="!userResult.groups.length">{{ t('admin.users.noGroups') }}</EmptyState>
      <div v-else class="mod-table-wrap">
        <table class="mod-table adm-rights-table">
          <caption class="visually-hidden">{{ t('admin.users.section.groups') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('admin.col.group') }}</th>
              <th v-for="r in RIGHTS" :key="r" scope="col" class="adm-right-cell">{{ t('admin.rights.' + r) }}</th>
              <th scope="col">{{ t('admin.rightsView.roles') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="g in userResult.groups" :key="g.groupId">
              <th scope="row">{{ g.groupName ? groupWithArea(g.groupName, t) : g.groupId }}</th>
              <td v-for="r in RIGHTS" :key="r" class="adm-right-cell">
                <span v-if="flagRights(g).includes(r)" :aria-label="t('admin.rightsView.yes')">✓</span>
                <span v-else aria-hidden="true">–</span>
              </td>
              <td>{{ g.roles.map((x) => refName(x)).join(', ') || '–' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>
