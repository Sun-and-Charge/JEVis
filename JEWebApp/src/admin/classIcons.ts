/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from '../api/http'
import { loadClassIcon } from '../api/objects'

/*
 * Class icons of the object tree (E10.2): loaded once per class with the Bearer token (an <img src> cannot send it)
 * and kept as object URL for the session; null when the class has no icon or it cannot be loaded (the tree then
 * shows its generic icon).
 */

const cache = new Map<string, Promise<string | null>>()

export function classIconUrl(http: Pick<HttpClient, 'getBlob'>, jevisClass: string | null | undefined): Promise<string | null> {
  if (!jevisClass) return Promise.resolve(null)
  let entry = cache.get(jevisClass)
  if (!entry) {
    entry = (async () => {
      try {
        if (typeof http.getBlob !== 'function' || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') return null
        const blob = await loadClassIcon(http, jevisClass)
        return blob && blob.size > 0 ? URL.createObjectURL(blob) : null
      } catch {
        return null
      }
    })()
    cache.set(jevisClass, entry)
  }
  return entry
}

/** Forgets the loaded icons (tests, logout). */
export function clearClassIcons(): void {
  for (const entry of cache.values()) {
    void entry.then((url) => {
      if (url && typeof URL !== 'undefined' && typeof URL.revokeObjectURL === 'function') URL.revokeObjectURL(url)
    })
  }
  cache.clear()
}
