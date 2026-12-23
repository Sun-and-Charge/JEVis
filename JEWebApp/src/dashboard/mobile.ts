/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { WidgetConfig } from '../api/dashboard'
import { widgetKind } from './widgets'

/*
 * Tender point 06: dashboards on phones (docs/WEB-API.md "Phones: automatic list"). Below MOBILE_WIDTH the dashboard
 * view shows the widgets one below the other as cards instead of the scaled canvas:
 *  - reading order: top to bottom by the widget's top edge (rows of ROW_TOLERANCE px), then left to right;
 *  - a Title widget directly left of a content widget on the same row (a "label | value" pair, gap <= LABEL_GAP)
 *    becomes the card heading; otherwise a Title widget directly above it (same column, gap <= HEADING_GAP);
 *  - widgets lying on an Image widget (overlap > 50 % of their area) stay with the image as one scaled block (plans);
 *  - Arrow, empty widgets and Title widgets without text are left out;
 *  - a card uses the full width, its height follows the widget's aspect ratio (at least MIN_HEIGHT, charts, tables,
 *    tasks, rankings and maps at least MIN_HEIGHT_TALL, single values and texts at least COMPACT_HEIGHT).
 */

export const MOBILE_WIDTH = 640
export const ROW_TOLERANCE = 20
export const HEADING_GAP = 20
/** largest gap between a label (Title widget) and the widget right of it */
export const LABEL_GAP = 30
export const MIN_HEIGHT = 120
export const MIN_HEIGHT_TALL = 240
/** single values and texts (one line) */
export const COMPACT_HEIGHT = 48
/** link widgets (icons) as a compact row */
export const LINK_HEIGHT = 56
/** scale of single widgets (fonts stay readable) */
export const MIN_SCALE = 0.75
export const MAX_SCALE = 1.25

type W = Pick<WidgetConfig, 'uuid' | 'type' | 'x' | 'y' | 'width' | 'height' | 'title' | 'layer'>

export interface Rect {
  x: number
  y: number
  width: number
  height: number
}

export interface MobileCard<T extends W = WidgetConfig> {
  key: string
  /** text of the heading (a Title widget above the content), null if none */
  heading: string | null
  /** uuid of the heading's Title widget */
  headingUuid: string | null
  /** 'widget': one widget; 'block': an image with the widgets on it; 'text': a Title widget on its own */
  kind: 'widget' | 'block' | 'text'
  /** the widgets of the card (block: the image first) */
  widgets: T[]
  /** bounding box of the widgets in dashboard coordinates */
  box: Rect
}

const TALL = new Set(['chart', 'pie', 'table', 'tasks', 'ranking', 'map', 'netGraph', 'sankey', 'video'])
const SKIP = new Set(['arrow', 'empty'])
const COMPACT = new Set(['value', 'string'])

const area = (r: Rect) => Math.max(0, r.width) * Math.max(0, r.height)

function overlap(a: Rect, b: Rect): number {
  const w = Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x)
  const h = Math.min(a.y + a.height, b.y + b.height) - Math.max(a.y, b.y)
  return w > 0 && h > 0 ? w * h : 0
}

function horizontalOverlap(a: Rect, b: Rect): number {
  return Math.max(0, Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x))
}

const rect = (w: W): Rect => ({ x: Number(w.x) || 0, y: Number(w.y) || 0, width: Math.max(0, Number(w.width) || 0), height: Math.max(0, Number(w.height) || 0) })

function bounds(widgets: W[]): Rect {
  const rs = widgets.map(rect)
  const x = Math.min(...rs.map((r) => r.x))
  const y = Math.min(...rs.map((r) => r.y))
  const right = Math.max(...rs.map((r) => r.x + r.width))
  const bottom = Math.max(...rs.map((r) => r.y + r.height))
  return { x, y, width: Math.max(1, right - x), height: Math.max(1, bottom - y) }
}

/** Sorts by reading order: rows of `ROW_TOLERANCE` by the top edge, then left to right. */
export function readingOrder<T extends { x: number; y: number }>(items: T[]): T[] {
  const byY = [...items].sort((a, b) => a.y - b.y || a.x - b.x)
  const rows: T[][] = []
  for (const item of byY) {
    const row = rows[rows.length - 1]
    if (row && item.y - row[0].y <= ROW_TOLERANCE) row.push(item)
    else rows.push([item])
  }
  return rows.flatMap((row) => row.sort((a, b) => a.x - b.x))
}

const hasText = (w: W) => !!(w.title && String(w.title).trim())

/** The cards of the phone list. */
export function mobileCards<T extends W>(widgets: readonly T[]): MobileCard<T>[] {
  const all = widgets.filter((w) => w && area(rect(w)) > 0)
  const images = all.filter((w) => widgetKind(w.type) === 'image')
  const used = new Set<T>()

  /* 1. image blocks: widgets lying on an image (more than half of their area) */
  const blocks = new Map<T, T[]>()
  for (const img of images) blocks.set(img, [])
  for (const w of all) {
    if (widgetKind(w.type) === 'image') continue
    const r = rect(w)
    let best: T | null = null
    let bestShare = 0.5
    for (const img of images) {
      const share = overlap(r, rect(img)) / area(r)
      if (share > bestShare) {
        best = img
        bestShare = share
      }
    }
    if (best) {
      blocks.get(best)!.push(w)
      used.add(w)
    }
  }
  /* an image lying on a larger image belongs to that block */
  for (const img of images) {
    if (used.has(img)) continue
    const r = rect(img)
    for (const other of images) {
      if (other === img || used.has(other) || area(rect(other)) <= area(r)) continue
      if (overlap(r, rect(other)) / area(r) > 0.5) {
        blocks.get(other)!.push(img, ...(blocks.get(img) ?? []))
        blocks.delete(img)
        used.add(img)
        break
      }
    }
  }

  /* 2. content units: blocks and single widgets */
  interface Unit {
    anchor: T
    kind: MobileCard['kind']
    widgets: T[]
  }
  const units: Unit[] = []
  for (const [img, members] of blocks) units.push({ anchor: img, kind: 'block', widgets: [img, ...members.sort((a, b) => (Number(a.layer) || 0) - (Number(b.layer) || 0))] })
  for (const w of all) {
    if (used.has(w) || blocks.has(w)) continue
    const kind = widgetKind(w.type)
    if (kind === 'title' || SKIP.has(kind)) continue
    units.push({ anchor: w, kind: 'widget', widgets: [w] })
  }

  /* 3. headings: a Title widget with text left of a unit on the same row (label | value), else right above it */
  const titles = all.filter((w) => !used.has(w) && widgetKind(w.type) === 'title' && hasText(w))
  const headingOf = new Map<Unit, T>()
  const usedTitles = new Set<T>()
  for (const unit of units) {
    if (unit.kind !== 'widget') continue
    const u = bounds(unit.widgets)
    let best: T | null = null
    let bestGap = Infinity
    for (const title of titles) {
      if (usedTitles.has(title)) continue
      const t = rect(title)
      const gap = u.x - (t.x + t.width)
      if (gap < -ROW_TOLERANCE / 2 || gap > LABEL_GAP) continue
      const vertical = Math.min(t.y + t.height, u.y + u.height) - Math.max(t.y, u.y)
      if (vertical < 0.5 * Math.min(t.height, u.height)) continue
      if (gap < bestGap) {
        best = title
        bestGap = gap
      }
    }
    if (best) {
      headingOf.set(unit, best)
      usedTitles.add(best)
    }
  }
  for (const title of readingOrder(titles)) {
    if (usedTitles.has(title)) continue
    const t = rect(title)
    let best: Unit | null = null
    let bestGap = Infinity
    let bestArea = 0
    for (const unit of units) {
      if (headingOf.has(unit)) continue
      const u = bounds(unit.widgets)
      const gap = u.y - (t.y + t.height)
      if (gap < -ROW_TOLERANCE / 2 || gap > HEADING_GAP) continue
      if (horizontalOverlap(t, u) < 0.5 * Math.min(t.width, u.width)) continue
      /* nearly the same gap (e.g. a link icon lying on a chart's corner): the larger widget gets the heading */
      const area = u.width * u.height
      const closer = gap < bestGap - ROW_TOLERANCE / 2
      const sameRowLarger = Math.abs(gap - bestGap) <= ROW_TOLERANCE / 2 && area > bestArea
      if (closer || sameRowLarger) {
        best = unit
        bestGap = gap
        bestArea = area
      }
    }
    if (best) {
      headingOf.set(best, title)
      usedTitles.add(title)
    }
  }

  /* 4. cards in reading order (a card with heading starts at its heading) */
  const cards: (MobileCard<T> & { x: number; y: number })[] = units.map((unit) => {
    const heading = headingOf.get(unit) ?? null
    const box = bounds(unit.widgets)
    const start = heading ? rect(heading) : box
    return {
      key: String(unit.anchor.uuid),
      heading: heading ? String(heading.title).trim() : null,
      headingUuid: heading ? String(heading.uuid) : null,
      kind: unit.kind,
      widgets: unit.widgets,
      box,
      x: start.x,
      y: start.y,
    }
  })
  for (const title of titles) {
    if (usedTitles.has(title)) continue
    const box = rect(title)
    cards.push({ key: String(title.uuid), heading: null, headingUuid: null, kind: 'text', widgets: [title], box, x: box.x, y: box.y })
  }
  return readingOrder(cards).map(({ x: _x, y: _y, ...card }) => card)
}

/** Layout of a card in a column of `width` px: scale, height and the widgets moved into the card's box. */
export interface CardLayout<T extends W = WidgetConfig> {
  scale: number
  /** px */
  height: number
  widgets: T[]
}

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v))
const minHeight = (kind: string) => (TALL.has(kind) ? MIN_HEIGHT_TALL : COMPACT.has(kind) ? COMPACT_HEIGHT : MIN_HEIGHT)

export function cardLayout<T extends W>(card: MobileCard<T>, width: number): CardLayout<T> {
  const w = Math.max(1, width)
  if (card.kind === 'block') {
    /* plans: the whole block scaled to the width, proportions kept */
    const scale = w / card.box.width
    return {
      scale,
      height: Math.round(card.box.height * scale),
      widgets: card.widgets.map((x) => ({ ...x, x: (Number(x.x) || 0) - card.box.x, y: (Number(x.y) || 0) - card.box.y })),
    }
  }
  const only = card.widgets[0]
  const ratio = card.box.height / card.box.width
  const scale = clamp(w / card.box.width, MIN_SCALE, MAX_SCALE)
  /* a Title widget on its own keeps its height (one line of text), the others follow their aspect ratio */
  const height =
    card.kind === 'text'
      ? Math.round(Math.max(32, card.box.height * scale))
      : /* never taller than the widget itself at MAX_SCALE: a small icon or link must not become a full-width square */
        widgetKind(only.type) === 'link'
          ? LINK_HEIGHT
          : Math.round(Math.max(minHeight(widgetKind(only.type)), Math.min(w * ratio, card.box.height * MAX_SCALE)))
  return { scale, height, widgets: [{ ...only, x: 0, y: 0, width: w / scale, height: height / scale }] }
}

/** localStorage key of the "Originalansicht" switch of a dashboard. */
export const originalViewKey = (dashboardId: number) => `jevis.dashboard.original.${dashboardId}`

export function readOriginalView(storage: Pick<Storage, 'getItem'> | null | undefined, dashboardId: number): boolean {
  try {
    return storage?.getItem(originalViewKey(dashboardId)) === '1'
  } catch {
    return false
  }
}

export function writeOriginalView(storage: Pick<Storage, 'setItem' | 'removeItem'> | null | undefined, dashboardId: number, on: boolean): void {
  try {
    if (on) storage?.setItem(originalViewKey(dashboardId), '1')
    else storage?.removeItem(originalViewKey(dashboardId))
  } catch {
    /* private mode: not remembered */
  }
}
