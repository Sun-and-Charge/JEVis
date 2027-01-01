<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { AuthError, type MfaStatus } from '../api/auth'
import MfaSetup from '../components/MfaSetup.vue'
import PageHeader from '../components/page/PageHeader.vue'
import { useAuthStore } from '../stores/auth'

const { t } = useI18n()
const auth = useAuthStore()

const status = ref<MfaStatus | null>(null)
const mode = ref<'view' | 'setup' | 'disable'>('view')
const password = ref('')
const code = ref('')
const busy = ref(false)
const error = ref('')
const notice = ref('')

async function load() {
  error.value = ''
  try {
    status.value = await auth.mfaStatus()
  } catch {
    error.value = t('mfa.loadFailed')
  }
}

async function setupDone() {
  mode.value = 'view'
  notice.value = t('mfa.activatedNotice')
  await load()
}

async function disable() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (await auth.mfaDisable(password.value, code.value.replace(/\s/g, ''))) {
      password.value = code.value = ''
      mode.value = 'view'
      notice.value = t('mfa.disabledNotice')
      await load()
    } else {
      error.value = t('mfa.disableFailed')
    }
  } catch (e) {
    error.value = e instanceof AuthError && e.status === 429 ? t('login.locked') : t('login.error')
  } finally {
    busy.value = false
  }
}

function cancel() {
  mode.value = 'view'
  password.value = code.value = ''
  error.value = ''
}

onMounted(load)
</script>

<template>
  <section class="page" aria-labelledby="mfa-title">
    <PageHeader :title="t('mfa.title')" title-id="mfa-title" :description="t('mfa.description')" />
    <p class="muted">{{ t('mfa.intro') }}</p>
    <p v-if="notice && mode === 'view'" class="alert alert-ok" role="status">{{ notice }}</p>
    <p v-if="error && mode !== 'setup'" class="alert alert-error" role="alert">{{ error }}</p>

    <template v-if="status && mode === 'view'">
      <p class="state" data-test="state">
        <strong>{{ status.enabled ? t('mfa.stateOn') : t('mfa.stateOff') }}</strong>
        <span v-if="status.required"> · {{ t('mfa.required') }}</span>
      </p>
      <p v-if="status.enabled && status.recoveryCodesLeft !== undefined" class="muted">
        {{ t('mfa.codesLeft', { n: status.recoveryCodesLeft }) }}
      </p>
      <button v-if="!status.enabled" class="btn btn-primary" type="button" @click="mode = 'setup'; notice = ''">{{ t('mfa.setup') }}</button>
      <button v-else-if="!status.required" class="btn btn-secondary" type="button" @click="mode = 'disable'; notice = ''">{{ t('mfa.disable') }}</button>
      <p v-else class="muted">{{ t('mfa.requiredText') }}</p>
    </template>

    <MfaSetup v-if="mode === 'setup'" @done="setupDone" @cancel="cancel" />

    <form v-if="mode === 'disable'" novalidate @submit.prevent="disable">
      <p class="muted">{{ t('mfa.disableText') }}</p>
      <div class="field">
        <label for="mfa-off-password">{{ t('password.current') }}</label>
        <input id="mfa-off-password" v-model="password" type="password" autocomplete="current-password" required />
      </div>
      <div class="field">
        <label for="mfa-off-code">{{ t('login.mfaCode') }}</label>
        <input id="mfa-off-code" v-model="code" inputmode="numeric" autocomplete="one-time-code" required />
      </div>
      <div class="actions">
        <button class="btn btn-secondary" type="button" @click="cancel">{{ t('mfa.cancel') }}</button>
        <button class="btn btn-danger" type="submit" :disabled="busy || !password || !code">{{ t('mfa.disable') }}</button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.page {
  max-width: 40rem;
}

.state {
  margin: 0 0 var(--space-2);
}

.actions {
  display: flex;
  gap: var(--space-2);
}
</style>
