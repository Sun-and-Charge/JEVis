/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { computed, createApp, reactive } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import { i18n } from './i18n'
import { router } from './router'
import './styles/main.css'
import { useThemeStore } from './stores/theme'
import { appliedTheme } from './theme/theme'

document.documentElement.lang = i18n.global.locale.value
const app = createApp(App).use(createPinia()).use(i18n).use(router)
/* ECharts theme of the app's charts (registered in analysis/echarts.ts); a global, so the login page does not load
 * ECharts */
app.config.globalProperties.$chartTheme = reactive({ name: computed(() => 'jevis-' + appliedTheme.value) })
/* the colour theme before the first paint, also on the login page */
useThemeStore().apply()
app.mount('#app')
