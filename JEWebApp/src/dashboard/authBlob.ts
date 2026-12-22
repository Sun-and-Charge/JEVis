/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { onBeforeUnmount, ref, watch, type Ref } from 'vue'
import type { HttpClient } from '../api/http'

/**
 * Loads a file of the API with the Bearer token (a <video> cannot send it) and offers it as blob URL. `path` null: no
 * file. The URL is released when the path changes or the component goes away.
 */
export function useAuthBlob(http: Pick<HttpClient, 'getBlob'>, path: Ref<string | null>) {
  const url = ref<string | null>(null)
  const state = ref<'none' | 'loading' | 'ready' | 'error'>('none')
  let seq = 0

  function release() {
    if (url.value && typeof URL.revokeObjectURL === 'function') URL.revokeObjectURL(url.value)
    url.value = null
  }

  async function load(p: string | null) {
    const current = ++seq
    release()
    if (!p) {
      state.value = 'none'
      return
    }
    state.value = 'loading'
    try {
      const blob = await http.getBlob(p)
      if (current !== seq) return
      if (typeof URL.createObjectURL !== 'function') throw new Error('no blob URLs')
      url.value = URL.createObjectURL(blob)
      state.value = 'ready'
    } catch {
      if (current === seq) state.value = 'error'
    }
  }

  watch(path, load, { immediate: true })
  onBeforeUnmount(() => {
    seq++
    release()
  })
  return { url, state }
}
