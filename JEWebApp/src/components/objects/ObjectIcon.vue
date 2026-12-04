<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { ref, watch } from 'vue'
import type { TreeNode } from '../../api/objects'
import { classIconUrl } from '../../admin/classIcons'
import { useAuthStore } from '../../stores/auth'

/*
 * Icon of a tree node (E10.2): the icon of its class (`icon`: for a link the target's class) as the server has it,
 * loaded once per class; until then, or without class icon, a neutral icon for directory, link or object.
 * Origin of a row (as the Control Center tree): the output of a calculation gets a calculator icon instead, the target
 * of a data source object a small plug badge on its class icon.
 */

const props = defineProps<{
  node: Pick<TreeNode, 'isDirectory' | 'isLink'> & { icon?: string | null; jevisClass?: string | null; origin?: TreeNode['origin'] }
}>()

const auth = useAuthStore()
const src = ref<string | null>(null)

watch(
  () => props.node.icon || props.node.jevisClass || null,
  (cls) => {
    src.value = null
    if (!cls) return
    void classIconUrl(auth.http, cls).then((url) => {
      if ((props.node.icon || props.node.jevisClass || null) === cls) src.value = url
    })
  },
  { immediate: true },
)
</script>

<template>
  <svg v-if="node.origin === 'calculation'" class="obj-icon obj-icon-calc" data-origin="calculation" viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" focusable="false">
    <rect x="5" y="2.5" width="14" height="19" rx="2" fill="none" stroke="currentColor" stroke-width="2" />
    <path d="M8 6.5h8M8.5 11h1M11.5 11h1M14.5 11h1M8.5 14.5h1M11.5 14.5h1M14.5 14.5h1M8.5 18h1M11.5 18h1M14.5 18h1" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
  </svg>
  <span v-else class="obj-icon-wrap" :data-origin="node.origin || undefined">
    <img v-if="src" class="obj-icon" :src="src" width="16" height="16" alt="" aria-hidden="true" @error="src = null" />
    <svg v-else class="obj-icon" viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" focusable="false">
      <path v-if="node.isLink" d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
      <path v-else-if="node.isDirectory" d="M3 6h6l2 2h10v11H3z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" />
      <path v-else d="M6 3h8l4 4v14H6zM14 3v4h4" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" />
    </svg>
    <svg v-if="node.origin === 'channel'" class="obj-icon-badge" viewBox="0 0 12 12" width="9" height="9" aria-hidden="true" focusable="false">
      <circle cx="6" cy="6" r="5.5" fill="var(--sun, #ffde00)" />
      <path d="M4.5 2.5v2M7.5 2.5v2M3.5 4.5h5v1.5a2.5 2.5 0 0 1-5 0zM6 8.5v1.5" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" />
    </svg>
  </span>
</template>

<style scoped>
.obj-icon-wrap {
  position: relative;
  display: inline-flex;
  flex: none;
}
.obj-icon-calc {
  flex: none;
}
.obj-icon-badge {
  position: absolute;
  right: -3px;
  bottom: -3px;
  color: var(--blueberry, #1a2a45);
}
</style>
