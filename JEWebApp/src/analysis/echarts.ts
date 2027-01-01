/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

// Only the parts of Apache ECharts that the analysis view needs (keeps the bundle small).
import { registerLocale, registerTheme, use } from 'echarts/core'
import { BarChart, HeatmapChart, LineChart, PieChart, ScatterChart } from 'echarts/charts'
import {
  DataZoomInsideComponent,
  DataZoomSliderComponent,
  GridComponent,
  LegendScrollComponent,
  MarkAreaComponent,
  MarkLineComponent,
  MarkPointComponent,
  TooltipComponent,
  VisualMapContinuousComponent,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import langDE from 'echarts/i18n/langDE-obj.js'
import { CHART_SERIES, THEME_COLORS, type ThemeName } from '../theme/tokens'

use([
  LineChart,
  BarChart,
  ScatterChart,
  PieChart,
  HeatmapChart,
  GridComponent,
  TooltipComponent,
  LegendScrollComponent,
  DataZoomInsideComponent,
  DataZoomSliderComponent,
  VisualMapContinuousComponent,
  MarkPointComponent,
  MarkLineComponent,
  // E3: filled areas of limit lines
  MarkAreaComponent,
  CanvasRenderer,
])
registerLocale('DE', langDE as Parameters<typeof registerLocale>[1])

/** ECharts locale for the app language (month and day names of time axes). */
export function echartsLocale(locale: string): string {
  return locale.startsWith('de') ? 'DE' : 'EN'
}

/*
 * Design system section 3: one ECharts theme per colour theme ("jevis-light", "jevis-dark", "jevis-bridge"), given to
 * every chart of the app by App.vue. Dashboard widgets use "jevis-content" (the ECharts defaults): dashboards keep
 * their own colours.
 */
function chartTheme(name: ThemeName): object {
  const c = THEME_COLORS[name]
  const axis = {
    axisLine: { lineStyle: { color: c['line-strong'] } },
    axisTick: { lineStyle: { color: c['line-strong'] } },
    axisLabel: { color: c['text-muted'] },
    splitLine: { lineStyle: { color: c.line } },
    nameTextStyle: { color: c['text-muted'] },
  }
  return {
    color: CHART_SERIES[name],
    backgroundColor: 'transparent',
    textStyle: { color: c.text, fontFamily: 'Montserrat, Segoe UI, Arial, sans-serif' },
    title: { textStyle: { color: c.text }, subtextStyle: { color: c['text-muted'] } },
    legend: { textStyle: { color: c.text }, pageTextStyle: { color: c['text-muted'] } },
    tooltip: { backgroundColor: c.surface, borderColor: c.line, textStyle: { color: c.text } },
    categoryAxis: axis,
    valueAxis: axis,
    timeAxis: axis,
    logAxis: axis,
    dataZoom: { textStyle: { color: c['text-muted'] }, borderColor: c.line, fillerColor: c['accent-bg'] + '99' },
    visualMap: { textStyle: { color: c['text-muted'] } },
  }
}

for (const name of Object.keys(THEME_COLORS) as ThemeName[]) registerTheme('jevis-' + name, chartTheme(name))
registerTheme('jevis-content', {})
