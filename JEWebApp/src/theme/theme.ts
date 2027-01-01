/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */

import { ref } from 'vue'

/*
 * Colour themes (design system, section 3): "Hell", "Dunkel", "Wie System" (default) and "Bridge", which is only
 * available in expert mode. Stored per browser, so the login page already has the chosen theme.
 */

export type ThemeChoice = 'system' | 'light' | 'dark' | 'bridge'
export type AppliedTheme = 'light' | 'dark' | 'bridge'

export interface ThemePrefs {
  theme: ThemeChoice
  expert: boolean
}

export const THEME_KEY = 'jevis.theme'
const CHOICES: readonly ThemeChoice[] = ['system', 'light', 'dark', 'bridge']
export const DEFAULT_PREFS: ThemePrefs = { theme: 'system', expert: false }

/** Settings from the browser storage; unknown or damaged values give the defaults. */
export function parsePrefs(raw: string | null): ThemePrefs {
  if (!raw) return { ...DEFAULT_PREFS }
  try {
    const value = JSON.parse(raw) as Partial<ThemePrefs>
    const expert = value.expert === true
    const theme = CHOICES.includes(value.theme as ThemeChoice) ? (value.theme as ThemeChoice) : 'system'
    return normalise({ theme, expert })
  } catch {
    return { ...DEFAULT_PREFS }
  }
}

/** Bridge needs expert mode: turning expert mode off while Bridge is active goes back to "Wie System". */
export function normalise(prefs: ThemePrefs): ThemePrefs {
  return prefs.theme === 'bridge' && !prefs.expert ? { theme: 'system', expert: false } : prefs
}

/** The theme shown for a choice. */
export function resolveTheme(choice: ThemeChoice, systemDark: boolean): AppliedTheme {
  if (choice === 'system') return systemDark ? 'dark' : 'light'
  return choice
}

/** The theme on the document; canvas charts read their colours from it (reactive, so charts follow a change). */
export const appliedTheme = ref<AppliedTheme>('light')

/** Sets the theme on the document: `data-theme` selects the tokens, `color-scheme` the native controls. */
export function applyTheme(theme: AppliedTheme, root: HTMLElement = document.documentElement): void {
  appliedTheme.value = theme
  root.dataset.theme = theme
  root.style.colorScheme = theme === 'light' ? 'light' : 'dark'
}
