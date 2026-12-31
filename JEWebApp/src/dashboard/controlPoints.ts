/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { ref, shallowRef, watch, type Ref } from 'vue'
import type { DashboardConfig } from '../api/dashboard'
import type { HttpClient } from '../api/http'
import { loadControlPoints, type ControlPoint } from '../api/operation'
import { controlPointOf, isInputWidget, pointListOf } from '../operation/operation'

/*
 * Tender point 14 "Auf Anlage schreiben": the control points of the dashboard's input widgets. The server passes the
 * widget key `controlPoint` in the configuration of every input widget (`config.controlPoint`, null if none).
 * The points come from GET /web/operation (all readable ones); a configured point the user cannot read stays `null`.
 */

export interface WidgetOperation {
  /** widget uuid → control point id */
  byWidget: Map<string, number>
  /** control point id → point (the readable ones) */
  points: Map<number, ControlPoint>
  /** the points are loaded (until then the widgets wait instead of showing "not available") */
  loaded: boolean
  /** reads the points again (after a command) */
  reload: () => void
}

/** uuid → control point id from the view configuration (`config.controlPoint` of the input widgets). */
export function configControlPoints(config: Pick<DashboardConfig, 'widgets'> | null | undefined): Map<string, number> {
  const out = new Map<string, number>()
  for (const w of config?.widgets ?? []) {
    if (!isInputWidget(w.type)) continue
    const id = controlPointOf(w.config ?? {})
    if (id != null) out.set(String(w.uuid), id)
  }
  return out
}

export function useWidgetControlPoints(options: {
  http: Pick<HttpClient, 'get'>
  config: Ref<DashboardConfig | null>
  locale: () => string
}) {
  const byWidget = shallowRef<Map<string, number>>(new Map())
  const points = shallowRef<Map<number, ControlPoint>>(new Map())
  const loaded = ref(false)
  let seq = 0

  async function loadPoints(mine: number) {
    if (!byWidget.value.size) {
      points.value = new Map()
      loaded.value = true
      return
    }
    try {
      const list = pointListOf(await loadControlPoints(options.http, null, options.locale()), options.locale() === 'de')
      if (mine !== seq) return
      points.value = new Map(list.points.map((p) => [p.id, p]))
    } catch {
      if (mine === seq) points.value = new Map()
    } finally {
      if (mine === seq) loaded.value = true
    }
  }

  async function load() {
    const mine = ++seq
    const config = options.config.value
    loaded.value = false
    if (!config || !config.widgets.some((w) => isInputWidget(w.type))) {
      byWidget.value = new Map()
      points.value = new Map()
      loaded.value = true
      return
    }
    byWidget.value = configControlPoints(config)
    await loadPoints(mine)
  }

  function reload() {
    const mine = ++seq
    void loadPoints(mine)
  }

  watch(options.config, () => void load(), { immediate: true })

  return { byWidget, points, loaded, reload }
}
