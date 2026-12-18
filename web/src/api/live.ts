/**
 * Live sync: a WebSocket that tells this dashboard when something changed on another device (a task
 * added by voice on the phone, a memory saved...). Events are hints; pages refetch what they show.
 * The access token goes in the first message, never in the URL.
 */
import { API_BASE, currentAccessToken, installationId, refreshSession } from './client'

type Listener = (topics: Set<string>) => void

const listeners = new Set<Listener>()
let socket: WebSocket | null = null
let wanted = false
let retryMs = 2000
let retryTimer: ReturnType<typeof setTimeout> | undefined

/** Subscribe to change hints; returns an unsubscribe function. */
export function onLiveChange(listener: Listener): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

function connect() {
  const token = currentAccessToken()
  if (!token || typeof WebSocket === 'undefined') return
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws'
  const ws = new WebSocket(`${scheme}://${location.host}${API_BASE}/events`)
  socket = ws
  ws.onopen = () => ws.send(JSON.stringify({ type: 'auth', token, platform: 'web', installation_id: installationId() }))
  ws.onmessage = (event) => {
    let data: { type?: string; topics?: string[]; source?: string | null }
    try {
      data = JSON.parse(String(event.data))
    } catch {
      return
    }
    if (data.type === 'ready') retryMs = 2000
    if (data.type === 'changed' && data.topics && data.source !== installationId()) {
      const topics = new Set(data.topics)
      listeners.forEach((l) => l(topics))
    }
  }
  ws.onclose = (event) => {
    if (socket !== ws) return
    socket = null
    if (!wanted) return
    retryTimer = setTimeout(async () => {
      // 4401: the access token expired while connected; get a fresh one first.
      if (event.code === 4401) await refreshSession().catch(() => false)
      if (wanted && !socket) connect()
    }, retryMs)
    retryMs = Math.min(retryMs * 2, 60_000)
  }
}

export function startLive() {
  wanted = true
  if (!socket) connect()
}

export function stopLive() {
  wanted = false
  clearTimeout(retryTimer)
  socket?.close()
  socket = null
}
