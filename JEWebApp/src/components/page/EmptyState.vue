<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/*
 * Design system 12: empty state: icon, one sentence what is missing, one action if the user may do it (slot
 * "action"). Kinds: empty (nothing yet), filtered (no hits), noRight (only shared entries are shown).
 */
const props = withDefaults(defineProps<{ kind?: 'empty' | 'filtered' | 'noRight' }>(), { kind: 'empty' })
const ICONS = { empty: '○', filtered: '⌕', noRight: '🔒︎' } as const
</script>

<template>
  <div class="empty-state" :class="'empty-' + props.kind" role="status">
    <span class="empty-state-icon" aria-hidden="true">{{ ICONS[props.kind] }}</span>
    <p class="empty-state-text"><slot /></p>
    <div v-if="$slots.action" class="empty-state-action"><slot name="action" /></div>
  </div>
</template>
