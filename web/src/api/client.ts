import type {
  AgentRun,
  ApprovalItem,
  ChatResponse,
  Conversation,
  ConversationDetail,
  ConversationList,
  Device,
  DocumentInfo,
  Health,
  Memory,
  MemoryList,
  Passage,
  Suggestion,
  Task,
  TokenPair,
  User,
} from './types'

/**
 * Browser session model
 * - The access token lives only in this module's memory (never in localStorage).
 * - The refresh token is an httpOnly, SameSite=Strict cookie scoped to /api/v1/auth: page scripts
 *   can't read it. Every request carries X-Orbit-Client: web, which the server requires before it
 *   will use that cookie (a cross-site page cannot add custom headers).
 * - On a 401, one shared refresh is attempted, then the request is retried once.
 */

export const API_BASE = '/api/v1'
const CLIENT_HEADERS: Record<string, string> = {
  'X-Orbit-Client': 'web',
  // So "remind me tomorrow at 5" means 5 pm where the user is.
  'X-Orbit-Timezone': Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC',
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string

  constructor(status: number, code: string, message: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

const NETWORK_MESSAGE = "Can't reach the OrbitAI server. Check your connection and try again."

let accessToken: string | null = null
let refreshInFlight: Promise<boolean> | null = null
const sessionListeners = new Set<(signedIn: boolean) => void>()

/** Notified when the session starts or ends (including when a refresh is rejected). */
export function onSessionChange(listener: (signedIn: boolean) => void): () => void {
  sessionListeners.add(listener)
  return () => sessionListeners.delete(listener)
}

function setAccessToken(token: string | null) {
  const changed = (token === null) !== (accessToken === null)
  accessToken = token
  if (changed) sessionListeners.forEach((l) => l(token !== null))
}

export function hasSession(): boolean {
  return accessToken !== null
}

/** For the live-sync socket, which sends the token in its first message (never in the URL). */
export function currentAccessToken(): string | null {
  return accessToken
}

/** A random id for this browser (not secret): lets live-sync hints about our own changes be skipped. */
export function installationId(): string {
  const key = 'orbit.installation'
  let id = localStorage.getItem(key)
  if (!id) {
    id = 'web' + Array.from(crypto.getRandomValues(new Uint8Array(12)), (b) => b.toString(16).padStart(2, '0')).join('')
    localStorage.setItem(key, id)
  }
  return id
}

async function send(path: string, init: RequestInit, withAuth: boolean): Promise<Response> {
  const headers: Record<string, string> = { ...CLIENT_HEADERS, 'X-Orbit-Installation': installationId() }
  if (init.body !== undefined && !(init.body instanceof FormData)) headers['Content-Type'] = 'application/json'
  if (withAuth && accessToken) headers['Authorization'] = `Bearer ${accessToken}`
  try {
    return await fetch(`${API_BASE}/${path}`, { ...init, headers, credentials: 'same-origin' })
  } catch {
    throw new ApiError(0, 'network', NETWORK_MESSAGE)
  }
}

async function toError(response: Response): Promise<ApiError> {
  try {
    const body = await response.json()
    if (body?.error?.message) return new ApiError(response.status, body.error.code ?? 'error', body.error.message)
  } catch {
    /* not JSON */
  }
  if (response.status >= 500) return new ApiError(response.status, 'server_error', 'The server had a problem. Please try again.')
  return new ApiError(response.status, `http_${response.status}`, `Request failed (${response.status}).`)
}

/**
 * Exchange the refresh cookie for a new access token. Concurrent callers share one request.
 * Returns false (and ends the session) when the server rejects the cookie; network errors throw
 * so a flaky connection doesn't sign the user out.
 */
export function refreshSession(): Promise<boolean> {
  refreshInFlight ??= (async () => {
    try {
      let response = await send('auth/refresh', { method: 'POST' }, false)
      if (response.status === 409) {
        // Another tab refreshed at the same moment; the browser now holds the new cookie.
        await new Promise((resolve) => setTimeout(resolve, 300))
        response = await send('auth/refresh', { method: 'POST' }, false)
      }
      if (response.ok) {
        setAccessToken(((await response.json()) as TokenPair).access_token)
        return true
      }
      if (response.status === 401 || response.status === 422) {
        setAccessToken(null)
        return false
      }
      throw await toError(response)
    } finally {
      refreshInFlight = null
    }
  })()
  return refreshInFlight
}

async function request<T>(path: string, init: RequestInit = {}, withAuth = true): Promise<T> {
  let response = await send(path, init, withAuth)
  if (response.status === 401 && withAuth && accessToken !== null) {
    if (await refreshSession()) response = await send(path, init, withAuth)
  }
  if (!response.ok) throw await toError(response)
  if (response.status === 204) return undefined as T
  return (await response.json()) as T
}

const post = (body?: unknown): RequestInit => ({ method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) })

export const api = {
  health: () => request<Health>('health', {}, false),

  async signIn(email: string, password: string): Promise<void> {
    const tokens = await request<TokenPair>('auth/login', post({ email: email.trim(), password, device_name: deviceName() }), false)
    setAccessToken(tokens.access_token)
  },

  async register(email: string, password: string, displayName?: string): Promise<void> {
    const name = displayName?.trim() || undefined
    const tokens = await request<TokenPair>(
      'auth/register',
      post({ email: email.trim(), password, display_name: name, device_name: deviceName() }),
      false,
    )
    setAccessToken(tokens.access_token)
  },

  /** Revokes the refresh cookie on the server (best effort) and always ends the local session. */
  async signOut(): Promise<void> {
    try {
      await request<void>('auth/logout', post(), false)
    } finally {
      setAccessToken(null)
    }
  },

  me: () => request<User>('auth/me'),

  chat: (message: string, conversationId: string | null) =>
    request<ChatResponse>('chat', post({ message, conversation_id: conversationId ?? undefined, channel: 'text' })),

  conversations: () => request<ConversationList>('conversations?limit=50'),

  conversation: (id: string) => request<ConversationDetail>(`conversations/${encodeURIComponent(id)}`),

  renameConversation: (id: string, title: string) =>
    request<Conversation>(`conversations/${encodeURIComponent(id)}`, { method: 'PATCH', body: JSON.stringify({ title }) }),

  deleteConversation: (id: string) => request<void>(`conversations/${encodeURIComponent(id)}`, { method: 'DELETE' }),

  // ---- Phase 3: memory & documents ----
  memories: (query?: string) => request<MemoryList>(`memories?limit=100${query ? `&query=${encodeURIComponent(query)}` : ''}`),
  addMemory: (content: string) => request<Memory>('memories', post({ content })),
  patchMemory: (id: string, body: Partial<Pick<Memory, 'content' | 'pinned'>>) =>
    request<Memory>(`memories/${encodeURIComponent(id)}`, { method: 'PATCH', body: JSON.stringify(body) }),
  deleteMemory: (id: string) => request<void>(`memories/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  suggestions: () => request<Suggestion[]>('memories/suggestions'),
  acceptSuggestion: (id: string) => request<Memory>(`memories/suggestions/${encodeURIComponent(id)}/accept`, post()),
  rejectSuggestion: (id: string) => request<void>(`memories/suggestions/${encodeURIComponent(id)}/reject`, post()),
  documents: () => request<DocumentInfo[]>('documents'),
  uploadDocument: (file: File) => {
    const form = new FormData()
    form.append('file', file)
    return request<DocumentInfo>('documents', { method: 'POST', body: form })
  },
  deleteDocument: (id: string) => request<void>(`documents/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  searchDocuments: (query: string) => request<Passage[]>('documents/search', post({ query })),
  exportData: () => request<unknown>('privacy/export'),
  deleteAccount: async (password: string) => {
    await request<void>('account/delete', post({ password, confirm: true }))
    setAccessToken(null)
  },

  // ---- Phase 4: tasks & agents ----
  tasks: (status: 'todo' | 'done' | 'all' = 'todo') => request<Task[]>(`tasks?status=${status}`),
  addTask: (title: string, due_at?: string) => request<Task>('tasks', post({ title, due_at, remind_at: due_at })),
  patchTask: (id: string, body: Partial<Pick<Task, 'status' | 'title' | 'priority'>>) =>
    request<Task>(`tasks/${encodeURIComponent(id)}`, { method: 'PATCH', body: JSON.stringify(body) }),
  deleteTask: (id: string) => request<void>(`tasks/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  agentRuns: () => request<AgentRun[]>('agent-runs?limit=30'),
  approvals: () => request<ApprovalItem[]>('approvals?status=pending'),
  approve: (id: string) => request<ApprovalItem>(`approvals/${encodeURIComponent(id)}/approve`, post()),
  reject: (id: string) => request<ApprovalItem>(`approvals/${encodeURIComponent(id)}/reject`, post()),

  // ---- Phase 5: devices ----
  devices: () => request<Device[]>('devices'),
  deleteDevice: (id: string) => request<void>(`devices/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  registerThisBrowser: () =>
    request<Device>('devices', post({ installation_id: installationId(), name: deviceName(), platform: 'web' })),
}

function deviceName(): string {
  const ua = navigator.userAgent
  const browser = /Edg\//.test(ua) ? 'Edge' : /Chrome\//.test(ua) ? 'Chrome' : /Firefox\//.test(ua) ? 'Firefox' : /Safari\//.test(ua) ? 'Safari' : 'Browser'
  const os = /Windows/.test(ua) ? 'Windows' : /Mac OS/.test(ua) ? 'macOS' : /Android/.test(ua) ? 'Android' : /Linux/.test(ua) ? 'Linux' : ''
  return `Web: ${browser}${os ? ` on ${os}` : ''}`.slice(0, 100)
}

/** Test helper: reset module state between tests. */
export function __resetForTests() {
  accessToken = null
  refreshInFlight = null
  sessionListeners.clear()
}
