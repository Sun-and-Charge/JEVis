/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { applyTheme, normalise, parsePrefs, resolveTheme, THEME_KEY, type ThemeChoice, type ThemePrefs } from '../theme/theme'

function systemQuery(): MediaQueryList | null {
  return typeof window !== 'undefined' && window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null
}

function readStorage(): string | null {
  try {
    return localStorage.getItem(THEME_KEY)
  } catch {
    return null
  }
}

/** Colour theme and expert mode of this browser. */
export const useThemeStore = defineStore('theme', () => {
  const prefs = ref<ThemePrefs>(parsePrefs(readStorage()))
  const query = systemQuery()
  const systemDark = ref(query?.matches ?? false)
  query?.addEventListener('change', (e) => {
    systemDark.value = e.matches
    apply()
  })

  const applied = computed(() => resolveTheme(prefs.value.theme, systemDark.value))

  function apply(): void {
    applyTheme(applied.value)
  }

  function update(change: Partial<ThemePrefs>): void {
    prefs.value = normalise({ ...prefs.value, ...change })
    try {
      localStorage.setItem(THEME_KEY, JSON.stringify(prefs.value))
    } catch {
      /* storage blocked: the choice lasts for this page */
    }
    apply()
  }

  return {
    theme: computed(() => prefs.value.theme),
    expert: computed(() => prefs.value.expert),
    applied,
    apply,
    setTheme: (theme: ThemeChoice) => update({ theme }),
    setExpert: (expert: boolean) => update({ expert }),
  }
})
