/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { afterEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { HttpClient } from '../src/api/http'
import { notices, dismissNotice } from '../src/notices'
import NoticeHost from '../src/components/NoticeHost.vue'
import { i18n } from '../src/i18n'

/* dependent rows a write could not reset are told once, wherever the write came from; neutral data */
const response = (status: number, body: string) => ({ status, ok: status < 400, text: async () => body }) as unknown as Response
const client = (body: string) =>
  new HttpClient({ accessToken: () => 'tok', refresh: async () => false, onUnauthorized: () => {} }, vi.fn().mockResolvedValue(response(200, body)))

afterEach(() => {
  notices.value = []
})

describe('notice for dependent rows not recalculated', () => {
  it('appears for write answers with skipped rows, once', async () => {
    const answer = '{"timestamp":"2026-11-05T00:00:00+01:00","dependents":{"rows":2,"skipped":1}}'
    await client(answer).post('/web/rows/20/values', {})
    await client(answer).post('/web/rows/20/values', {})
    expect(notices.value).toHaveLength(1)
    expect(notices.value[0].params).toEqual({ n: 1 })

    i18n.global.locale.value = 'de'
    const w = mount(NoticeHost, { global: { plugins: [i18n] } })
    expect(w.find('[data-notice]').text()).toContain('1 abhängige Datenreihen wurden nicht neu berechnet')
    dismissNotice(notices.value[0].id)
    await w.vm.$nextTick()
    expect(w.find('[data-notice]').exists()).toBe(false)
    w.unmount()
  })

  it('stays away without skipped rows and for reads', async () => {
    await client('{"dependents":{"rows":3,"skipped":0}}').post('/web/rows/20/values', {})
    await client('{"dependents":{"rows":0,"skipped":2}}').get('/web/rows/20/entry')
    await client('').delete('/web/rows/20/values?timestamp=x')
    expect(notices.value).toHaveLength(0)
  })
})
