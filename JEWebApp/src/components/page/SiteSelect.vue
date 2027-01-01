<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/*
 * Design system 5: site select at the start of the toolbar of single-site pages. Use with useSingleSite(): never
 * empty, linked with the top bar picker. Sub-sites are indented.
 */
import { useI18n } from 'vue-i18n'
import type { SiteChoice } from '../../nav/catalog'

const props = withDefaults(defineProps<{ options: readonly SiteChoice[]; id?: string; label?: string }>(), { id: 'page-site', label: undefined })
const model = defineModel<number | null>({ required: true })
const { t } = useI18n()
</script>

<template>
  <div class="control site-select">
    <label :for="props.id">{{ props.label ?? t('page.site') }}</label>
    <select :id="props.id" v-model="model" :disabled="props.options.length < 2">
      <option v-for="option in props.options" :key="option.id" :value="option.id">{{ '\u2003'.repeat(option.depth) + option.name }}</option>
    </select>
  </div>
</template>
