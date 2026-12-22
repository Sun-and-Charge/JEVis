/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

/** Playback settings of a Video widget (normalised `config` of GET /web/dashboards/{id}). */
export interface VideoSettings {
  objectId: number | null
  autoplay: boolean
  loop: boolean
  muted: boolean
  controls: boolean
}

/**
 * The settings to play with: browsers start only muted videos by themselves, so autoplay forces muted; a video that
 * plays muted by autoplay although sound was wanted (`muted` false) gets the controls to switch it on.
 */
export function videoSettings(config: Record<string, unknown> | null | undefined): VideoSettings {
  const c = config ?? {}
  const id = typeof c.objectId === 'number' && Number.isFinite(c.objectId) && c.objectId > 0 ? c.objectId : null
  const autoplay = c.autoplay !== false
  const wantedMuted = c.muted !== false
  return {
    objectId: id,
    autoplay,
    loop: c.loop !== false,
    muted: autoplay || wantedMuted,
    controls: c.controls === true || (autoplay && !wantedMuted),
  }
}
