/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { i18n } from '../../src/i18n'
import ConfirmDialog from '../../src/components/edit/ConfirmDialog.vue'
import EditDialog from '../../src/components/edit/EditDialog.vue'

const global = { plugins: [i18n] }

describe('editor containers (design system 8, 9)', () => {
  it('panel mode is a side panel with subtitle', () => {
    i18n.global.locale.value = 'de'
    const w = mount(EditDialog, { props: { title: 'Benutzer bearbeiten', subtitle: 'Musterwerk', panel: true, wide: true }, slots: { default: '<input />' }, global, attachTo: document.body })
    expect(w.get('.edit-backdrop').classes()).toContain('is-panel')
    expect(w.get('.edit-dialog').classes()).toEqual(expect.arrayContaining(['is-panel', 'is-wide']))
    expect(w.get('.edit-subtitle').text()).toBe('Musterwerk')
    w.unmount()
  })

  it('guard asks before discarding entries, keep editing stays open', async () => {
    const w = mount(EditDialog, { props: { title: 'X', panel: true, guard: true }, slots: { default: '<input class="f" />', footer: '<button class="own">Abbrechen</button>' }, global, attachTo: document.body })
    await w.get('.edit-close').trigger('click')
    await flushPromises()
    expect(w.emitted('close')).toHaveLength(1)

    await w.get('input.f').trigger('input')
    await w.get('.edit-close').trigger('click')
    await flushPromises()
    expect(w.find('.edit-leave').exists()).toBe(true)
    expect(w.find('.own').exists()).toBe(false)
    expect(document.activeElement?.classList.contains('edit-leave-keep')).toBe(true)
    await w.get('.edit-leave-keep').trigger('click')
    await flushPromises()
    expect(w.emitted('close')).toHaveLength(1)
    expect(w.find('.own').exists()).toBe(true)

    ;(w.vm as unknown as { requestClose: () => void }).requestClose()
    await flushPromises()
    await w.get('.edit-leave-drop').trigger('click')
    await flushPromises()
    expect(w.emitted('close')).toHaveLength(2)
    w.unmount()
  })

  it('confirm: cancel left, action right; danger focuses cancel', async () => {
    const w = mount(ConfirmDialog, { props: { title: 'Notiz löschen?', message: 'Die Notiz wird gelöscht.', confirmLabel: 'Löschen', danger: true }, global, attachTo: document.body })
    await flushPromises()
    const buttons = w.findAll('.edit-foot button')
    expect(buttons.map((b) => b.text())).toEqual(['Abbrechen', 'Löschen'])
    expect(buttons[1].classes()).toContain('btn-danger')
    expect(document.activeElement).toBe(buttons[0].element)
    w.unmount()
  })

  it('confirm without danger focuses the action', async () => {
    const w = mount(ConfirmDialog, { props: { title: 'Übernehmen?', message: 'x', confirmLabel: 'Übernehmen' }, global, attachTo: document.body })
    await flushPromises()
    expect(document.activeElement).toBe(w.findAll('.edit-foot button')[1].element)
    w.unmount()
  })
})
