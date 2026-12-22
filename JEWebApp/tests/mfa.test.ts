/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '../src/i18n'
import { useAuthStore } from '../src/stores/auth'
import AccountMfaView from '../src/views/AccountMfaView.vue'

type Call = { path: string; body: any; auth: string | null }

/** fetch mock for the /auth calls: answers by path, records path, body and Authorization header */
function mockFetch(answers: Record<string, Array<{ status: number; json?: unknown }>>) {
  const calls: Call[] = []
  const fetchMock = vi.fn(async (url: string, init: RequestInit) => {
    const path = url.replace(/^.*\/v1/, '')
    const headers = (init.headers ?? {}) as Record<string, string>
    calls.push({ path, body: init.body ? JSON.parse(String(init.body)) : null, auth: headers.Authorization ?? null })
    const answer = answers[path]?.shift() ?? { status: 404 }
    const text = answer.json === undefined ? '' : JSON.stringify(answer.json)
    return { status: answer.status, text: async () => text } as Response
  })
  vi.stubGlobal('fetch', fetchMock)
  return calls
}

const SVG = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1 1"><path d="M0 0h1v1h-1z"/></svg>'
const SETUP = { enabled: false, required: false, secret: 'ABCDEFGHIJKLMNOP', otpAuthUri: 'otpauth://totp/x', qrSvg: SVG }
const TOKENS = { status: 'SUCCESS', accessToken: 'acc-2', refreshToken: null, userId: 7, userName: 'muster' }

async function loggedIn() {
  const auth = useAuthStore()
  mockFetch({ '/auth/login': [{ status: 200, json: { status: 'SUCCESS', accessToken: 'acc-1', userId: 7, userName: 'muster' } }] })
  await auth.login('muster', 'pw', false)
  return auth
}

describe('two-factor login in the account', () => {
  beforeEach(() => {
    window.sessionStorage.clear()
    setActivePinia(createPinia())
    i18n.global.locale.value = 'de'
  })
  afterEach(() => vi.unstubAllGlobals())

  async function mountView(statuses: unknown[]) {
    const auth = await loggedIn()
    const get = vi.fn(async () => statuses.shift())
    Object.assign(auth.http, { get })
    const wrapper = mount(AccountMfaView, { global: { plugins: [i18n] } })
    await flushPromises()
    return { wrapper, get, auth }
  }

  it('sets up 2FA: password, QR code and key, code, recovery codes', async () => {
    const { wrapper, get, auth } = await mountView([{ enabled: false, required: false }, { enabled: true, required: false, recoveryCodesLeft: 10 }])
    expect(get).toHaveBeenCalledWith('/auth/mfa')
    expect(wrapper.find('[data-test="state"]').text()).toContain('Ausgeschaltet')

    const calls = mockFetch({
      '/auth/mfa/totp/setup': [{ status: 200, json: SETUP }],
      '/auth/mfa/totp/confirm': [{ status: 200, json: { ...TOKENS, recoveryCodes: ['aaaa-1111', 'bbbb-2222'] } }],
    })
    await wrapper.find('button.btn-primary').trigger('click')
    await wrapper.find('#mfa-password').setValue('geheim')
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(calls[0]).toEqual({ path: '/auth/mfa/totp/setup', body: { password: 'geheim' }, auth: 'Bearer acc-1' })
    expect(wrapper.find('.qr img').attributes('src')).toBe('data:image/svg+xml;base64,' + btoa(SVG))
    expect(wrapper.find('[data-test="secret"]').text()).toBe('ABCD EFGH IJKL MNOP')

    await wrapper.find('#mfa-code').setValue('123 456')
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(calls[1]).toEqual({ path: '/auth/mfa/totp/confirm', body: { code: '123456', remember: false }, auth: 'Bearer acc-1' })
    expect(wrapper.find('[data-test="codes"]').text()).toContain('aaaa-1111')
    // the confirmation signed out the other sessions: this tab continues with the new token
    expect(window.sessionStorage.getItem('jevis.accessToken')).toBe('acc-2')
    expect(auth.isLoggedIn).toBe(true)

    const finish = wrapper.findAll('button').find((b) => b.text() === 'Fertig')!
    expect(finish.attributes('disabled')).toBeDefined()
    await wrapper.find('.check input').setValue(true)
    await finish.trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="state"]').text()).toContain('Eingeschaltet')
    expect(wrapper.text()).toContain('Noch 10 unbenutzte Wiederherstellungscodes.')
  })

  it('a wrong password stops before the QR code', async () => {
    const { wrapper } = await mountView([{ enabled: false, required: false }])
    mockFetch({ '/auth/mfa/totp/setup': [{ status: 401, json: { status: 'FAILURE', message: 'The current password is not correct.' } }] })
    await wrapper.find('button.btn-primary').trigger('click')
    await wrapper.find('#mfa-password').setValue('falsch')
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(wrapper.find('.alert-error').text()).toBe('Das aktuelle Passwort ist nicht korrekt.')
    expect(wrapper.find('.qr').exists()).toBe(false)
  })

  it('a wrong code keeps the setup open', async () => {
    const { wrapper } = await mountView([{ enabled: false, required: false }])
    mockFetch({
      '/auth/mfa/totp/setup': [{ status: 200, json: SETUP }],
      '/auth/mfa/totp/confirm': [{ status: 401, json: { status: 'FAILURE' } }],
    })
    await wrapper.find('button.btn-primary').trigger('click')
    await wrapper.find('#mfa-password').setValue('geheim')
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    await wrapper.find('#mfa-code').setValue('000000')
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(wrapper.find('.alert-error').text()).toBe('Der Code ist nicht gültig.')
    expect(wrapper.find('#mfa-code').exists()).toBe(true)
  })

  it('switches 2FA off with password and code', async () => {
    const { wrapper } = await mountView([{ enabled: true, required: false, recoveryCodesLeft: 8 }, { enabled: false, required: false }])
    const calls = mockFetch({ '/auth/mfa/disable': [{ status: 204 }] })
    await wrapper.findAll('button').find((b) => b.text() === 'Ausschalten')!.trigger('click')
    await wrapper.find('#mfa-off-password').setValue('geheim')
    await wrapper.find('#mfa-off-code').setValue('654321')
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(calls[0]).toEqual({ path: '/auth/mfa/disable', body: { password: 'geheim', code: '654321' }, auth: 'Bearer acc-1' })
    expect(wrapper.find('[data-test="state"]').text()).toContain('Ausgeschaltet')
    expect(wrapper.text()).toContain('Die Zwei-Faktor-Anmeldung ist ausgeschaltet.')
  })

  it('required 2FA cannot be switched off', async () => {
    const { wrapper } = await mountView([{ enabled: true, required: true, recoveryCodesLeft: 10 }])
    expect(wrapper.find('[data-test="state"]').text()).toContain('vorgeschrieben')
    expect(wrapper.findAll('button').some((b) => b.text() === 'Ausschalten')).toBe(false)
  })
})

describe('two-factor setup during the login', () => {
  beforeEach(() => {
    window.sessionStorage.clear()
    setActivePinia(createPinia())
  })
  afterEach(() => vi.unstubAllGlobals())

  it('uses the token of the first login step and completes the login', async () => {
    const auth = useAuthStore()
    const calls = mockFetch({
      '/auth/login': [{ status: 200, json: { status: 'MFA_ENROLLMENT_REQUIRED', mfaToken: 'mfa-1', userId: 7, userName: 'muster' } }],
      '/auth/mfa/totp/setup': [{ status: 200, json: SETUP }],
      '/auth/mfa/totp/confirm': [{ status: 200, json: { ...TOKENS, recoveryCodes: ['aaaa-1111'] } }],
    })
    expect(await auth.login('muster', 'pw', false)).toEqual({ kind: 'mfaEnrollment' })
    expect(auth.isLoggedIn).toBe(false)
    expect((await auth.mfaSetup())?.secret).toBe('ABCDEFGHIJKLMNOP')
    expect(calls[1]).toEqual({ path: '/auth/mfa/totp/setup', body: { mfaToken: 'mfa-1' }, auth: null })
    expect(await auth.mfaConfirm('123456')).toEqual(['aaaa-1111'])
    expect(calls[2]).toEqual({ path: '/auth/mfa/totp/confirm', body: { code: '123456', remember: false, mfaToken: 'mfa-1' }, auth: null })
    expect(auth.isLoggedIn).toBe(true)
    expect(auth.user?.name).toBe('muster')
  })
})
