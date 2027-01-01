/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import { appliedTheme } from './theme'
import { CHART_SERIES, THEME_COLORS } from './tokens'

/*
 * Colours of the app's charts (ECharts draws on a canvas and cannot read CSS variables). The getters read the active
 * theme, so a chart option computed with them is computed again when the theme changes. Dashboard widgets do not
 * use them: dashboards keep their own colours.
 */
function token(name: string): string {
  return THEME_COLORS[appliedTheme.value][name]
}

export const chart = {
  /** text, titles, legends */
  get ink(): string {
    return token('text')
  },
  /** axis labels, secondary text */
  get muted(): string {
    return token('text-muted')
  },
  /** grid and axis lines */
  get line(): string {
    return token('line')
  },
  /** de-emphasised series (expected values, off days) */
  get grey(): string {
    return token('line-strong')
  },
  /** main series */
  get accent(): string {
    return CHART_SERIES[appliedTheme.value][0]
  },
  /** highlight (notes, selection) */
  get highlight(): string {
    return token('accent')
  },
  get ok(): string {
    return token('ok')
  },
  get warn(): string {
    return token('warn')
  },
  get error(): string {
    return token('error')
  },
  /** background of tooltips and exported images */
  get surface(): string {
    return token('surface')
  },
  get series(): string[] {
    return CHART_SERIES[appliedTheme.value]
  },
  font: 'Montserrat, Segoe UI, Arial, sans-serif',
}
