<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/*
 * Design system 6: page header. Title (= menu label, or the entry name with a breadcrumb), one sentence what the page
 * is for, page actions top right: at most two secondary buttons (slot "actions"), the "⋯" menu (slot "more") and one
 * primary action (slot "primary").
 */
import { ref, useSlots } from 'vue'
import { useI18n } from 'vue-i18n'
import MoreMenu from './MoreMenu.vue'

const props = defineProps<{
  title: string
  description?: string | null
  /** "Gruppe › Seite" above the title of detail pages */
  breadcrumb?: readonly { label: string; to?: string | object }[]
  /** id of the h1 (for aria-labelledby of the page section) */
  titleId?: string
}>()
const slots = useSlots()
const { t } = useI18n()
/* slots are not reactive: checked at each render, not in a computed */
const hasActions = () => !!(slots.actions || slots.more || slots.primary)
const moreOpen = ref(false)
</script>

<template>
  <header class="page-header">
    <nav v-if="props.breadcrumb?.length" class="page-breadcrumb" :aria-label="t('page.breadcrumb')">
      <template v-for="(crumb, i) in props.breadcrumb" :key="i">
        <RouterLink v-if="crumb.to" :to="crumb.to">{{ crumb.label }}</RouterLink>
        <span v-else>{{ crumb.label }}</span>
        <span class="page-breadcrumb-sep" aria-hidden="true">›</span>
      </template>
    </nav>
    <div class="page-header-row">
      <div class="page-header-text">
        <h1 :id="props.titleId">{{ props.title }}<slot name="title-after" /></h1>
        <p v-if="props.description" class="page-description">{{ props.description }}</p>
        <slot name="below" />
      </div>
      <div v-if="hasActions()" class="page-actions">
        <slot name="actions" />
        <MoreMenu v-if="slots.more" v-model:open="moreOpen"><slot name="more" /></MoreMenu>
        <slot name="primary" />
      </div>
    </div>
  </header>
</template>
