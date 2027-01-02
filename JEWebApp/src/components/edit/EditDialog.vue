<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useLeaveGuard } from '../../edit/useLeaveGuard'
import { useI18n } from 'vue-i18n'
import '../../styles/edit.css'

/*
 * Modal dialog of the write actions (E1): labelled by its title, focus moves in (first [autofocus] or focusable
 * element) and is kept inside (Tab / Shift+Tab), Esc and the close button cancel (not while a request runs), and
 * the focus returns to the element that opened it.
 * Design system 8: `panel` shows it as a side panel on the right (editors with more than five fields or sections;
 * 560 px, `wide` 720 px) with a scrim over the content, a scrolling body and a sticky footer; `subtitle` names the
 * path or site. Without `panel` it is the centred dialog (480 px, `wide` 640 px) for short forms and confirmations.
 * `guard`: after the first input or change inside, closing (×, Esc, backdrop, requestClose(), leaving the page) asks
 * "Änderungen verwerfen?" in the footer first. Editors with their own dirty check don't set it.
 */

const props = defineProps<{ title: string; busy?: boolean; describedBy?: string; wide?: boolean; panel?: boolean; subtitle?: string | null; guard?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const { t } = useI18n()

const uid = `edit-dialog-${Math.random().toString(36).slice(2, 9)}`
const titleId = uid + '-title'
const box = ref<HTMLElement | null>(null)
let opener: HTMLElement | null = null

const FOCUSABLE = 'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'

function focusables(): HTMLElement[] {
  return box.value ? Array.from(box.value.querySelectorAll<HTMLElement>(FOCUSABLE)) : []
}

onMounted(async () => {
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null
  await nextTick()
  const first = box.value?.querySelector<HTMLElement>('[autofocus]') ?? focusables()[0] ?? box.value
  first?.focus()
})

onBeforeUnmount(() => {
  if (opener && document.contains(opener)) opener.focus()
})

/* ---- guard: touched after the first input/change event inside ---- */
const touched = ref(false)
const guarded = computed(() => !!props.guard && touched.value)
const { leaveAsk, confirmDrop } = useLeaveGuard(guarded)
/* the question gets the focus on "Weiter bearbeiten" (Enter does not discard) */
watch(leaveAsk, async (ask) => {
  if (!ask) return
  await nextTick()
  box.value?.querySelector<HTMLElement>('.edit-leave-keep')?.focus()
})
function onInput() {
  if (props.guard) touched.value = true
}

async function close() {
  if (props.busy) return
  if (await confirmDrop()) emit('close')
}

/** closes after the guard question (for the editors' own "Abbrechen" buttons) */
function requestClose() {
  void close()
}
/** the editor saved: no question any more */
function markSaved() {
  touched.value = false
}
defineExpose({ requestClose, markSaved })

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape') {
    e.stopPropagation()
    e.preventDefault()
    close()
    return
  }
  if (e.key !== 'Tab') return
  const items = focusables()
  if (!items.length) {
    e.preventDefault()
    return
  }
  const first = items[0]
  const last = items[items.length - 1]
  const active = document.activeElement
  if (e.shiftKey && (active === first || !box.value?.contains(active))) {
    e.preventDefault()
    last.focus()
  } else if (!e.shiftKey && (active === last || !box.value?.contains(active))) {
    e.preventDefault()
    first.focus()
  }
}
</script>

<template>
  <div class="edit-backdrop" :class="{ 'is-panel': panel }" @click.self="close">
    <div
      ref="box"
      class="edit-dialog"
      :class="{ 'is-wide': wide, 'is-panel': panel }"
      role="dialog"
      aria-modal="true"
      :aria-labelledby="titleId"
      :aria-describedby="describedBy"
      :aria-busy="busy ? 'true' : undefined"
      tabindex="-1"
      @keydown="onKeydown"
      @input="onInput"
      @change="onInput"
    >
      <header class="edit-head">
        <div class="edit-head-text">
          <h2 :id="titleId">{{ title }}</h2>
          <p v-if="subtitle" class="edit-subtitle">{{ subtitle }}</p>
        </div>
        <button type="button" class="edit-close" :aria-label="t('edit.close')" :title="t('edit.close')" :disabled="busy" @click="close">×</button>
      </header>
      <div class="edit-body"><slot /></div>
      <footer v-if="leaveAsk" class="edit-foot edit-leave" role="alertdialog" :aria-label="t('edit.leave.question')">
        <p class="edit-leave-text">{{ t('edit.leave.question') }}</p>
        <button type="button" class="btn btn-secondary edit-leave-keep" autofocus @click="leaveAsk?.(false)">{{ t('edit.leave.keep') }}</button>
        <button type="button" class="btn btn-danger edit-leave-drop" @click="leaveAsk?.(true)">{{ t('edit.leave.drop') }}</button>
      </footer>
      <footer v-else-if="$slots.footer" class="edit-foot"><slot name="footer" /></footer>
    </div>
  </div>
</template>
