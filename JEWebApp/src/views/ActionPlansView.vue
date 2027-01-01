<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, reactive, useTemplateRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadActionPlans } from '../api/iso'
import ActionDetails from '../components/iso/ActionDetails.vue'
import ActionStats from '../components/iso/ActionStats.vue'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import IsoItemDialog from '../components/iso/IsoItemDialog.vue'
import IsoList from '../components/iso/IsoList.vue'
import { ACTION_COLUMNS, ACTION_DATE_FIELDS, actionOptions, actionRows, actionStatistics, DEFAULT_ACTION_COLUMNS, DEFAULT_ACTION_FILTER, filterActions, type ActionFilter, type ActionRow } from '../iso/actions'
import { ALL } from '../iso/filter'
import { ensureSavings } from '../iso/savings'
import { useIsoEditing, type ListHandle } from '../iso/useIsoEditing'
import { useLoader } from '../iso/useLoader'
import { formatLocalDate } from '../modules/dates'
import { useLinkedSiteFilter, useSitePlans } from '../nav/useLinkedSite'
import type { SiteFilter } from '../modules/search'
import SiteFilterSelect from '../components/nav/SiteFilterSelect.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import { useDeepLink } from '../nav/deepLink'
import { useNavPrefsStore } from '../stores/navPrefs'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/iso.css'

const { t, locale } = useI18n()
const auth = useAuthStore()
const { data, state, reload } = useLoader(() => loadActionPlans(auth.http, locale.value))
watch(locale, () => reload())

const filter = reactive<ActionFilter>({ ...DEFAULT_ACTION_FILTER })
const plans = computed(() => data.value?.plans ?? [])
const all = computed(() => actionRows(data.value))
const rows = computed(() => filterActions(all.value.filter((r) => scope.contains(r.plan.site)), filter, locale.value))
const options = computed(() => actionOptions(plans.value, filter.plan, locale.value))
const stats = computed(() => actionStatistics(rows.value, data.value?.today ?? new Date().toISOString().slice(0, 10), filter.from || null, options.value.statuses))
const dateFields = computed(() => ACTION_DATE_FIELDS.map((value) => ({ value, label: t('iso.actions.col.' + value) })))

/* plans of the site chosen in the top bar (follows it live) */
const { scope, shown: sitePlans } = useSitePlans(plans, filter)
/* site filter of the toolbar, linked with the picker in the top bar (the plans follow the picker) */
const siteFilter = reactive<{ site: SiteFilter }>({ site: 'all' })
useLinkedSiteFilter(siteFilter)
watch(
  () => filter.plan,
  () => {
    filter.status = ALL
    filter.medium = ALL
    filter.field = ALL
    filter.seu = ALL
  },
)

const listRef = useTemplateRef<ListHandle>('list')
const {
  editing,
  deleting,
  deleteError,
  deleteBusy,
  deleteLabel,
  message,
  creatable,
  writable,
  openCreate,
  openEdit,
  onSaved,
  onStale,
  askDelete,
  confirmDelete,
  cancelDelete,
  setAttachments,
} = useIsoEditing('actions', data, reload, () => filter.plan, () => listRef.value)

/* deep link ?plan=&id= (Tasks widget): switch to the plan's site, select the plan, open the item */
const navPrefs = useNavPrefsStore()
useDeepLink(
  () => !!data.value,
  async ({ id, plan }) => {
    const row = all.value.find((r) => r.item.id === id && (plan == null || r.plan.id === plan))
    const target = row?.plan ?? plans.value.find((x) => x.id === plan)
    if (!target) return
    if (!scope.contains(target.site)) {
      navPrefs.setSite(target.site ? target.site.id : 'all')
      await nextTick()
    }
    Object.assign(filter, { ...DEFAULT_ACTION_FILTER, plan: target.id })
    if (!row) return
    await nextTick()
    await listRef.value?.expand(id)
  },
)

/* R19: the column "Einsparung gemessen" loads the savings of the shown actions with a baseline while it is visible */
const shownColumns = reactive<{ ids: string[] }>({ ids: [] })
watch(
  [() => shownColumns.ids, rows],
  () => {
    if (!shownColumns.ids.includes('measuredSaving')) return
    void ensureSavings(auth.http, rows.value.filter((r) => !!r.item.baseline).map((r) => r.item.id))
  },
)

const rowTitle = (r: ActionRow) => [r.item.number, r.item.title].filter(Boolean).join(' – ')
</script>

<template>
  <section class="iso" aria-labelledby="iso-title">
    <PageHeader :title="t('modules.actionPlans')" title-id="iso-title" :description="t('iso.actions.description')">
      <template v-if="data?.today" #below>
        <p class="mod-asof">{{ t('appointments.today', { date: formatLocalDate(data.today, locale) }) }}</p>
      </template>
      <template v-if="creatable.length" #primary>
        <button type="button" class="btn btn-primary iso-new" @click="openCreate">{{ t('isoEdit.newTitle.actions') }}</button>
      </template>
    </PageHeader>
    <InfoStrip v-if="data && !writable" class="read-only">{{ t('iso.readOnly') }}</InfoStrip>
    <p v-if="message" class="alert edit-result iso-result" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">{{ message.text }}</p>

    <LoadingState v-if="state === 'loading' && !data" />
    <ErrorState v-else-if="state === 'error'" @retry="reload">{{ t('modules.loadError') }}</ErrorState>

    <EmptyState v-if="data && !plans.length">{{ t('iso.noPlans') }}</EmptyState>
    <template v-else-if="data && !sitePlans.length">
      <PageToolbar :label="t('modules.filters')">
        <SiteFilterSelect id="actions-site" v-model="siteFilter.site" />
      </PageToolbar>
      <EmptyState kind="filtered">{{ t('iso.noPlansAtSite') }}</EmptyState>
    </template>
    <IsoList
      v-else-if="data"
      ref="list"
      v-model:plan="filter.plan"
      v-model:text="filter.text"
      v-model:date-field="filter.dateField"
      v-model:from="filter.from"
      v-model:until="filter.until"
      module="actions"
      :plans="sitePlans"
      :rows="rows"
      :total="all.length"
      :columns="ACTION_COLUMNS"
      :default-columns="DEFAULT_ACTION_COLUMNS"
      :date-fields="dateFields"
      :row-title="rowTitle"
      :empty-text="t('iso.actions.empty')"
      @columns="shownColumns.ids = $event"
    >
      <template #site>
        <SiteFilterSelect id="actions-site" v-model="siteFilter.site" />
      </template>
      <template #filters>
        <div class="control">
          <label for="actions-status">{{ t('iso.actions.col.status') }}</label>
          <select id="actions-status" v-model="filter.status">
            <option :value="ALL">{{ t('iso.filter.all') }}</option>
            <option v-for="s in options.statuses" :key="s" :value="s">{{ s }}</option>
          </select>
        </div>
        <div v-if="options.media.length" class="control">
          <label for="actions-medium">{{ t('iso.actions.col.medium') }}</label>
          <select id="actions-medium" v-model="filter.medium">
            <option :value="ALL">{{ t('iso.filter.all') }}</option>
            <option v-for="m in options.media" :key="m.id" :value="m.id">{{ m.name }}</option>
          </select>
        </div>
        <div v-if="options.fields.length" class="control">
          <label for="actions-field">{{ t('iso.actions.col.field') }}</label>
          <select id="actions-field" v-model="filter.field">
            <option :value="ALL">{{ t('iso.filter.all') }}</option>
            <option v-for="f in options.fields" :key="f" :value="f">{{ f }}</option>
          </select>
        </div>
        <div v-if="options.seus.length" class="control">
          <label for="actions-seu">{{ t('iso.actions.col.seu') }}</label>
          <select id="actions-seu" v-model="filter.seu">
            <option :value="ALL">{{ t('iso.filter.all') }}</option>
            <option v-for="s in options.seus" :key="s" :value="s">{{ s }}</option>
          </select>
        </div>
      </template>
      <template #stats>
        <ActionStats :stats="stats" />
      </template>
      <template #detail="{ row }">
        <ActionDetails :row="row" @edit="openEdit(row.plan, row.item)" @remove="askDelete(row.plan, row.item)" @attachments="setAttachments(row.plan.id, row.item, $event)" @updated="onStale($event, row.plan.id)" />
      </template>
    </IsoList>

    <IsoItemDialog
      v-if="editing"
      kind="actions"
      :plan="editing.plan"
      :plans="editing.plans"
      :item="editing.item" :today="data?.today"
      @close="editing = null"
      @saved="onSaved"
      @stale="onStale"
    />
    <ConfirmDialog
      v-if="deleting"
      :title="t('isoEdit.deleteTitle')"
      :message="t('isoEdit.deleteQuestion', { title: deleteLabel })"
      :confirm-label="t('isoEdit.delete')"
      :busy="deleteBusy"
      :error="deleteError"
      danger
      @confirm="confirmDelete"
      @cancel="cancelDelete"
    />
  </section>
</template>
