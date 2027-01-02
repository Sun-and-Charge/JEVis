<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import SiteFilterSelect from '../components/nav/SiteFilterSelect.vue'
import { useLinkedSiteFilter } from '../nav/useLinkedSite'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import TableCount from '../components/page/TableCount.vue'
import type { BadgeVariant } from '../components/page/badge'
import { filterShowing, revealEntry, useDeepLink } from '../nav/deepLink'
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { completeAppointment, loadAppointments, type Appointment, type AppointmentList } from '../api/modules'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import { useBusy, writeErrorKind, writeErrorText } from '../edit/edit'
import { localName } from '../api/navigation'
import AppointmentDetails from '../components/modules/AppointmentDetails.vue'
import { DEFAULT_APPOINTMENT_FILTER, dueState, filterAppointments, sortAppointments, type AppointmentFilter } from '../modules/appointments'
import { formatLocal, formatLocalDate } from '../modules/dates'
import { useNarrow } from '../modules/useNarrow'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/edit.css'

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const narrow = useNarrow()

const list = shallowRef<AppointmentList | null>(null)
const state = ref<'loading' | 'ready' | 'error'>('loading')
const filter = reactive<AppointmentFilter>({ ...DEFAULT_APPOINTMENT_FILTER })
useLinkedSiteFilter(filter)
const expanded = ref(new Set<number>())
let seq = 0

async function fetchList() {
  const current = ++seq
  state.value = 'loading'
  try {
    const result = await loadAppointments(auth.http)
    if (current !== seq) return
    list.value = result
    state.value = 'ready'
  } catch {
    if (current !== seq) return
    state.value = 'error'
  }
}

onMounted(fetchList)

const all = computed(() => list.value?.appointments ?? [])
const hasEntriesWithoutSite = computed(() => all.value.some((a) => !a.site))
const rows = computed(() => sortAppointments(filterAppointments(all.value, filter, locale.value)))

/* deep link ?id= (Tasks widget): show the entry with its details */
useDeepLink(
  () => !!list.value,
  async ({ id }) => {
    const entry = all.value.find((x) => x.id === id)
    if (!entry) return
    const shown = filterShowing(
      { ...filter },
      [{ text: '' }, { site: entry.site ? entry.site.id : 'all' }, { status: 'all' }],
      (f) => filterAppointments([entry], f, locale.value).length > 0,
    )
    Object.assign(filter, shown)
    if (!expanded.value.has(id)) expanded.value = new Set([...expanded.value, id])
    await revealEntry('ap', id)
  },
)

function toggle(id: number) {
  const next = new Set(expanded.value)
  if (!next.delete(id)) next.add(id)
  expanded.value = next
}

function stateLabel(a: Appointment): string {
  return t('appointments.state.' + dueState(a))
}

function recurrenceLabel(a: Appointment): string {
  if (!a.recurrence) return t('modules.none')
  const key = 'appointments.recurrence.' + a.recurrence
  return te(key) ? t(key) : a.recurrence
}

function reminderLabel(a: Appointment): string {
  if (a.reminderDays == null && !a.reminderDay) return t('modules.none')
  const parts: string[] = []
  if (a.reminderDays != null) parts.push(t('appointments.reminderDays', Math.max(0, a.reminderDays)))
  if (a.reminderDay) parts.push(t('appointments.reminderOn', { date: formatLocalDate(a.reminderDay, locale.value) }))
  return parts.join(', ')
}

function linkedLabel(a: Appointment): string {
  const o = a.linkedObject
  if (!o) return t('modules.none')
  if (!o.readable) return t('appointments.noAccess', { id: o.id })
  return o.name || `#${o.id}`
}

function siteLabel(a: Appointment): string {
  return a.site ? localName(a.site, locale.value) : t('modules.none')
}

const statusOptions = ['open', 'done', 'all'] as const

/* design system 11: overdue = warn, due soon = info, done = ok, open / unknown = neutral */
const STATE_BADGE: Record<string, BadgeVariant> = { overdue: 'warn', dueSoon: 'info', done: 'ok' }
const stateVariant = (a: Appointment): BadgeVariant => STATE_BADGE[dueState(a)] ?? 'neutral'

/* ---- E1: "Erledigt" ---- */

const anyWritable = computed(() => all.value.some((a) => a.canWrite && !!a.version))
const message = ref<{ ok: boolean; text: string } | null>(null)
const asking = ref<Appointment | null>(null)
const askError = ref<string | null>(null)
const { busy, run } = useBusy()

function askDone(a: Appointment) {
  message.value = null
  askError.value = null
  asking.value = a
}

function replace(entry: Appointment) {
  if (!list.value) return
  list.value = { ...list.value, appointments: list.value.appointments.map((a) => (a.id === entry.id ? entry : a)) }
}

async function markDone() {
  const a = asking.value
  if (!a) return
  await run(async () => {
    try {
      const updated = await completeAppointment(auth.http, a.id, a.version!)
      asking.value = null
      if (updated && typeof updated === 'object' && updated.id === a.id) replace(updated)
      else void fetchList()
      const recurring = !!a.recurrence && a.recurrence !== 'NONE'
      const next = updated?.status === 'OPEN' ? updated.due ?? updated.nextDue : null
      message.value = {
        ok: true,
        text: recurring && next ? t('moduleEdit.doneNext', { title: a.title, date: formatLocal(next, locale.value) }) : t('moduleEdit.doneSaved', { title: a.title }),
      }
    } catch (e) {
      const kind = writeErrorKind(e)
      // 409 changed meanwhile, 404 gone, 400 e.g. already done elsewhere: show the current list
      if (kind === 'conflict' || kind === 'notFound' || kind === 'invalid') {
        asking.value = null
        message.value = { ok: false, text: kind === 'conflict' ? t('moduleEdit.conflict') : writeErrorText(e, t) }
        void fetchList()
      } else {
        askError.value = writeErrorText(e, t)
      }
    }
  })
}
</script>

<template>
  <section class="appointments" aria-labelledby="ap-title">
    <PageHeader :title="t('modules.appointments')" title-id="ap-title" :description="t('appointments.description')">
      <template v-if="list?.today" #below>
        <p class="mod-asof">{{ t('appointments.today', { date: formatLocalDate(list.today, locale) }) }}</p>
      </template>
    </PageHeader>
    <InfoStrip v-if="list" class="read-only">{{ anyWritable ? t('moduleEdit.hint') : t('modules.readOnly') }}</InfoStrip>
    <p v-if="message" class="alert edit-result ap-message" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">{{ message.text }}</p>

    <LoadingState v-if="state === 'loading' && !list" />
    <ErrorState v-else-if="state === 'error'" @retry="fetchList">{{ t('modules.loadError') }}</ErrorState>

    <template v-if="list">
      <fieldset class="page-toolbar">
        <legend class="visually-hidden">{{ t('modules.filters') }}</legend>
        <SiteFilterSelect id="ap-site" v-model="filter.site" :without-site="hasEntriesWithoutSite" />
        <div class="control search">
          <label for="ap-search">{{ t('modules.search') }}</label>
          <input id="ap-search" v-model="filter.text" type="search" :placeholder="t('modules.searchPlaceholder')" />
        </div>
        <div class="control">
          <span class="seg-label" aria-hidden="true">{{ t('modules.status') }}</span>
          <div class="mod-seg" role="radiogroup" :aria-label="t('modules.status')">
            <label v-for="s in statusOptions" :key="s">
              <input v-model="filter.status" type="radio" name="ap-status" :value="s" />
              {{ t('appointments.filter.' + s) }}
            </label>
          </div>
        </div>
      </fieldset>

      <TableCount v-if="all.length" :shown="rows.length" :total="all.length" />
      <EmptyState v-if="!rows.length" :kind="all.length ? 'filtered' : 'empty'">{{ t('appointments.empty') }}</EmptyState>

      <ul v-else-if="narrow" class="mod-cards">
        <li v-for="a in rows" :key="a.id" class="mod-card" :class="'is-' + dueState(a)">
          <h2>{{ a.title }}</h2>
          <dl class="mod-dl">
            <dt>{{ t('appointments.col.status') }}</dt>
            <dd><StatusBadge :variant="stateVariant(a)">{{ stateLabel(a) }}</StatusBadge></dd>
            <dt>{{ t('appointments.col.due') }}</dt>
            <dd>{{ formatLocal(a.due, locale) || t('modules.none') }}</dd>
            <dt>{{ t('appointments.col.recurrence') }}</dt>
            <dd>{{ recurrenceLabel(a) }}</dd>
            <dt>{{ t('appointments.col.reminder') }}</dt>
            <dd>{{ reminderLabel(a) }}</dd>
            <dt>{{ t('appointments.col.site') }}</dt>
            <dd>{{ siteLabel(a) }}</dd>
            <dt>{{ t('appointments.col.linkedObject') }}</dt>
            <dd>{{ linkedLabel(a) }}</dd>
            <dt>{{ t('appointments.col.lastMail') }}</dt>
            <dd>{{ formatLocal(a.lastMail, locale) || t('modules.none') }}</dd>
          </dl>
          <button
            type="button"
            class="mod-toggle"
            :aria-expanded="expanded.has(a.id)"
            :aria-controls="'ap-c-' + a.id"
            :aria-label="t('modules.showDetails', { title: a.title })"
            @click="toggle(a.id)"
          >
            <span class="chevron" aria-hidden="true">›</span>{{ t('modules.details') }}
          </button>
          <div v-if="expanded.has(a.id)" :id="'ap-c-' + a.id" class="mod-details">
            <AppointmentDetails :entry="a" :busy="busy" @done="askDone(a)" />
          </div>
        </li>
      </ul>

      <div v-else class="mod-table-wrap">
        <table class="mod-table">
          <caption class="visually-hidden">{{ t('appointments.title') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('appointments.col.title') }}</th>
              <th scope="col">{{ t('appointments.col.due') }}</th>
              <th scope="col">{{ t('appointments.col.recurrence') }}</th>
              <th scope="col">{{ t('appointments.col.reminder') }}</th>
              <th scope="col">{{ t('appointments.col.status') }}</th>
              <th scope="col">{{ t('appointments.col.site') }}</th>
              <th scope="col">{{ t('appointments.col.linkedObject') }}</th>
              <th scope="col">{{ t('appointments.col.lastMail') }}</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="a in rows" :key="a.id">
              <tr class="mod-row" :class="'is-' + dueState(a)">
                <th scope="row" class="row-title">
                  <button
                    type="button"
                    class="mod-toggle"
                    :aria-expanded="expanded.has(a.id)"
                    :aria-controls="'ap-d-' + a.id"
                    :title="t('modules.showDetails', { title: a.title })"
                    @click="toggle(a.id)"
                  >
                    <span class="chevron" aria-hidden="true">›</span><span>{{ a.title }}</span>
                  </button>
                </th>
                <td class="nowrap">{{ formatLocal(a.due, locale) || t('modules.none') }}</td>
                <td>{{ recurrenceLabel(a) }}</td>
                <td>{{ reminderLabel(a) }}</td>
                <td><StatusBadge :variant="stateVariant(a)">{{ stateLabel(a) }}</StatusBadge></td>
                <td>{{ siteLabel(a) }}</td>
                <td :class="{ muted: a.linkedObject && !a.linkedObject.readable }">{{ linkedLabel(a) }}</td>
                <td class="nowrap">{{ formatLocal(a.lastMail, locale) || t('modules.none') }}</td>
              </tr>
              <tr v-if="expanded.has(a.id)" :id="'ap-d-' + a.id" class="mod-detail">
                <td colspan="8"><AppointmentDetails :entry="a" :busy="busy" @done="askDone(a)" /></td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>
    </template>

    <ConfirmDialog
      v-if="asking"
      :title="t('moduleEdit.doneTitle')"
      :message="t('moduleEdit.doneQuestion', { title: asking.title })"
      :confirm-label="t('moduleEdit.done')"
      :busy="busy"
      :error="askError"
      @confirm="markDone"
      @cancel="asking = null"
    />
  </section>
</template>

<style scoped>
.seg-label {
  font-size: var(--font-xs);
  font-weight: 600;
  color: var(--text-muted);
  margin-bottom: var(--space-1);
}

.row-title {
  font-weight: inherit;
  text-align: left;
  padding: var(--space-2) var(--space-2);
  border-bottom: 1px solid var(--line);
  vertical-align: top;
  color: inherit;
  font-size: inherit;
  white-space: normal;
  min-width: 12rem;
}
</style>
