<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Design system 6: the "⋯" menu for rarely used page or row actions. Items are buttons or links with role="menuitem". */
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'

const props = withDefaults(defineProps<{ label?: string; small?: boolean }>(), { label: undefined, small: false })
const open = defineModel<boolean>('open', { default: false })
const { t } = useI18n()
const root = ref<HTMLElement | null>(null)
const button = ref<HTMLButtonElement | null>(null)

function onDocument(event: MouseEvent) {
  if (root.value && !root.value.contains(event.target as Node)) open.value = false
}
function onKey(event: KeyboardEvent) {
  if (event.key === 'Escape' && open.value) {
    open.value = false
    button.value?.focus()
  }
}
watch(open, async (value) => {
  if (value) {
    document.addEventListener('mousedown', onDocument)
    document.addEventListener('keydown', onKey)
    await nextTick()
    root.value?.querySelector<HTMLElement>('[role="menuitem"]')?.focus()
  } else {
    document.removeEventListener('mousedown', onDocument)
    document.removeEventListener('keydown', onKey)
  }
})
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocument)
  document.removeEventListener('keydown', onKey)
})
</script>

<template>
  <div ref="root" class="more-menu">
    <button ref="button" type="button" class="btn btn-secondary btn-icon" :class="{ 'btn-sm': props.small }" aria-haspopup="menu" :aria-expanded="open" :aria-label="props.label ?? t('page.more')" :title="props.label ?? t('page.more')" @click="open = !open">⋯</button>
    <div v-if="open" class="more-menu-list" role="menu" @click="open = false">
      <slot />
    </div>
  </div>
</template>
