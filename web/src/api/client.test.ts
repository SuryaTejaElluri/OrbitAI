import { describe, expect, it, vi } from 'vitest'
import { json, fakeServer } from '../test/fakeServer'
import { ApiError, api, hasSession, onSessionChange, refreshSession } from './client'

const tokens = (access: string) => ({ access_token: access, refresh_token: null, token_type: 'bearer', expires_in: 900 })
const me = { id: 'u1', email: 'ada@example.com', display_name: 'Ada', created_at: '2026-12-18T10:00:00Z' }

describe('api client', () => {
  it('signs in, keeps the access token in memory and marks every request as the web client', async () => {
    const server = fakeServer({ 'POST auth/login': () => json(200, tokens('a1')), 'GET auth/me': () => json(200, me) })

    await api.signIn(' ada@example.com ', 'pw')
    expect(hasSession()).toBe(true)
    await api.me()

    const login = server.calls[0]
    expect(login.headers['X-Orbit-Client']).toBe('web')
    expect(login.headers['Authorization']).toBeUndefined()
    expect((login.body as { email: string }).email).toBe('ada@example.com')
    expect(server.calls[1].headers['Authorization']).toBe('Bearer a1')
    // No token is persisted where scripts could read it: only the (non-secret) browser id.
    // No token is persisted where scripts could read it (only the non-secret browser id is stored).
    const keys = Object.keys(localStorage)
    expect(keys.filter((k) => /token|session|auth/i.test(k))).toEqual([])
    expect(keys.map((k) => localStorage.getItem(k))).not.toContain('a1')
  })

  it('refreshes once on 401 and retries with the new token', async () => {
    const server = fakeServer({
      'POST auth/login': () => json(200, tokens('old')),
      'GET auth/me': [() => json(401, { error: { code: 'token_expired', message: 'expired' } }), () => json(200, me)],
      'POST auth/refresh': () => json(200, tokens('new')),
    })
    await api.signIn('ada@example.com', 'pw')

    await expect(api.me()).resolves.toEqual(me)
    expect(server.calls.map((c) => c.key)).toEqual(['POST auth/login', 'GET auth/me', 'POST auth/refresh', 'GET auth/me'])
    expect(server.calls[3].headers['Authorization']).toBe('Bearer new')
  })

  it('shares one refresh between parallel requests', async () => {
    const server = fakeServer({
      'POST auth/login': () => json(200, tokens('old')),
      'GET conversations': [
        () => json(401, {}),
        () => json(401, {}),
        () => json(200, { items: [], total: 0 }),
      ],
      'POST auth/refresh': () => json(200, tokens('new')),
    })
    await api.signIn('ada@example.com', 'pw')

    await Promise.all([api.conversations(), api.conversations()])
    expect(server.calls.filter((c) => c.key === 'POST auth/refresh')).toHaveLength(1)
  })

  it('retries the refresh once when another tab refreshed at the same moment (409)', async () => {
    vi.useFakeTimers()
    const server = fakeServer({
      'POST auth/refresh': [() => json(409, { error: { code: 'refresh_conflict', message: 'retry' } }), () => json(200, tokens('t'))],
    })
    const result = refreshSession()
    await vi.runAllTimersAsync()
    await expect(result).resolves.toBe(true)
    expect(server.calls.filter((c) => c.key === 'POST auth/refresh')).toHaveLength(2)
    vi.useRealTimers()
  })

  it('ends the session when the refresh cookie is rejected', async () => {
    fakeServer({
      'POST auth/login': () => json(200, tokens('old')),
      'GET auth/me': () => json(401, { error: { code: 'token_expired', message: 'expired' } }),
      'POST auth/refresh': () => json(401, { error: { code: 'invalid_token', message: 'nope' } }),
    })
    const listener = vi.fn()
    onSessionChange(listener)
    await api.signIn('ada@example.com', 'pw')

    await expect(api.me()).rejects.toMatchObject({ status: 401 })
    expect(hasSession()).toBe(false)
    expect(listener).toHaveBeenLastCalledWith(false)
  })

  it('keeps the session on network errors during refresh', async () => {
    fakeServer({ 'POST auth/login': () => json(200, tokens('a')) })
    await api.signIn('ada@example.com', 'pw')
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))

    await expect(refreshSession()).rejects.toMatchObject({ code: 'network' })
    expect(hasSession()).toBe(true)
  })

  it('turns server errors into readable ApiErrors', async () => {
    fakeServer({ 'POST auth/login': () => json(401, { error: { code: 'invalid_credentials', message: 'Email or password is incorrect.' } }) })
    const error = await api.signIn('a@b.co', 'x').catch((e) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect(error.message).toBe('Email or password is incorrect.')

    fakeServer({ 'GET health': () => new Response('oops', { status: 502 }) })
    await expect(api.health()).rejects.toMatchObject({ code: 'server_error' })
  })

  it('sign-out always clears the local session, even if the server call fails', async () => {
    fakeServer({ 'POST auth/login': () => json(200, tokens('a')), 'POST auth/logout': () => json(500, {}) })
    await api.signIn('ada@example.com', 'pw')
    await api.signOut().catch(() => {})
    expect(hasSession()).toBe(false)
  })
})
