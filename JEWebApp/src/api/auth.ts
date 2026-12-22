/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { API } from './http'

/** Answer of /auth/login, /auth/login/mfa and /auth/refresh (JsonLoginResult on the server). */
export interface LoginResult {
  status: 'SUCCESS' | 'MFA_REQUIRED' | 'MFA_ENROLLMENT_REQUIRED' | 'FAILURE'
  accessToken?: string
  refreshToken?: string
  mfaToken?: string
  expiresIn?: number
  userId?: number
  userName?: string
  mustChangePassword?: boolean
  message?: string
}

/** Thrown for answers that are not a login result (rate limit, server not ready, ...). */
export class AuthError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message)
  }
}

async function postJson(path: string, body: unknown, token?: string | null): Promise<{ status: number; json: any; text: string }> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json', Accept: 'application/json' }
  if (token) headers.Authorization = `Bearer ${token}`
  const response = await fetch(API + path, {
    method: 'POST',
    headers,
    body: JSON.stringify(body),
    credentials: 'omit',
    cache: 'no-store',
  })
  const text = await response.text()
  let json: any = null
  try {
    json = text ? JSON.parse(text) : null
  } catch {
    json = null
  }
  return { status: response.status, json, text }
}

/** Login answers come as JSON also for a failed login (401); anything else is an error. */
async function loginCall(path: string, body: unknown): Promise<LoginResult> {
  const { status, json, text } = await postJson(path, body)
  if (json && typeof json.status === 'string') return json as LoginResult
  throw new AuthError(status, text || `HTTP ${status}`)
}

export function login(username: string, password: string, remember: boolean): Promise<LoginResult> {
  return loginCall('/auth/login', { username, password, remember })
}

export function loginMfa(mfaToken: string, code: string, remember: boolean): Promise<LoginResult> {
  return loginCall('/auth/login/mfa', { mfaToken, code, remember })
}

export function refresh(refreshToken: string): Promise<LoginResult> {
  return loginCall('/auth/refresh', { refreshToken })
}

export async function logout(accessToken: string | null, refreshToken: string | null): Promise<void> {
  try {
    await postJson('/auth/logout', refreshToken ? { refreshToken } : {}, accessToken)
  } catch {
    /* the local session is cleared anyway */
  }
}

/** Step 1 of "forgot password": the server mails a code if the account exists (same answer otherwise). */
export async function requestPasswordReset(login: string): Promise<void> {
  const { status, text } = await postJson('/auth/password/forgot', { login })
  if (status !== 200) throw new AuthError(status, text)
}

/** Step 2: set the new password with the mailed code. */
export async function resetPassword(login: string, code: string, newPassword: string): Promise<void> {
  const { status, text } = await postJson('/auth/password/reset', { login, code, newPassword })
  if (status !== 200) throw new AuthError(status, text)
}

/**
 * Change the own password (needs a valid access token). On success the server issues new tokens, on a wrong current
 * password it answers with status FAILURE.
 */
export async function changePassword(accessToken: string, oldPassword: string, newPassword: string, remember: boolean): Promise<LoginResult> {
  const { status, json, text } = await postJson('/auth/password', { oldPassword, newPassword, remember }, accessToken)
  if (json && typeof json.status === 'string') return json as LoginResult
  throw new AuthError(status, text || `HTTP ${status}`)
}

/** Answer of GET /auth/mfa and POST /auth/mfa/totp/setup (JsonMfaStatus on the server). */
export interface MfaStatus {
  enabled?: boolean
  /** 2FA is required for this account: it cannot be switched off */
  required?: boolean
  recoveryCodesLeft?: number
  /** setup only: the secret for manual entry (Base32) */
  secret?: string
  otpAuthUri?: string
  /** setup only: the otpauth URI as QR code, drawn by the server */
  qrSvg?: string
}

/** Answer of the confirmation: new tokens (all other sessions were signed out) and the recovery codes. */
export interface MfaConfirmResult extends LoginResult {
  recoveryCodes?: string[]
}

/**
 * Starts the setup: in the account with the access token and the password, during the login with the mfaToken of
 * the first login step. A wrong password gives status FAILURE.
 */
export async function setupTotp(auth: { accessToken?: string | null; mfaToken?: string | null; password?: string }): Promise<MfaStatus & { status?: string }> {
  const body = auth.mfaToken ? { mfaToken: auth.mfaToken } : { password: auth.password ?? '' }
  const { status, json, text } = await postJson('/auth/mfa/totp/setup', body, auth.mfaToken ? null : auth.accessToken)
  if (status === 200 && json) return json
  if (json && typeof json.status === 'string') return json
  throw new AuthError(status, text || `HTTP ${status}`)
}

/** Confirms the setup with a code of the authenticator app; a wrong code gives status FAILURE. */
export async function confirmTotp(
  auth: { accessToken?: string | null; mfaToken?: string | null },
  code: string,
  remember: boolean,
): Promise<MfaConfirmResult> {
  const body: Record<string, unknown> = { code, remember }
  if (auth.mfaToken) body.mfaToken = auth.mfaToken
  const { status, json, text } = await postJson('/auth/mfa/totp/confirm', body, auth.mfaToken ? null : auth.accessToken)
  if (json && typeof json.status === 'string') return json as MfaConfirmResult
  throw new AuthError(status, text || `HTTP ${status}`)
}

/** Switches 2FA off; false for a wrong password or code. */
export async function disableMfa(accessToken: string, password: string, code: string): Promise<boolean> {
  const { status, json, text } = await postJson('/auth/mfa/disable', { password, code }, accessToken)
  if (status === 204) return true
  if (json && typeof json.status === 'string') return false
  throw new AuthError(status, text || `HTTP ${status}`)
}
