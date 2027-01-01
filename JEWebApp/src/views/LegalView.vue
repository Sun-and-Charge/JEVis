<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, reactive, useTemplateRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadLegal } from '../api/iso'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import IsoItemDialog from '../components/iso/IsoItemDialog.vue'
import IsoList from '../components/iso/IsoList.vue'
import LegalDetails from '../components/iso/LegalDetails.vue'
import { ALL } from '../iso/filter'
import { DEFAULT_LEGAL_COLUMNS, DEFAULT_LEGAL_FILTER, filterLegal, LEGAL_COLUMNS, LEGAL_DATE_FIELDS, legalOptions, legalRows, type LegalFilter, type LegalRow } from '../iso/legal'
import { useIsoEditing, type ListHandle } from '../iso/useIsoEditing'
import { useLoader } from '../iso/useLoader'
import { useLinkedSiteFilter, useSitePlans } from '../nav/useLinkedSite'
import type { SiteFilter } from '../modules/search'
import SiteFilterSelect from '../components/nav/SiteFilterSelect.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/iso.css'

const { t, locale } = useI18n()
const auth = useAuthStore()
const { data, state, reload } = useLoader(() => loadLegal(auth.http))

const filter = reactive<LegalFilter>({ ...DEFAULT_LEGAL_FILTER })
const plans = computed(() => data.value?.plans ?? [])
const all = computed(() => legalRows(data.value))
const rows = computed(() => filterLegal(all.value.filter((r) => scope.contains(r.plan.site)), filter, locale.value))
const options = computed(() => legalOptions(plans.value, filter.plan, locale.value))
const dateFields = computed(() => LEGAL_DATE_FIELDS.map((value) => ({ value, label: t('iso.legal.col.' + value) })))
const relevanceOptions = ['all', 'relevant', 'notRelevant'] as const

/* plans of the site chosen in the top bar (follows it live) */
const { scope, shown: sitePlans } = useSitePlans(plans, filter)
/* site filter of the toolbar, linked with the picker in the top bar (the plans follow the picker) */
const siteFilter = reactive<{ site: SiteFilter }>({ site: 'all' })
useLinkedSiteFilter(siteFilter)
watch(
  () => filter.plan,
  () => {
    filter.category = ALL
    filter.scope = ALL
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
} = useIsoEditing('obligations', data, reload, () => filter.plan, () => listRef.value)

const rowTitle = (r: LegalRow) => [r.item.nr != null ? String(r.item.nr) : '', r.item.title].filter(Boolean).join(' – ')
const rowClass = (r: LegalRow) => (r.item.relevant === false ? 'is-done' : undefined)
</script>

<template>
  <section class="iso" aria-labelledby="iso-title">
    <PageHeader :title="t('modules.legal')" title-id="iso-title" :description="t('iso.legal.description')">
      <template v-if="creatable.length" #primary>
        <button type="button" class="btn btn-primary iso-new" @click="openCreate">{{ t('isoEdit.newTitle.obligations') }}</button>
      </template>
    </PageHeader>
    <InfoStrip v-if="data && !writable" class="read-only">{{ t('iso.readOnly') }}</InfoStrip>
    <p v-if="message" class="alert edit-result iso-result" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">{{ message.text }}</p>

    <LoadingState v-if="state === 'loading' && !data" />
    <ErrorState v-else-if="state === 'error'" @retry="reload">{{ t('modules.loadError') }}</ErrorState>

    <EmptyState v-if="data && !plans.length">{{ t('iso.noPlans') }}</EmptyState>
    <template v-else-if="data && !sitePlans.length">
      <PageToolbar :label="t('modules.filters')">
        <SiteFilterSelect id="legal-site" v-model="siteFilter.site" />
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
      module="legal"
      :plans="sitePlans"
      :rows="rows"
      :total="all.length"
      :columns="LEGAL_COLUMNS"
      :default-columns="DEFAULT_LEGAL_COLUMNS"
      :date-fields="dateFields"
      :row-title="rowTitle"
      :row-class="rowClass"
      :empty-text="t('iso.legal.empty')"
    >
      <template #site>
        <SiteFilterSelect id="legal-site" v-model="siteFilter.site" />
      </template>
      <template #filters>
        <div v-if="options.categories.length" class="control">
          <label for="legal-category">{{ t('iso.legal.col.category') }}</label>
          <select id="legal-category" v-model="filter.category">
            <option :value="ALL">{{ t('iso.filter.all') }}</option>
            <option v-for="c in options.categories" :key="c" :value="c">{{ c }}</option>
          </select>
        </div>
        <div v-if="options.scopes.length" class="control">
          <label for="legal-scope">{{ t('iso.legal.col.scope') }}</label>
          <select id="legal-scope" v-model="filter.scope">
            <option :value="ALL">{{ t('iso.filter.all') }}</option>
            <option v-for="s in options.scopes" :key="s" :value="s">{{ s }}</option>
          </select>
        </div>
        <div class="control">
          <span class="seg-label" aria-hidden="true">{{ t('iso.legal.col.relevant') }}</span>
          <div class="mod-seg" role="radiogroup" :aria-label="t('iso.legal.col.relevant')">
            <label v-for="r in relevanceOptions" :key="r">
              <input v-model="filter.relevance" type="radio" name="legal-relevance" :value="r" />
              {{ t('iso.legal.filter.' + r) }}
            </label>
          </div>
        </div>
      </template>
      <template #detail="{ row }">
        <LegalDetails :row="row" @edit="openEdit(row.plan, row.item)" @remove="askDelete(row.plan, row.item)" @attachments="setAttachments(row.plan.id, row.item, $event)" />
      </template>
    </IsoList>

    <IsoItemDialog
      v-if="editing"
      kind="obligations"
      :plan="editing.plan"
      :plans="editing.plans"
      :item="editing.item"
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
