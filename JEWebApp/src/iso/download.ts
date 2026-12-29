/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

/** File name for the download attribute: no path parts or control characters. */
export function safeFileName(name: string | null | undefined, fallback = 'download'): string {
  const base = (name ?? '').split(/[\\/]/).pop() ?? ''
  // eslint-disable-next-line no-control-regex
  const clean = base.replace(/[\u0000-\u001f\u007f]/g, '').trim()
  return clean || fallback
}

/** Saves a downloaded blob under a file name (object URL + <a download>); the URL is revoked afterwards. */
export function saveBlob(blob: Blob, name: string): void {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = safeFileName(name)
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  try {
    a.click()
  } finally {
    a.remove()
    setTimeout(() => URL.revokeObjectURL(url), 30_000)
  }
}

/**
 * Lets the browser download a same-origin URL itself (streamed to disk, nothing in memory): a hidden anchor, the
 * server answers with Content-Disposition attachment so the page stays. Only relative URLs of the web service.
 */
export function openDownload(url: string, name?: string | null): void {
  if (!url.startsWith('/') || url.startsWith('//')) throw new Error('unexpected download URL')
  const a = document.createElement('a')
  a.href = url
  a.download = safeFileName(name)
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  try {
    a.click()
  } finally {
    a.remove()
  }
}
