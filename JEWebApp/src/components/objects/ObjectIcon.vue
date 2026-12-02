<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { ref, watch } from 'vue'
import type { TreeNode } from '../../api/objects'
import { classIconUrl } from '../../admin/classIcons'
import { useAuthStore } from '../../stores/auth'

/*
 * Icon of a tree node (E10.2): the icon of its class (`icon`: for a link the target's class) as the server has it,
 * loaded once per class; until then, or without class icon, a neutral icon for directory, link or object.
 */

const props = defineProps<{ node: Pick<TreeNode, 'isDirectory' | 'isLink'> & { icon?: string | null; jevisClass?: string | null } }>()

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
  <img v-if="src" class="obj-icon" :src="src" width="16" height="16" alt="" aria-hidden="true" @error="src = null" />
  <svg v-else class="obj-icon" viewBox="0 0 24 24" width="16" height="16" aria-hidden="true" focusable="false">
    <path v-if="node.isLink" d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
    <path v-else-if="node.isDirectory" d="M3 6h6l2 2h10v11H3z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" />
    <path v-else d="M6 3h8l4 4v14H6zM14 3v4h4" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" />
  </svg>
</template>
