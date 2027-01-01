<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { notices, dismissNotice } from '../notices'

/* notices of write answers (e.g. dependent rows not recalculated); they stay until closed */
const { t } = useI18n()
</script>

<template>
  <div class="notice-host" role="status" aria-live="polite">
    <div v-for="n in notices" :key="n.id" class="alert alert-error notice" data-notice>
      <span>{{ t(n.key, n.params) }}</span>
      <button type="button" class="notice-close" :aria-label="t('notices.close')" @click="dismissNotice(n.id)">×</button>
    </div>
  </div>
</template>

<style scoped>
.notice-host {
  position: fixed;
  right: 1rem;
  bottom: 1rem;
  z-index: 2000;
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
  max-width: min(28rem, calc(100vw - 2rem));
}
.notice {
  display: flex;
  align-items: flex-start;
  gap: 0.75rem;
  margin-bottom: 0;
  box-shadow: 0 4px 16px rgb(0 0 0 / 0.15);
}
.notice span {
  flex: 1;
}
.notice-close {
  border: 0;
  background: transparent;
  font-size: var(--font-lg);
  line-height: 1;
  cursor: pointer;
  color: inherit;
}
</style>
