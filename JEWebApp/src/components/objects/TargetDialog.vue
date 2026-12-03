<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import type { TreeNode } from '../../api/objects'
import { nodeName, objectErrorText } from '../../admin/objects'
import { useBusy } from '../../edit/edit'
import EditDialog from '../edit/EditDialog.vue'
import ObjectTree from './ObjectTree.vue'

/*
 * "Verschieben" and "Verknüpfen" (E10.2): a target directory from the tree (only objects the user may create in, not
 * the object itself), opened at the current parent; linking takes the name of the link. The dialog itself is the
 * confirmation (only drag and drop asks once more). The page passes the write. "Wiederherstellen nach …" of the
 * recycle bin (mode restore) uses the same dialog for an object of the bin.
 */

const props = defineProps<{
  mode: 'move' | 'link' | 'restore'
  source: { id: number; name: string }
  /** where the tree opens: the parent of the object */
  open?: number | null
  submit: (parent: TreeNode, name: string) => Promise<void>
}>()
const emit = defineEmits<{ close: [] }>()

const { t } = useI18n()
const { busy, run } = useBusy()
const uid = `obj-target-${Math.random().toString(36).slice(2, 9)}`

const target = shallowRef<TreeNode | null>(null)
const name = ref(props.source.name)
const error = ref<string | null>(null)
const TEXTS = {
  move: { title: 'objects.moveTitle', hint: 'objects.moveHint', action: 'objects.move' },
  link: { title: 'objects.linkTitle', hint: 'objects.linkHint', action: 'objects.link' },
  restore: { title: 'recycle.objects.restoreTitle', hint: 'recycle.objects.restoreHint', action: 'recycle.restore' },
} as const
const texts = computed(() => TEXTS[props.mode])
const title = computed(() => t(texts.value.title, { name: props.source.name }))
const pickable = (n: TreeNode) => n.canCreate && n.id !== props.source.id

function next() {
  error.value = null
  if (!target.value) return
  if (props.mode === 'link' && !name.value.trim()) {
    error.value = t('admin.problem.name')
    return
  }
  void execute()
}

async function execute() {
  const parent = target.value
  if (!parent) return
  await run(async () => {
    try {
      await props.submit(parent, name.value.trim())
    } catch (e) {
      error.value = objectErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="title" :busy="busy" wide @close="emit('close')">
    <p class="edit-hint">{{ t(texts.hint, { name: source.name }) }}</p>
    <ObjectTree class="obj-picker-tree" :label="t('objects.targetTree')" :selected="target?.id ?? null" :open="open ?? null" :pickable="pickable" @select="target = $event" />
    <p class="obj-picked" role="status">{{ target ? t('objects.targetChosen', { name: nodeName(target) }) : t('objects.pickHint') }}</p>
    <div v-if="mode === 'link'" class="edit-field">
      <label :for="uid + '-name'">{{ t('objects.field.linkName') }}</label>
      <input :id="uid + '-name'" v-model="name" type="text" maxlength="200" :disabled="busy" />
    </div>
    <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    <template #footer>
      <button type="button" class="edit-btn edit-left" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="button" class="btn btn-primary edit-submit" :disabled="busy || !target" @click="next">
        {{ busy ? t('edit.saving') : t(texts.action) }}
      </button>
    </template>
  </EditDialog>
</template>
