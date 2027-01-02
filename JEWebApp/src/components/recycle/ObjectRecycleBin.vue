<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { setObjectsLanguage, type TreeNode } from '../../api/objects'
import { deleteForever, isParentGone, loadObjectBin, restoreEntry, type ObjectRecycleEntry, type RestoredEntry } from '../../api/recycle'
import { useBusy, writeErrorKind, writeErrorText } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import { useNavigationStore } from '../../stores/navigation'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EmptyState from '../page/EmptyState.vue'
import ErrorState from '../page/ErrorState.vue'
import LoadingState from '../page/LoadingState.vue'
import TableCount from '../page/TableCount.vue'
import ObjectIcon from '../objects/ObjectIcon.vue'
import TargetDialog from '../objects/TargetDialog.vue'
import '../../styles/objects.css'

/*
 * "Objekte" of the recycle bin (E10.2, /recycle?kind=objects): every object deleted on its own (objects deleted with
 * it are counted, not listed), with class icon, class, original place, deleted at / by; search by name or id, pages
 * of 200. "Wiederherstellen" goes back to the original place, "Wiederherstellen nach …" below an object chosen in the
 * object tree (opened at the original place or the nearest one outside the bin), "Endgültig löschen" after a
 * confirmation. A restored object can be opened in the object tree.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const nav = useNavigationStore()
const { busy, run } = useBusy()
const uid = 'rbo'
/* the target tree speaks the app's language (the page remounts this part when the language changes) */
setObjectsLanguage(locale.value)

const entries = ref<ObjectRecycleEntry[] | null>(null)
const total = ref(0)
const loading = ref(false)
const loadFailed = ref(false)
const query = ref('')
const done = ref<{ text: string; restored?: RestoredEntry } | null>(null)
const actionError = ref<string | null>(null)

const targetFor = ref<ObjectRecycleEntry | null>(null)
const deleteFor = ref<ObjectRecycleEntry | null>(null)
const deleteError = ref<string | null>(null)

let request = 0
let searchTimer: ReturnType<typeof setTimeout> | null = null

const valid = (list: unknown): ObjectRecycleEntry[] =>
  Array.isArray(list) ? list.filter((e): e is ObjectRecycleEntry => !!e && typeof (e as ObjectRecycleEntry).id === 'number') : []

/** the first page (more = the next page appended) */
async function load(more = false): Promise<void> {
  const mine = ++request
  loading.value = true
  loadFailed.value = false
  try {
    const page = await loadObjectBin(auth.http, locale.value, query.value, more ? (entries.value?.length ?? 0) : 0)
    if (mine !== request) return
    const items = valid(page?.items)
    entries.value = more && entries.value ? [...entries.value, ...items] : items
    total.value = typeof page?.total === 'number' ? page.total : entries.value.length
  } catch {
    if (mine !== request) return
    if (!more) entries.value = null
    loadFailed.value = true
  } finally {
    if (mine === request) loading.value = false
  }
}

function onSearch() {
  if (searchTimer) clearTimeout(searchTimer)
  searchTimer = setTimeout(() => {
    searchTimer = null
    void load()
  }, 300)
}

onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
})

void load()

const hasMore = computed(() => !!entries.value && entries.value.length < total.value)

/* ---------------------------------------------------------------- restore */

function startRestore(entry: ObjectRecycleEntry) {
  done.value = null
  actionError.value = null
  if (entry.parentGone) {
    targetFor.value = entry
    return
  }
  void run(async () => {
    try {
      await restored(entry, await restoreEntry(auth.http, entry.id, locale.value, null, 'objects'))
    } catch (e) {
      if (isParentGone(e)) targetFor.value = entry
      else await failed(e, (text) => (actionError.value = text))
    }
  })
}

function startRestoreTo(entry: ObjectRecycleEntry) {
  done.value = null
  actionError.value = null
  targetFor.value = entry
}

/** the write of the target dialog; errors are shown in the dialog */
async function restoreTo(parent: TreeNode): Promise<void> {
  const entry = targetFor.value
  if (!entry) return
  const result = await restoreEntry(auth.http, entry.id, locale.value, parent.id, 'objects')
  targetFor.value = null
  await restored(entry, result)
}

async function restored(entry: ObjectRecycleEntry, result: RestoredEntry) {
  const name = result?.name || entry.name
  done.value = {
    text: result?.path ? t('recycle.restored', { name, path: result.path }) : t('recycle.restoredNoPath', { name }),
    restored: result && typeof result.id === 'number' ? result : undefined,
  }
  await refresh()
}

/* ---------------------------------------------------------------- delete forever */

function startDelete(entry: ObjectRecycleEntry) {
  done.value = null
  actionError.value = null
  deleteError.value = null
  deleteFor.value = entry
}

function confirmDelete() {
  const entry = deleteFor.value
  if (!entry) return
  deleteError.value = null
  void run(async () => {
    try {
      await deleteForever(auth.http, entry.id, 'objects')
      deleteFor.value = null
      done.value = { text: t('recycle.deletedForever', { name: entry.name }) }
      await refresh()
    } catch (e) {
      await failed(e, (text) => (deleteError.value = text))
    }
  })
}

/* ---------------------------------------------------------------- helpers */

async function refresh() {
  await Promise.all([load(), nav.load()])
}

async function failed(e: unknown, show: (text: string) => void) {
  const kind = writeErrorKind(e)
  show(kind === 'notFound' ? t('recycle.error.notFound') : kind === 'conflict' ? t('recycle.error.parentGone') : writeErrorText(e, t))
  if (kind === 'notFound') await load()
}

function deletedText(entry: ObjectRecycleEntry): string {
  const date = formatDate(entry.deletedAt)
  if (!date) return entry.deletedBy ? t('recycle.deletedByOnly', { user: entry.deletedBy }) : ''
  return entry.deletedBy ? t('recycle.deleted', { date, user: entry.deletedBy }) : t('recycle.deletedNoUser', { date })
}

function formatDate(value: string | null): string {
  if (!value) return ''
  const dayOnly = /^\d{4}-\d{2}-\d{2}$/.test(value)
  const d = dayOnly ? new Date(Number(value.slice(0, 4)), Number(value.slice(5, 7)) - 1, Number(value.slice(8, 10))) : new Date(value)
  if (Number.isNaN(d.getTime())) return value
  return new Intl.DateTimeFormat(locale.value, dayOnly ? { dateStyle: 'medium' } : { dateStyle: 'medium', timeStyle: 'short' }).format(d)
}

function originText(entry: ObjectRecycleEntry): string {
  if (entry.parentGone) return t('recycle.originGone')
  return entry.path ? t('recycle.origin', { path: entry.path }) : t('recycle.originHidden')
}

function deleteMessage(entry: ObjectRecycleEntry): string {
  return entry.subtreeCount > 0
    ? t('recycle.objects.confirmSubtree', { name: entry.name, n: entry.subtreeCount }, entry.subtreeCount)
    : t('recycle.confirm.message', { name: entry.name })
}

const icon = (e: ObjectRecycleEntry) => ({ isDirectory: !!e.isDirectory, isLink: e.jevisClass === 'Link', jevisClass: e.jevisClass })
</script>

<template>
  <div class="rb-objects">
    <div class="rb-search">
      <label :for="uid + '-q'">{{ t('recycle.objects.searchLabel') }}</label>
      <input :id="uid + '-q'" v-model="query" type="search" :placeholder="t('recycle.objects.searchPlaceholder')" autocomplete="off" @input="onSearch" />
      <TableCount v-if="entries && entries.length" class="rb-meta" :shown="entries.length" :total="total" />
    </div>

    <div role="status" aria-live="polite">
      <div v-if="done" class="alert alert-ok rb-done">
        <span>{{ done.text }}</span>
        <RouterLink v-if="done.restored" :to="{ name: 'adminObjects', params: { id: done.restored.id } }" class="btn-link">{{ t('recycle.objects.openInTree') }}</RouterLink>
      </div>
    </div>
    <p v-if="actionError" class="alert alert-error" role="alert">{{ actionError }}</p>

    <LoadingState v-if="loading && !entries" />
    <ErrorState v-else-if="loadFailed && !entries" @retry="load()">{{ t('recycle.loadError') }}</ErrorState>
    <EmptyState v-else-if="entries && !entries.length" class="rb-empty" :kind="query.trim() ? 'filtered' : 'empty'">{{ query.trim() ? t('recycle.objects.noMatch') : t('recycle.empty.objects') }}</EmptyState>

    <ul v-else-if="entries" class="rb-list" :aria-label="t('recycle.listLabel', { kind: t('recycle.kinds.objects') })">
      <li v-for="e in entries" :key="e.id" class="rb-item">
        <div class="rb-text">
          <h2 class="rb-name"><ObjectIcon :node="icon(e)" /> {{ e.name }} <span class="rb-id">({{ e.id }})</span></h2>
          <span class="rb-meta">{{ e.classLabel || e.jevisClass }}<template v-if="e.subtreeCount > 0"> · {{ t('recycle.objects.contains', e.subtreeCount) }}</template></span>
          <span class="rb-meta" :class="{ 'is-gone': e.parentGone }">{{ originText(e) }}</span>
          <span v-if="deletedText(e)" class="rb-meta">{{ deletedText(e) }}</span>
        </div>
        <div v-if="e.canRestore || e.canDeleteForever" class="rb-actions">
          <button
            v-if="e.canRestore && !e.parentGone"
            type="button"
            class="btn btn-secondary btn-sm"
            :disabled="busy"
            :aria-label="t('recycle.restoreOf', { name: e.name })"
            @click="startRestore(e)"
          >
            {{ t('recycle.restore') }}
          </button>
          <button v-if="e.canRestore" type="button" class="btn btn-secondary btn-sm" :disabled="busy" :aria-label="t('recycle.objects.restoreToOf', { name: e.name })" @click="startRestoreTo(e)">
            {{ t('recycle.restoreTo') }}
          </button>
          <button v-if="e.canDeleteForever" type="button" class="btn btn-danger btn-sm" :disabled="busy" :aria-label="t('recycle.deleteForeverOf', { name: e.name })" @click="startDelete(e)">
            {{ t('recycle.deleteForever') }}
          </button>
        </div>
        <span v-else class="rb-meta">{{ t('recycle.noRights') }}</span>
      </li>
    </ul>
    <p v-if="loadFailed && entries" class="alert alert-error" role="alert">{{ t('recycle.loadError') }}</p>
    <button v-if="hasMore" type="button" class="btn btn-secondary" :disabled="loading" @click="load(true)">{{ t('recycle.objects.more') }}</button>

    <Teleport to="body">
      <TargetDialog
        v-if="targetFor"
        mode="restore"
        :source="{ id: targetFor.id, name: targetFor.name }"
        :open="targetFor.openAt"
        :submit="restoreTo"
        @close="targetFor = null"
      />
      <ConfirmDialog
        v-if="deleteFor"
        :title="t('recycle.confirm.heading')"
        :message="deleteMessage(deleteFor)"
        :confirm-label="t('recycle.deleteForever')"
        :busy="busy"
        :error="deleteError"
        danger
        @confirm="confirmDelete"
        @cancel="deleteFor = null"
      />
    </Teleport>
  </div>
</template>
