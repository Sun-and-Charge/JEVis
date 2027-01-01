<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { AuthError } from '../api/auth'
import { useAuthStore } from '../stores/auth'

/**
 * Setting up the two-factor login with an authenticator app: in the account (asks for the password first) or during
 * the login when 2FA is required (the password was checked in the first login step).
 */
const props = defineProps<{ duringLogin?: boolean }>()
const emit = defineEmits<{ done: []; cancel: [] }>()

const { t } = useI18n()
const auth = useAuthStore()

const step = ref<'password' | 'scan' | 'codes'>(props.duringLogin ? 'scan' : 'password')
const password = ref('')
const code = ref('')
const secret = ref('')
const qrSvg = ref('')
const recoveryCodes = ref<string[]>([])
const saved = ref(false)
const busy = ref(false)
const error = ref('')
const codeInput = ref<HTMLInputElement | null>(null)

/** the secret in groups of four for typing it in by hand */
const secretGroups = computed(() => secret.value.replace(/(.{4})/g, '$1 ').trim())
const qrSrc = computed(() => (qrSvg.value ? 'data:image/svg+xml;base64,' + btoa(qrSvg.value) : ''))

function errorText(e: unknown): string {
  if (e instanceof AuthError && e.status === 429) return t('login.locked')
  return t('login.error')
}

async function start() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const status = await auth.mfaSetup(props.duringLogin ? undefined : password.value)
    if (!status) {
      error.value = props.duringLogin ? t('login.error') : t('password.wrongCurrent')
      return
    }
    secret.value = status.secret ?? ''
    qrSvg.value = status.qrSvg ?? ''
    password.value = ''
    step.value = 'scan'
    await nextTick()
    codeInput.value?.focus()
  } catch (e) {
    error.value = errorText(e)
  } finally {
    busy.value = false
  }
}

async function confirm() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const codes = await auth.mfaConfirm(code.value.replace(/\s/g, ''))
    if (!codes) {
      error.value = t('login.mfaFailed')
      return
    }
    recoveryCodes.value = codes
    code.value = ''
    step.value = 'codes'
  } catch (e) {
    error.value = errorText(e)
  } finally {
    busy.value = false
  }
}

function codesText(): string {
  return t('mfa.codesFileHeader', { user: auth.user?.name ?? '' }) + '\n\n' + recoveryCodes.value.join('\n') + '\n'
}

function download() {
  const url = URL.createObjectURL(new Blob([codesText()], { type: 'text/plain;charset=utf-8' }))
  const a = document.createElement('a')
  a.href = url
  a.download = 'wiederherstellungscodes.txt'
  a.click()
  URL.revokeObjectURL(url)
}

async function copy() {
  try {
    await navigator.clipboard.writeText(codesText())
  } catch {
    /* no clipboard (e.g. http): download stays available */
  }
}

onMounted(() => {
  if (props.duringLogin) void start()
})
</script>

<template>
  <div class="mfa-setup">
    <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>

    <form v-if="step === 'password'" novalidate @submit.prevent="start">
      <p class="muted">{{ t('mfa.passwordText') }}</p>
      <div class="field">
        <label for="mfa-password">{{ t('password.current') }}</label>
        <input id="mfa-password" v-model="password" type="password" autocomplete="current-password" required />
      </div>
      <div class="actions">
        <button class="btn btn-primary" type="submit" :disabled="busy || !password">{{ t('mfa.next') }}</button>
        <button class="btn" type="button" @click="emit('cancel')">{{ t('mfa.cancel') }}</button>
      </div>
    </form>

    <form v-else-if="step === 'scan'" novalidate @submit.prevent="confirm">
      <ol class="steps">
        <li>{{ t('mfa.scanApp') }}</li>
        <li>{{ t('mfa.scanQr') }}</li>
        <li>{{ t('mfa.scanCode') }}</li>
      </ol>
      <div v-if="qrSrc" class="qr"><img :src="qrSrc" :alt="t('mfa.qrAlt')" width="200" height="200" /></div>
      <p v-if="secret" class="secret">
        {{ t('mfa.secretText') }}<br />
        <code data-test="secret">{{ secretGroups }}</code>
      </p>
      <div class="field">
        <label for="mfa-code">{{ t('login.mfaCode') }}</label>
        <input
          id="mfa-code"
          ref="codeInput"
          v-model="code"
          inputmode="numeric"
          autocomplete="one-time-code"
          maxlength="7"
          required
        />
      </div>
      <div class="actions">
        <button class="btn btn-primary" type="submit" :disabled="busy || !code">{{ t('mfa.activate') }}</button>
        <button class="btn" type="button" @click="emit('cancel')">{{ t('mfa.cancel') }}</button>
      </div>
    </form>

    <div v-else>
      <p class="alert alert-ok" role="status">{{ t('mfa.activated') }}</p>
      <p>{{ t('mfa.codesText') }}</p>
      <ul class="codes" data-test="codes">
        <li v-for="c in recoveryCodes" :key="c"><code>{{ c }}</code></li>
      </ul>
      <div class="actions">
        <button class="btn" type="button" @click="download">{{ t('mfa.download') }}</button>
        <button class="btn" type="button" @click="copy">{{ t('mfa.copy') }}</button>
      </div>
      <label class="check">
        <input v-model="saved" type="checkbox" />
        {{ t('mfa.saved') }}
      </label>
      <button class="btn btn-primary" type="button" :disabled="!saved" @click="emit('done')">{{ t('mfa.finish') }}</button>
    </div>
  </div>
</template>

<style scoped>
.steps {
  margin: 0 0 1rem;
  padding-left: 1.25rem;
}

.qr {
  margin: 0 0 1rem;
}

.qr img {
  display: block;
  width: 200px;
  height: 200px;
  image-rendering: pixelated;
}

.secret code,
.codes code {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: var(--font-base);
  letter-spacing: 0.05em;
  user-select: all;
}

.codes {
  display: grid;
  grid-template-columns: repeat(2, max-content);
  gap: 0.35rem 2rem;
  margin: 0 0 1rem;
  padding: 0;
  list-style: none;
}

.actions {
  display: flex;
  gap: 0.5rem;
  flex-wrap: wrap;
  margin: 0 0 1rem;
}

.check {
  display: flex;
  gap: 0.5rem;
  align-items: center;
  margin: 0 0 1rem;
}
</style>
