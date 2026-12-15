<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { SiteFilter } from '../../modules/search'
import { siteChoices } from '../../nav/catalog'
import { useNavigationStore } from '../../stores/navigation'

/*
 * Site filter of a module list: the same sites as the picker in the top bar (sub-sites indented), linked with it by
 * useLinkedSiteFilter; "ohne Standort" if the list has entries without site.
 */

const props = defineProps<{ id: string; withoutSite?: boolean }>()
const model = defineModel<SiteFilter>({ required: true })

const { t, locale } = useI18n()
const nav = useNavigationStore()
const choices = computed(() => siteChoices(nav.data, locale.value))
const indent = (depth: number) => '   '.repeat(depth)

const value = computed({
  get: () => String(model.value),
  set: (v: string) => (model.value = v === 'all' || v === 'none' ? v : Number(v)),
})
const shown = computed(() => choices.value.length > 1 || (choices.value.length > 0 && props.withoutSite))
</script>

<template>
  <div v-if="shown" class="control">
    <label :for="id">{{ t('modules.site') }}</label>
    <select :id="id" v-model="value">
      <option value="all">{{ t('modules.allSites') }}</option>
      <option v-for="s in choices" :key="s.id" :value="String(s.id)">{{ indent(s.depth) + s.name }}</option>
      <option v-if="withoutSite" value="none">{{ t('modules.noSite') }}</option>
    </select>
  </div>
</template>
