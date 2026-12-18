import { vi } from 'vitest'

type Handler = (init: RequestInit & { headers: Record<string, string> }) => Response | Promise<Response>

export const json = (status: number, body: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

/**
 * Minimal fetch fake: route handlers are keyed by "METHOD path" (path relative to /api/v1/)
 * and can be queued (each call consumes the next one; the last one repeats).
 */
export function fakeServer(routes: Record<string, Handler | Handler[]>) {
  const calls: { key: string; headers: Record<string, string>; body: unknown }[] = []
  const fetchMock = vi.fn(async (url: string, init: RequestInit = {}) => {
    const path = url.replace(/^\/api\/v1\//, '').split('?')[0]
    const key = `${init.method ?? 'GET'} ${path}`
    const headers = (init.headers ?? {}) as Record<string, string>
    calls.push({ key, headers, body: init.body ? JSON.parse(String(init.body)) : undefined })
    const entry = routes[key]
    if (!entry) return json(404, { error: { code: 'not_found', message: `No fake for ${key}` } })
    const handler = Array.isArray(entry) ? (entry.length > 1 ? entry.shift()! : entry[0]) : entry
    return handler({ ...init, headers })
  })
  vi.stubGlobal('fetch', fetchMock)
  return { calls, fetchMock }
}
