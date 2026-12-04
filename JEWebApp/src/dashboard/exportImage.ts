// SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH
import { domToCanvas } from 'modern-screenshot'

/*
 * R18 dashboard export: the dashboard area as image. modern-screenshot copies the DOM into an SVG foreignObject with
 * the computed styles, the chart canvases, the images (blob URLs of the authorised image loads) and the fonts, and
 * draws it into a canvas.
 */

/** Pixels per dashboard pixel of the exported image (twice the configured size, like the analysis charts). */
export const EXPORT_PIXEL_RATIO = 2
/** Largest side of the exported image; browsers refuse bigger canvases. */
export const MAX_EXPORT_SIDE = 8000

/**
 * Capture factor for an element shown at `shownScale` (dashboard pixel → screen pixel): the image gets
 * {@link EXPORT_PIXEL_RATIO} pixels per dashboard pixel, capped so neither side exceeds {@link MAX_EXPORT_SIDE}.
 */
export function captureScale(shownScale: number, shownWidth: number, shownHeight: number): number {
  const base = shownScale > 0 ? EXPORT_PIXEL_RATIO / shownScale : EXPORT_PIXEL_RATIO
  const side = Math.max(shownWidth, shownHeight, 1)
  return Math.max(0.1, Math.min(base, MAX_EXPORT_SIDE / side))
}

/** The element as canvas, `background` behind transparent parts (JPEG/PDF have no transparency). */
export async function captureElement(node: HTMLElement, shownScale: number, background: string): Promise<HTMLCanvasElement> {
  const scale = captureScale(shownScale, node.offsetWidth, node.offsetHeight)
  return domToCanvas(node, { scale, backgroundColor: background, timeout: 30000 })
}

/** File name part of a period: "2026-12-01_2026-12-31" (local dates), empty without period. */
export function periodPart(range: { from: number; to: number } | null): string {
  if (!range) return ''
  const day = (ms: number) => {
    const d = new Date(ms)
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  }
  const from = day(range.from)
  const to = day(range.to)
  return from === to ? from : `${from}_${to}`
}
