/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

/*
 * Tender point 06: access token of the embed page `/embed/map` (Control Center map widget in a JavaFX WebView). The CC
 * passes the token in the URL fragment (`#token=…`, never sent to the server); the page reads it once and removes it
 * from the address. A fresh token comes from the CC bridge `window.jevisToken()` when the first one expired.
 */

declare global {
  interface Window {
    jevisToken?: () => string | null | undefined
    /** CC bridge: opens a dashboard (`kind` "dashboard", its id) or the overview of a place ("overview", place id) */
    jevisOpen?: (kind: string, id: number) => void
  }
}

/** The token of a fragment like `#token=abc&x=1`, null if none. */
export function tokenFromHash(hash: string | null | undefined): string | null {
  const raw = (hash ?? '').replace(/^#/, '')
  if (!raw) return null
  const value = new URLSearchParams(raw).get('token')
  return value && value.trim() ? value.trim() : null
}

/** Reads the token from the address once and removes the fragment (history.replaceState, no navigation). */
export function takeTokenFromLocation(loc: Pick<Location, 'hash' | 'pathname' | 'search'>, history: Pick<History, 'replaceState' | 'state'>): string | null {
  const token = tokenFromHash(loc.hash)
  if (loc.hash) history.replaceState(history.state, '', loc.pathname + loc.search)
  return token
}

/** Token holder of the embed page: the fragment token, renewed through the bridge. */
export class EmbedToken {
  private current: string | null

  constructor(initial: string | null, private readonly bridge: () => (() => string | null | undefined) | undefined) {
    this.current = initial ?? this.fromBridge()
  }

  get(): string | null {
    return this.current
  }

  /** Asks the bridge for a fresh token; true if it gave a different one. */
  refresh(): boolean {
    const next = this.fromBridge()
    if (!next || next === this.current) return false
    this.current = next
    return true
  }

  private fromBridge(): string | null {
    try {
      const fn = this.bridge()
      const v = fn ? fn() : null
      return typeof v === 'string' && v.trim() ? v.trim() : null
    } catch {
      return null
    }
  }
}
