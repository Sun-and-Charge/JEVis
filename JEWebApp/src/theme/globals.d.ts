/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
export {}

declare module 'vue' {
  interface ComponentCustomProperties {
    /** ECharts theme of the colour theme, e.g. "jevis-dark" (main.ts) */
    $chartTheme: { name: string }
  }
}
