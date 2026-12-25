<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadTree, loadTreePath, searchTree, type SearchHit, type TreeNode } from '../../api/objects'
import { groupRoots, hitPath, isVirtualNode, nodeName, pathIds, replaceNode, visibleRows, type TreeRow } from '../../admin/objects'
import { useAuthStore } from '../../stores/auth'
import ObjectIcon from './ObjectIcon.vue'

/*
 * Object tree of "Verwaltung → Objekte" (E10.2): roots and children loaded lazily (GET /web/admin/tree), a search
 * (tree/search) whose hits open their path (tree/path), keyboard navigation as an ARIA tree (arrows, Home/End,
 * Enter, context menu key), a context menu request per node and, in the page, drag and drop to move. The same
 * component is the target picker of the dialogs (`pickable` greys out nodes that cannot be chosen).
 * Roots that are only on top because their parent is not readable (plugins, own groups, others) are collected in
 * collapsed folders (`groupRoots`); these folders are not objects: no selection, menu, drag or drop.
 */

const props = withDefaults(
  defineProps<{
    label: string
    selected?: number | null
    /** picker: nodes that may be chosen (others stay visible to open the way) */
    pickable?: (n: TreeNode) => boolean
    /** drag and drop to move (page only) */
    dnd?: boolean
    /** context menu per node (page only) */
    menu?: boolean
    /** picker: opens the tree down to this object and expands it (e.g. the parent of the object being moved) */
    open?: number | null
  }>(),
  { selected: null, pickable: undefined, dnd: false, menu: false, open: null },
)

const emit = defineEmits<{
  select: [node: TreeNode]
  menu: [node: TreeNode, x: number, y: number]
  drop: [source: number, target: TreeNode]
}>()

const { t } = useI18n()
const auth = useAuthStore()
const uid = `obj-tree-${Math.random().toString(36).slice(2, 9)}`

const roots = shallowRef<TreeNode[]>([])
const children = shallowRef(new Map<number, TreeNode[]>())
const expanded = ref(new Set<number>())
const loadingIds = ref(new Set<number>())
const state = ref<'loading' | 'ready' | 'error'>('loading')
const focusId = ref<number | null>(props.selected)
const list = ref<HTMLElement | null>(null)

const rows = computed<TreeRow[]>(() => visibleRows(roots.value, children.value, expanded.value))

async function loadRoots() {
  state.value = 'loading'
  try {
    const answer = await loadTree(auth.http)
    const grouped = groupRoots(Array.isArray(answer) ? answer : [], (g, n) => `${t('objects.rootGroup.' + g)} · ${n}`)
    const map = new Map(children.value)
    for (const id of [-1, -2, -3]) map.delete(id)
    for (const [id, kids] of grouped.children) map.set(id, kids)
    children.value = map
    roots.value = grouped.roots
    state.value = 'ready'
    if (focusId.value == null && roots.value.length) focusId.value = roots.value[0].id
  } catch {
    state.value = 'error'
  }
}

async function loadChildren(id: number, force = false): Promise<TreeNode[]> {
  /* a collecting folder holds its entries from the roots answer */
  if (id < 0) return children.value.get(id) ?? []
  if (!force && children.value.has(id)) return children.value.get(id)!
  loadingIds.value = new Set(loadingIds.value).add(id)
  try {
    const answer = await loadTree(auth.http, id)
    const kids = Array.isArray(answer) ? answer : []
    const map = new Map(children.value)
    map.set(id, kids)
    children.value = map
    return kids
  } finally {
    const s = new Set(loadingIds.value)
    s.delete(id)
    loadingIds.value = s
  }
}

function setExpanded(id: number, open: boolean) {
  const s = new Set(expanded.value)
  if (open) s.add(id)
  else s.delete(id)
  expanded.value = s
}

async function toggle(node: TreeNode) {
  if (expanded.value.has(node.id)) {
    setExpanded(node.id, false)
    return
  }
  try {
    await loadChildren(node.id)
    setExpanded(node.id, true)
  } catch {
    /* stays closed; a retry by clicking again */
  }
}

function canPick(node: TreeNode): boolean {
  if (isVirtualNode(node)) return false
  return !props.pickable || props.pickable(node)
}

function choose(node: TreeNode) {
  focusId.value = node.id
  if (isVirtualNode(node)) {
    void toggle(node)
    return
  }
  if (canPick(node)) emit('select', node)
}

function findNode(id: number): TreeNode | null {
  const r = roots.value.find((n) => n.id === id)
  if (r) return r
  for (const kids of children.value.values()) {
    const k = kids.find((n) => n.id === id)
    if (k) return k
  }
  return null
}

async function focusRow(id: number) {
  focusId.value = id
  await nextTick()
  list.value?.querySelector<HTMLElement>(`[data-id="${id}"]`)?.focus()
}

function onKeydown(e: KeyboardEvent) {
  const all = rows.value
  if (!all.length) return
  const i = Math.max(
    0,
    all.findIndex((r) => r.node.id === focusId.value),
  )
  const row = all[i]
  switch (e.key) {
    case 'ArrowDown':
      if (i < all.length - 1) void focusRow(all[i + 1].node.id)
      break
    case 'ArrowUp':
      if (i > 0) void focusRow(all[i - 1].node.id)
      break
    case 'Home':
      void focusRow(all[0].node.id)
      break
    case 'End':
      void focusRow(all[all.length - 1].node.id)
      break
    case 'ArrowRight':
      if (row.node.hasChildren && !expanded.value.has(row.node.id)) void toggle(row.node)
      else if (expanded.value.has(row.node.id) && all[i + 1]?.parent === row.node.id) void focusRow(all[i + 1].node.id)
      break
    case 'ArrowLeft':
      if (expanded.value.has(row.node.id)) setExpanded(row.node.id, false)
      else if (row.parent != null) void focusRow(row.parent)
      break
    case 'Enter':
    case ' ':
      choose(row.node)
      break
    case 'ContextMenu':
      if (!props.menu || isVirtualNode(row.node)) return
      openMenuAt(row.node, e.target as HTMLElement)
      break
    case 'F10':
      if (!e.shiftKey || !props.menu || isVirtualNode(row.node)) return
      openMenuAt(row.node, e.target as HTMLElement)
      break
    default:
      return
  }
  e.preventDefault()
}

function openMenuAt(node: TreeNode, el: HTMLElement | null) {
  const box = el?.getBoundingClientRect?.()
  emit('menu', node, box ? box.left + 24 : 0, box ? box.bottom : 0)
}

function onContext(e: MouseEvent, node: TreeNode) {
  if (!props.menu) return
  if (isVirtualNode(node)) {
    e.preventDefault()
    return
  }
  e.preventDefault()
  focusId.value = node.id
  emit('menu', node, e.clientX, e.clientY)
}

/* ---------- drag and drop ---------- */

const DND_TYPE = 'application/x-jevis-object'
const dragId = ref<number | null>(null)
const overId = ref<number | null>(null)

function onDragStart(e: DragEvent, node: TreeNode) {
  dragId.value = node.id
  e.dataTransfer?.setData(DND_TYPE, String(node.id))
  e.dataTransfer?.setData('text/plain', nodeName(node))
  if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move'
}

function dropAllowed(node: TreeNode): boolean {
  return dragId.value != null && dragId.value !== node.id && node.canCreate
}

function onDragOver(e: DragEvent, node: TreeNode) {
  if (!dropAllowed(node)) return
  e.preventDefault()
  overId.value = node.id
}

function onDrop(e: DragEvent, node: TreeNode) {
  const source = Number(e.dataTransfer?.getData(DND_TYPE) || dragId.value)
  overId.value = null
  dragId.value = null
  if (!Number.isFinite(source) || source === node.id || !node.canCreate) return
  e.preventDefault()
  emit('drop', source, node)
}

function onDragEnd() {
  dragId.value = null
  overId.value = null
}

/* ---------- search ---------- */

const query = ref('')
const hits = shallowRef<SearchHit[] | null>(null)
const searching = ref(false)
const searchError = ref(false)
let searchTimer: ReturnType<typeof setTimeout> | null = null
let searchSeq = 0

function onSearchInput() {
  if (searchTimer) clearTimeout(searchTimer)
  if (!query.value.trim()) {
    hits.value = null
    return
  }
  searchTimer = setTimeout(runSearch, 300)
}

async function runSearch() {
  if (searchTimer) clearTimeout(searchTimer)
  const q = query.value.trim()
  if (!q) return
  const seq = ++searchSeq
  searching.value = true
  searchError.value = false
  try {
    const answer = await searchTree(auth.http, q)
    if (seq !== searchSeq) return
    hits.value = Array.isArray(answer) ? answer : []
  } catch {
    if (seq === searchSeq) searchError.value = true
  } finally {
    if (seq === searchSeq) searching.value = false
  }
}

async function openHit(hit: SearchHit) {
  hits.value = null
  query.value = ''
  const node = await reveal(hit.id)
  if (node) choose(node)
}

/** Opens the path to an object (deep link, search hit) and focuses it; returns its node if it is in the tree. */
async function reveal(id: number): Promise<TreeNode | null> {
  try {
    if (state.value !== 'ready') await loadRoots()
    const ids = pathIds(await loadTreePath(auth.http, id))
    for (const p of ids.slice(0, -1)) {
      await loadChildren(p)
      setExpanded(p, true)
    }
  } catch {
    /* the node may still be a root */
  }
  /* an object in a collecting folder: open the folder */
  const folder = parentOf(id)
  if (folder != null && folder < 0) setExpanded(folder, true)
  const node = findNode(id)
  if (node) await focusRow(id)
  return node
}

/** Reloads the children of a node (null: the roots) after a change. */
async function refresh(parent: number | null) {
  if (parent == null || parent < 0) {
    await loadRoots()
    return
  }
  try {
    const kids = await loadChildren(parent, true)
    const node = findNode(parent)
    if (node && node.hasChildren !== kids.length > 0) roots.value = replaceNode(roots.value, children.value, { id: parent, hasChildren: kids.length > 0 })
    if (kids.length) setExpanded(parent, true)
  } catch {
    /* keeps the old list */
  }
}

/** The parent of a loaded node (null for roots or unknown). */
function parentOf(id: number): number | null {
  for (const [p, kids] of children.value) if (kids.some((k) => k.id === id)) return p
  return null
}

/** Updates a node in place (rename). */
function patch(node: Partial<TreeNode> & { id: number }) {
  const map = new Map(children.value)
  roots.value = replaceNode(roots.value, map, node)
  children.value = map
}

defineExpose({ reveal, refresh, parentOf, patch, findNode })

/** Opens the path to an object and the object itself, without choosing it (start position of a picker). */
async function openAt(id: number) {
  const node = await reveal(id)
  if (!node || !node.hasChildren) return
  try {
    await loadChildren(id)
    setExpanded(id, true)
  } catch {
    /* stays closed */
  }
}

onMounted(async () => {
  await loadRoots()
  if (props.selected != null) await reveal(props.selected)
  else if (props.open != null) await openAt(props.open)
})
onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
})
</script>

<template>
  <div class="obj-tree">
    <div class="obj-tree-search">
      <label :for="uid + '-q'" class="visually-hidden">{{ t('objects.search') }}</label>
      <input
        :id="uid + '-q'"
        v-model="query"
        type="search"
        :placeholder="t('objects.searchPlaceholder')"
        autocomplete="off"
        @input="onSearchInput"
        @keydown.enter.prevent="runSearch"
        @keydown.esc="hits = null"
      />
    </div>
    <div v-if="hits || searching || searchError" class="obj-hits" :aria-busy="searching ? 'true' : undefined">
      <p v-if="searching && !hits" class="muted" role="status">{{ t('admin.loading') }}</p>
      <p v-else-if="searchError" class="alert alert-error" role="alert">{{ t('modules.loadError') }}</p>
      <p v-else-if="hits && !hits.length" class="muted" role="status">{{ t('objects.noHits') }}</p>
      <ul v-else-if="hits" class="obj-hit-list" :aria-label="t('objects.hits')">
        <li v-for="h in hits" :key="h.id">
          <button type="button" class="obj-hit" @click="openHit(h)">
            <span class="obj-hit-name">{{ h.localName || h.name }}</span>
            <span class="obj-hit-path muted">{{ hitPath(h) || h.classLabel || h.jevisClass }} · {{ h.id }}</span>
          </button>
        </li>
      </ul>
    </div>

    <p v-if="state === 'loading' && !roots.length" class="muted" role="status">{{ t('admin.loading') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('modules.loadError') }} <button type="button" class="btn-link" @click="loadRoots">{{ t('modules.retry') }}</button>
    </p>
    <p v-else-if="state === 'ready' && !roots.length" class="muted">{{ t('objects.emptyTree') }}</p>
    <ul v-else ref="list" class="obj-tree-list" role="tree" :aria-label="label" @keydown="onKeydown">
      <li
        v-for="r in rows"
        :key="r.node.id"
        role="treeitem"
        class="obj-node"
        :class="{
          'is-selected': r.node.id === selected,
          'is-virtual': isVirtualNode(r.node),
          'is-disabled': !canPick(r.node) && !isVirtualNode(r.node),
          'is-over': overId === r.node.id,
        }"
        :data-id="r.node.id"
        :aria-level="r.level"
        :aria-posinset="r.posinset"
        :aria-setsize="r.setsize"
        :aria-expanded="r.node.hasChildren ? expanded.has(r.node.id) : undefined"
        :aria-selected="r.node.id === selected"
        :aria-disabled="!canPick(r.node) && !isVirtualNode(r.node) ? 'true' : undefined"
        :aria-busy="loadingIds.has(r.node.id) ? 'true' : undefined"
        :tabindex="r.node.id === focusId ? 0 : -1"
        :draggable="dnd && r.node.canDelete ? 'true' : undefined"
        :style="{ '--level': r.level }"
        :title="isVirtualNode(r.node) ? t('objects.rootGroupTitle') : `${nodeName(r.node)} · ${r.node.classLabel || r.node.jevisClass}${r.node.origin ? ' · ' + t('objects.origin.' + r.node.origin) : ''}`"
        @click.stop="choose(r.node)"
        @contextmenu="onContext($event, r.node)"
        @dragstart="onDragStart($event, r.node)"
        @dragover="onDragOver($event, r.node)"
        @dragleave="overId = overId === r.node.id ? null : overId"
        @drop="onDrop($event, r.node)"
        @dragend="onDragEnd"
      >
        <span
          class="obj-twisty"
          :class="{ 'is-open': expanded.has(r.node.id), 'is-leaf': !r.node.hasChildren }"
          aria-hidden="true"
          @click.stop="r.node.hasChildren && toggle(r.node)"
        >
          <svg v-if="r.node.hasChildren" viewBox="0 0 16 16" width="12" height="12"><path d="M6 4l4 4-4 4" fill="none" stroke="currentColor" stroke-width="2" /></svg>
        </span>
        <ObjectIcon :node="r.node" />
        <span class="obj-node-name">{{ nodeName(r.node) }}</span>
      </li>
    </ul>
  </div>
</template>
