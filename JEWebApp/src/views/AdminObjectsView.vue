<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { useSiteScope } from '../nav/useLinkedSite'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { deleteObject, linkObject, loadObject, moveObject, setObjectsLanguage, type ObjectDetail, type ObjectRef, type TreeNode } from '../api/objects'
import { nodeName, objectErrorText } from '../admin/objects'
import { useBusy } from '../edit/edit'
import { useLeaveGuard } from '../edit/useLeaveGuard'
import ConfirmDialog from '../components/edit/ConfirmDialog.vue'
import CopyDialog from '../components/objects/CopyDialog.vue'
import NewObjectDialog from '../components/objects/NewObjectDialog.vue'
import ObjectForm from '../components/objects/ObjectForm.vue'
import ObjectTree from '../components/objects/ObjectTree.vue'
import RenameDialog from '../components/objects/RenameDialog.vue'
import TargetDialog from '../components/objects/TargetDialog.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import MoreMenu from '../components/page/MoreMenu.vue'
import PageHeader from '../components/page/PageHeader.vue'
import { useNavigationStore } from '../stores/navigation'
import { useAdminStore } from '../stores/admin'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/isoEdit.css'
import '../styles/admin.css'
import '../styles/objects.css'

/*
 * "Verwaltung → Objekte" (E10.2): the object tree (everything the user may read) on the left, the generic attribute
 * form of the selected object on the right; actions in the toolbar (in the form's sticky header, next to the name)
 * and the context menu of a node follow the rights of the node (Neu: create, Umbenennen: write, Verschieben /
 * Löschen: delete). The move dialog is its own confirmation; only drag and drop asks. Deep link /admin/objects/<id>.
 */

type Action = 'new' | 'rename' | 'copy' | 'link' | 'move' | 'delete'

const { t, locale } = useI18n()
/* labels, local names and the base name of renames/creates follow the app's language (`lang`), before the children load */
setObjectsLanguage(locale.value)
watch(locale, (l) => setObjectsLanguage(l))
const auth = useAuthStore()
const nav = useNavigationStore()
const admin = useAdminStore()
const route = useRoute()
const router = useRouter()
const { busy, run } = useBusy()

const tree = ref<InstanceType<typeof ObjectTree> | null>(null)
const routeId = (): number | null => {
  const raw = route?.params?.id
  const n = Number(Array.isArray(raw) ? raw[0] : raw)
  return Number.isFinite(n) && n > 0 ? n : null
}
const selectedId = ref<number | null>(routeId())
const selectedNode = shallowRef<TreeNode | null>(null)
const detail = shallowRef<ObjectDetail | null>(null)
const formDirty = ref(false)
const formKey = ref(0)
const message = ref<string | null>(null)
const showRecycle = ref(false)
const actionError = ref<string | null>(null)

const { leaveAsk, confirmDrop } = useLeaveGuard(formDirty)

/** The selected object with the rights of its detail (fresher than the tree). */
const current = computed<TreeNode | null>(() => {
  const d = detail.value
  if (d && d.object.id === selectedId.value) return { ...d.object, canWrite: d.canWrite, canCreate: d.canCreate, canDelete: d.canDelete }
  return selectedNode.value && selectedNode.value.id === selectedId.value ? selectedNode.value : null
})

function allowed(n: TreeNode | null, a: Action): boolean {
  if (!n) return false
  switch (a) {
    case 'new':
      return n.canCreate
    case 'rename':
      return n.canWrite
    case 'move':
    case 'delete':
      return n.canDelete
    default:
      return true
  }
}

const ACTIONS: Action[] = ['new', 'rename', 'copy', 'link', 'move', 'delete']
const toolbar = computed(() => ACTIONS.filter((a) => allowed(current.value, a)))
/* design system 6: "Neues Objekt" is the primary action, two secondary actions, the rest in the "⋯" menu */
const SECONDARY: Action[] = ['rename', 'copy']
const shownActions = computed(() => toolbar.value.filter((a) => SECONDARY.includes(a)))
const moreActions = computed(() => toolbar.value.filter((a) => a !== 'new' && !SECONDARY.includes(a)))

async function select(node: TreeNode) {
  if (node.id === selectedId.value) {
    selectedNode.value = node
    return
  }
  if (!(await confirmDrop())) return
  selectedNode.value = node
  selectedId.value = node.id
  detail.value = null
  formDirty.value = false
  message.value = null
  actionError.value = null
  void router.replace({ name: 'adminObjects', params: { id: node.id } }).catch(() => undefined)
}

/* back / forward with another id in the address */
watch(
  () => route?.params?.id,
  async () => {
    const id = routeId()
    if (id == null || id === selectedId.value) return
    selectedId.value = id
    detail.value = null
    formDirty.value = false
    const node = await tree.value?.reveal(id)
    if (node) selectedNode.value = node
  },
)

function onLoaded(d: ObjectDetail) {
  detail.value = d
}

async function ensureDetail(id: number): Promise<ObjectDetail> {
  if (detail.value && detail.value.object.id === id) return detail.value
  return loadObject(auth.http, id)
}

/* ---------- context menu ---------- */

const menu = shallowRef<{ node: TreeNode; x: number; y: number } | null>(null)
const menuEl = ref<HTMLElement | null>(null)
const menuItems = computed(() => (menu.value ? ACTIONS.filter((a) => allowed(menu.value!.node, a)) : []))

async function openMenu(node: TreeNode, x: number, y: number) {
  menu.value = { node, x, y }
  await nextTick()
  menuEl.value?.querySelector<HTMLElement>('[role="menuitem"]')?.focus()
}

function closeMenu() {
  menu.value = null
}

function onMenuKey(e: KeyboardEvent) {
  const items = Array.from(menuEl.value?.querySelectorAll<HTMLElement>('[role="menuitem"]') ?? [])
  const i = items.indexOf(document.activeElement as HTMLElement)
  if (e.key === 'Escape') closeMenu()
  else if (e.key === 'ArrowDown') items[(i + 1) % items.length]?.focus()
  else if (e.key === 'ArrowUp') items[(i - 1 + items.length) % items.length]?.focus()
  else return
  e.preventDefault()
}

function onDocClick(e: MouseEvent) {
  if (menu.value && menuEl.value && !menuEl.value.contains(e.target as Node)) closeMenu()
}
onMounted(() => document.addEventListener('mousedown', onDocClick))

/* the site chosen in the top bar is opened (on start without an object in the address, and on each new choice) */
const scope = useSiteScope()
function openSite() {
  const c = scope.choice.value
  if (c !== 'all' && c !== selectedId.value) void router.replace({ name: 'adminObjects', params: { id: c } }).catch(() => undefined)
}
watch(scope.choice, openSite)
onMounted(() => {
  if (selectedId.value == null) openSite()
})
onBeforeUnmount(() => document.removeEventListener('mousedown', onDocClick))

async function fromMenu(a: Action) {
  const node = menu.value?.node
  closeMenu()
  if (!node) return
  if (node.id !== selectedId.value) {
    await select(node)
    if (selectedId.value !== node.id) return
  }
  await start(a, node)
}

/* ---------- actions ---------- */

const dialog = shallowRef<{ action: Action; node: TreeNode; detail?: ObjectDetail } | null>(null)
const deleteError = ref<string | null>(null)

async function start(a: Action, node: TreeNode | null = current.value) {
  if (!node) return
  actionError.value = null
  if (a === 'rename' || a === 'delete') {
    try {
      const d = await ensureDetail(node.id)
      deleteError.value = null
      dialog.value = { action: a, node, detail: d }
    } catch (e) {
      actionError.value = objectErrorText(e, t)
    }
    return
  }
  dialog.value = { action: a, node }
}

function parentOf(id: number): number | null {
  return tree.value?.parentOf(id) ?? (detail.value?.object.id === id ? (detail.value.object.parent?.id ?? null) : null)
}

async function afterCreate(parent: number, objects: ObjectRef[]) {
  dialog.value = null
  await tree.value?.refresh(parent)
  if (objects.length) {
    const node = await tree.value?.reveal(objects[0].id)
    if (node) await select(node)
  }
  message.value = objects.length === 1 ? t('objects.createdOne', { name: objects[0].name }) : t('objects.createdMany', { n: objects.length })
  showRecycle.value = false
}

async function afterRename(name: string) {
  const id = dialog.value?.node.id
  dialog.value = null
  if (id == null) return
  const parent = parentOf(id)
  await tree.value?.refresh(parent)
  formKey.value++
  message.value = t('objects.renamed', { name })
  showRecycle.value = false
}

async function doMove(sourceId: number, parent: TreeNode) {
  const d = await ensureDetail(sourceId)
  const oldParent = parentOf(sourceId) ?? d.object.parent?.id ?? null
  await moveObject(auth.http, sourceId, parent.id, d.version)
  dialog.value = null
  dropAsk.value = null
  if (oldParent != null) await tree.value?.refresh(oldParent)
  await tree.value?.refresh(parent.id)
  message.value = t('objects.moved', { name: nodeName(d.object), target: nodeName(parent) })
  showRecycle.value = false
  if (sourceId === selectedId.value) formKey.value++
  const node = await tree.value?.reveal(sourceId)
  if (node && sourceId === selectedId.value) selectedNode.value = node
}

async function doLink(source: TreeNode, parent: TreeNode, name: string) {
  const answer = await linkObject(auth.http, source.id, parent.id, name)
  dialog.value = null
  await tree.value?.refresh(parent.id)
  message.value = t('objects.linked', { name, target: nodeName(parent) })
  showRecycle.value = false
  void answer
}

async function afterCopy(parent: number, created: { id: number; name: string }[]) {
  await tree.value?.refresh(parent)
  message.value = t('objects.copied', { n: created.length }, created.length)
  showRecycle.value = false
}

async function doDelete() {
  const d = dialog.value?.detail
  if (!d) return
  await run(async () => {
    try {
      const parent = parentOf(d.object.id)
      await deleteObject(auth.http, d.object.id, d.version)
      dialog.value = null
      formDirty.value = false
      await tree.value?.refresh(parent)
      if (d.object.id === selectedId.value) {
        selectedId.value = null
        selectedNode.value = null
        detail.value = null
        if (parent != null) {
          const node = await tree.value?.reveal(parent)
          if (node) await select(node)
        }
      }
      /* after the selection, which clears the message */
      message.value = t('objects.deleted', { name: nodeName(d.object) })
      showRecycle.value = true
    } catch (e) {
      deleteError.value = objectErrorText(e, t)
    }
  })
}

/* ---------- drag and drop ---------- */

/* tender point 15: a drop moves the object or links it here (a link needs the create right on the target) */
const dropAsk = shallowRef<{ source: number; sourceNode: TreeNode; sourceName: string; target: TreeNode; canMove: boolean; canLink: boolean } | null>(null)
const dropMode = ref<'move' | 'link'>('move')
const dropError = ref<string | null>(null)

function onDrop(source: number, target: TreeNode) {
  const node = tree.value?.findNode(source)
  if (!node) return
  const canMove = !!node.canDelete
  const canLink = !!target.canCreate && !target.isLink
  if (!canMove && !canLink) return
  dropError.value = null
  dropMode.value = canMove ? 'move' : 'link'
  dropAsk.value = { source, sourceNode: node, sourceName: nodeName(node), target, canMove, canLink }
}

async function confirmDropAction() {
  const ask = dropAsk.value
  if (!ask) return
  await run(async () => {
    try {
      if (dropMode.value === 'link') {
        await doLink(ask.sourceNode, ask.target, ask.sourceName)
        dropAsk.value = null
      } else await doMove(ask.source, ask.target)
    } catch (e) {
      dropError.value = objectErrorText(e, t)
    }
  })
}

onMounted(() => {
  void admin.load()
})
/* finer site roles: also for "Konfiguration" (edit) users, actions follow their rights */
const forbidden = computed(() => admin.loaded && !admin.visible && !nav.configures)
</script>

<template>
  <section class="admin-page obj-page" aria-labelledby="obj-title">
    <PageHeader :title="t('admin.nav.adminObjects')" title-id="obj-title" :description="t('objects.description')" />
    <ErrorState v-if="forbidden" :retry="false">{{ t('admin.forbidden') }}</ErrorState>
    <p v-if="message" class="alert alert-ok edit-result" role="status">
      {{ message }}
      <RouterLink v-if="showRecycle" :to="{ name: 'recycle', query: { kind: 'objects' } }" class="btn-link">{{ t('objects.toRecycle') }}</RouterLink>
    </p>
    <p v-if="actionError" class="alert alert-error" role="alert">{{ actionError }}</p>

    <div class="obj-layout">
      <aside class="obj-side" :aria-label="t('objects.tree')">
        <ObjectTree ref="tree" :label="t('objects.tree')" :selected="selectedId" dnd menu @select="select" @menu="openMenu" @drop="onDrop" />
      </aside>
      <div class="obj-main">
        <ObjectForm
          v-if="selectedId != null"
          :key="selectedId + '-' + formKey"
          :object-id="selectedId"
          @loaded="onLoaded"
          @dirty="formDirty = $event"
          @gone="detail = null"
        >
          <template #actions>
            <span v-if="current" class="adm-actions obj-toolbar" role="toolbar" :aria-label="t('objects.actionsFor', { name: nodeName(current) })">
              <button v-for="a in shownActions" :key="a" type="button" class="btn btn-secondary btn-sm" :data-action="a" @click="start(a)">
                {{ t('objects.action.' + a) }}
              </button>
              <MoreMenu v-if="moreActions.length" small :label="t('objects.actionsFor', { name: nodeName(current) })">
                <button v-for="a in moreActions" :key="a" type="button" role="menuitem" :class="{ 'is-danger': a === 'delete' }" :data-action="a" @click="start(a)">
                  {{ t('objects.action.' + a) }}
                </button>
              </MoreMenu>
              <button v-if="toolbar.includes('new')" type="button" class="btn btn-primary btn-sm" data-action="new" @click="start('new')">
                {{ t('objects.action.new') }}
              </button>
            </span>
          </template>
        </ObjectForm>
        <EmptyState v-else class="obj-empty">{{ t('objects.chooseObject') }}</EmptyState>
      </div>
    </div>

    <ul
      v-if="menu"
      ref="menuEl"
      class="obj-menu"
      role="menu"
      :aria-label="t('objects.actionsFor', { name: nodeName(menu.node) })"
      :style="{ left: menu.x + 'px', top: menu.y + 'px' }"
      @keydown="onMenuKey"
    >
      <li v-for="a in menuItems" :key="a" role="none">
        <button type="button" role="menuitem" tabindex="-1" :class="{ 'is-danger': a === 'delete' }" @click="fromMenu(a)">{{ t('objects.action.' + a) }}</button>
      </li>
    </ul>

    <NewObjectDialog v-if="dialog?.action === 'new'" :parent="{ id: dialog.node.id, name: nodeName(dialog.node) }" @close="dialog = null" @created="afterCreate(dialog!.node.id, $event)" />
    <RenameDialog v-if="dialog?.action === 'rename' && dialog.detail" :detail="dialog.detail" :sys-admin="admin.sysAdmin" @close="dialog = null" @saved="afterRename" />
    <TargetDialog
      v-if="dialog?.action === 'move'"
      mode="move"
      :source="{ id: dialog.node.id, name: nodeName(dialog.node) }"
      :open="parentOf(dialog.node.id)"
      :submit="(parent) => doMove(dialog!.node.id, parent)"
      @close="dialog = null"
    />
    <TargetDialog
      v-if="dialog?.action === 'link'"
      mode="link"
      :source="{ id: dialog.node.id, name: nodeName(dialog.node) }"
      :open="parentOf(dialog.node.id)"
      :submit="(parent, name) => doLink(dialog!.node, parent, name)"
      @close="dialog = null"
    />
    <CopyDialog
      v-if="dialog?.action === 'copy'"
      :source="{ id: dialog.node.id, name: nodeName(dialog.node), hasChildren: dialog.node.hasChildren }"
      :open="parentOf(dialog.node.id)"
      @close="dialog = null"
      @done="afterCopy"
    />
    <ConfirmDialog
      v-if="dialog?.action === 'delete' && dialog.detail"
      :title="t('objects.action.delete')"
      :message="t('objects.deleteQuestion', { name: nodeName(dialog.detail.object) })"
      :confirm-label="t('objects.action.delete')"
      :busy="busy"
      :error="deleteError"
      danger
      @confirm="doDelete"
      @cancel="dialog = null"
    />
    <ConfirmDialog
      v-if="dropAsk"
      :title="t(dropMode === 'link' ? 'objects.dropLinkTitle' : 'objects.move')"
      :message="t(dropMode === 'link' ? 'objects.linkQuestion' : 'objects.moveQuestion', { name: dropAsk.sourceName, target: nodeName(dropAsk.target) })"
      :confirm-label="t(dropMode === 'link' ? 'objects.dropLink' : 'objects.move')"
      :busy="busy"
      :error="dropError"
      @confirm="confirmDropAction"
      @cancel="dropAsk = null"
    >
      <fieldset v-if="dropAsk.canMove && dropAsk.canLink" class="obj-drop-mode">
        <legend>{{ t('objects.dropMode') }}</legend>
        <label><input v-model="dropMode" type="radio" name="obj-drop-mode" value="move" /> {{ t('objects.move') }}</label>
        <label><input v-model="dropMode" type="radio" name="obj-drop-mode" value="link" /> {{ t('objects.dropLink') }}</label>
        <p class="edit-hint">{{ t('objects.dropLinkHint') }}</p>
      </fieldset>
    </ConfirmDialog>
    <ConfirmDialog
      v-if="leaveAsk"
      :title="t('registerEdit.leave.title')"
      :message="t('registerEdit.leave.message')"
      :confirm-label="t('registerEdit.leave.confirm')"
      danger
      @confirm="leaveAsk?.(true)"
      @cancel="leaveAsk?.(false)"
    />
  </section>
</template>

<style scoped>
.obj-drop-mode {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  margin: var(--space-2) 0 0;
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
}
.obj-drop-mode legend {
  font-weight: 600;
  padding: 0 var(--space-1);
}
</style>
