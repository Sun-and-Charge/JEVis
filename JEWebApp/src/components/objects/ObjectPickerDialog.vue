<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadObject, type TreeNode } from '../../api/objects'
import { nodeName } from '../../admin/objects'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'
import ObjectTree from './ObjectTree.vue'

/*
 * Choosing a target object (E10.2, objectTarget / attributeTarget / calculation inputs): the object tree with
 * search; in attribute mode the attributes of the chosen object follow (default "Value").
 */

const props = withDefaults(
  defineProps<{ title: string; mode?: 'object' | 'attribute'; selected?: number | null; open?: number | null; pickable?: (n: TreeNode) => boolean; hint?: string | null }>(),
  {
    mode: 'object',
    selected: null,
    open: null,
    pickable: undefined,
    hint: null,
  },
)
const emit = defineEmits<{ pick: [target: { id: number; name: string; parentName: string | null; attribute: string | null }]; close: [] }>()

const { t } = useI18n()
const auth = useAuthStore()
const uid = `obj-pick-${Math.random().toString(36).slice(2, 9)}`

const tree = ref<InstanceType<typeof ObjectTree> | null>(null)
const node = shallowRef<TreeNode | null>(null)
const attributes = shallowRef<{ name: string; label: string }[]>([])
const attribute = ref<string | null>(null)
const loading = ref(false)

async function onSelect(n: TreeNode) {
  node.value = n
  if (props.mode !== 'attribute') return
  loading.value = true
  attributes.value = []
  try {
    const detail = await loadObject(auth.http, n.id)
    attributes.value = (detail.attributes ?? []).map((a) => ({ name: a.name, label: a.label || a.name }))
    attribute.value = attributes.value.some((a) => a.name === 'Value') ? 'Value' : (attributes.value[0]?.name ?? null)
  } catch {
    attribute.value = 'Value'
  } finally {
    loading.value = false
  }
}

function confirm() {
  if (!node.value) return
  const parentId = tree.value?.parentOf(node.value.id) ?? null
  const parent = parentId != null ? tree.value?.findNode(parentId) : null
  emit('pick', { id: node.value.id, name: nodeName(node.value), parentName: parent ? nodeName(parent) : null, attribute: props.mode === 'attribute' ? attribute.value : null })
}
</script>

<template>
  <EditDialog :title="title" wide @close="emit('close')">
    <p v-if="hint" class="edit-hint">{{ hint }}</p>
    <ObjectTree ref="tree" class="obj-picker-tree" :label="title" :selected="node?.id ?? selected" :open="open" :pickable="pickable" @select="onSelect" />
    <p class="obj-picked" role="status">
      {{ node ? t('objects.picked', { name: nodeName(node), id: node.id }) : t('objects.pickHint') }}
    </p>
    <div v-if="mode === 'attribute' && node" class="edit-field">
      <label :for="uid + '-attr'">{{ t('objects.field.attribute') }}</label>
      <select :id="uid + '-attr'" v-model="attribute" :disabled="loading">
        <option v-for="a in attributes" :key="a.name" :value="a.name">{{ a.label }}</option>
        <option v-if="!attributes.length" value="Value">Value</option>
      </select>
    </div>
    <template #footer>
      <button type="button" class="edit-btn edit-left" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="button" class="btn btn-primary edit-submit" :disabled="!node || (mode === 'attribute' && !attribute)" @click="confirm">{{ t('objects.pick') }}</button>
    </template>
  </EditDialog>
</template>
