// SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH
import { describe, expect, it } from 'vitest'
import { captureScale, EXPORT_PIXEL_RATIO, MAX_EXPORT_SIDE, periodPart } from '../src/dashboard/exportImage'

/* R18 dashboard export: capture factor and file name part. */
describe('dashboard export', () => {
  it('captures two pixels per dashboard pixel whatever the zoom', () => {
    expect(captureScale(1, 1200, 800)).toBe(EXPORT_PIXEL_RATIO)
    expect(captureScale(0.5, 600, 400)).toBe(4)
    expect(captureScale(2, 2400, 1600)).toBe(1)
    expect(captureScale(0, 100, 100)).toBe(EXPORT_PIXEL_RATIO)
  })

  it('keeps the image below the largest canvas side', () => {
    const scale = captureScale(0.25, 3000, 1000)
    expect(3000 * scale).toBeLessThanOrEqual(MAX_EXPORT_SIDE)
    expect(scale).toBeCloseTo(MAX_EXPORT_SIDE / 3000)
  })

  it('names the period by local dates', () => {
    expect(periodPart(null)).toBe('')
    expect(periodPart({ from: new Date(2026, 11, 1, 0, 0).getTime(), to: new Date(2026, 11, 31, 23, 59).getTime() })).toBe('2026-12-01_2026-12-31')
    expect(periodPart({ from: new Date(2026, 11, 4, 0, 0).getTime(), to: new Date(2026, 11, 4, 23, 59).getTime() })).toBe('2026-12-04')
  })
})
