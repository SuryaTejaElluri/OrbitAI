import { ArrowUp, History, SquarePen, Trash2 } from 'lucide-react'
import { useCallback, useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ApiError, api } from '../api/client'
import type { Action, Conversation, Message, PendingApproval } from '../api/types'
import { ConfirmDialog } from '../components/ConfirmDialog'
import { Chip, ErrorBanner, Orb, Spinner } from '../components/ui'
import { statusTone } from './Workspace'
import { Markdown } from '../lib/markdown'
import { relativeTime } from '../lib/time'

const SUGGESTIONS = ['Plan my day', 'Remember that I need to finish my AI project tomorrow', 'Explain how you work', 'Help me focus for an hour']
const MAX_LENGTH = 8000

const message = (e: unknown) => (e instanceof ApiError ? e.message : 'Something went wrong. Please try again.')

export function AssistantPage() {
  const { id } = useParams()
  const navigate = useNavigate()
  const [conversations, setConversations] = useState<Conversation[] | null>(null)
  const [historyError, setHistoryError] = useState<string | null>(null)
  const [pendingDelete, setPendingDelete] = useState<Conversation | null>(null)
  const [showHistory, setShowHistory] = useState(false) // narrow screens: history replaces the chat

  useEffect(() => setShowHistory(false), [id])

  const loadConversations = useCallback(async () => {
    try {
      setConversations((await api.conversations()).items)
      setHistoryError(null)
    } catch (e) {
      setHistoryError(message(e))
    }
  }, [])

  useEffect(() => {
    void loadConversations()
  }, [loadConversations])

  async function confirmDelete() {
    const target = pendingDelete
    setPendingDelete(null)
    if (!target) return
    try {
      await api.deleteConversation(target.id)
      setConversations((list) => list?.filter((c) => c.id !== target.id) ?? null)
      if (target.id === id) navigate('/assistant', { replace: true })
    } catch (e) {
      setHistoryError(message(e))
    }
  }

  return (
    <div className={`assistant${showHistory ? ' show-history' : ''}`}>
      <aside className="history" aria-label="Conversation history">
        <div className="history-head">
          <span className="label" style={{ margin: 0 }}>
            Conversations
          </span>
          <Link to="/assistant" className="icon-btn" aria-label="New conversation" title="New conversation">
            <SquarePen size={18} />
          </Link>
        </div>
        {historyError && (
          <div style={{ padding: '0 8px 8px' }}>
            <ErrorBanner message={historyError} action="Retry" onAction={() => void loadConversations()} />
          </div>
        )}
        {conversations === null ? (
          <div style={{ padding: 16 }}>
            <Spinner />
          </div>
        ) : conversations.length === 0 ? (
          <p className="caption" style={{ padding: '0 16px' }}>
            No conversations yet.
          </p>
        ) : (
          <ul className="history-list">
            {conversations.map((c) => (
              <li key={c.id} className={`history-item${c.id === id ? ' active' : ''}`}>
                <Link to={`/assistant/${c.id}`} aria-current={c.id === id ? 'page' : undefined}>
                  <span className="truncate" style={{ display: 'block', fontSize: 14 }}>
                    {c.title}
                  </span>
                  <span className="caption">{relativeTime(c.updated_at)}</span>
                </Link>
                <button className="icon-btn" aria-label={`Delete "${c.title}"`} onClick={() => setPendingDelete(c)}>
                  <Trash2 size={16} />
                </button>
              </li>
            ))}
          </ul>
        )}
      </aside>

      <Chat
        conversationId={id ?? null}
        onCreated={(newId) => {
          navigate(`/assistant/${newId}`, { replace: true })
          void loadConversations()
        }}
        onActivity={() => void loadConversations()}
        onShowHistory={() => setShowHistory(true)}
      />

      <ConfirmDialog
        open={pendingDelete !== null}
        title="Delete conversation?"
        body={`"${pendingDelete?.title ?? ''}" and its messages will be permanently deleted.`}
        confirmLabel="Delete"
        danger
        onConfirm={() => void confirmDelete()}
        onCancel={() => setPendingDelete(null)}
      />
    </div>
  )
}

interface ChatState {
  conversationId: string | null
  title: string | null
  messages: Message[]
  loading: boolean
  sending: boolean
  error: string | null
  actions: Action[]
  approvals: PendingApproval[]
  notice: string | null
}

const EMPTY: ChatState = { conversationId: null, title: null, messages: [], loading: false, sending: false, error: null, actions: [], approvals: [], notice: null }
const HIDDEN_TOOLS = new Set(['list_tasks', 'search_memories'])
const AGENT_NAMES: Record<string, string> = { memory: 'Memory', task: 'Tasks', research: 'Research', workflow: 'Workflow' }

export function Chat({
  conversationId,
  onCreated,
  onActivity,
  onShowHistory,
}: {
  conversationId: string | null
  onCreated: (id: string) => void
  onActivity: () => void
  onShowHistory?: () => void
}) {
  const [state, setState] = useState<ChatState>(EMPTY)
  const [input, setInput] = useState('')
  const currentId = useRef<string | null>(null)
  const scroller = useRef<HTMLDivElement>(null)
  const textarea = useRef<HTMLTextAreaElement>(null)
  const localIds = useRef(0)

  // Load when the URL points at a different conversation than the one on screen.
  useEffect(() => {
    if (conversationId === currentId.current) return
    currentId.current = conversationId
    if (conversationId === null) {
      setState(EMPTY)
      return
    }
    let cancelled = false
    setState({ ...EMPTY, conversationId, loading: true })
    api
      .conversation(conversationId)
      .then((detail) => {
        if (!cancelled) setState({ ...EMPTY, conversationId, title: detail.title, messages: detail.messages })
      })
      .catch((e) => {
        if (!cancelled) setState({ ...EMPTY, conversationId, error: message(e) })
      })
    return () => {
      cancelled = true
    }
  }, [conversationId])

  useEffect(() => {
    scroller.current?.scrollTo({ top: scroller.current.scrollHeight, behavior: 'smooth' })
  }, [state.messages.length, state.sending])

  useEffect(() => {
    const el = textarea.current
    if (!el) return
    el.style.height = 'auto'
    el.style.height = `${Math.min(el.scrollHeight, 200)}px`
  }, [input])

  async function send(raw: string) {
    const text = raw.trim()
    if (!text || state.sending || state.loading) return
    const pending: Message = { id: `local-${localIds.current++}`, role: 'user', content: text, channel: 'text', created_at: new Date().toISOString() }
    const startedIn = state.conversationId
    setInput('')
    setState((s) => ({ ...s, messages: [...s.messages, pending], sending: true, error: null }))
    try {
      const reply = await api.chat(text, startedIn)
      currentId.current = reply.conversation_id
      setState((s) => ({
        ...s,
        conversationId: reply.conversation_id,
        title: s.title ?? text.slice(0, 60),
        messages: [...s.messages.filter((m) => m.id !== pending.id), reply.user_message, reply.assistant_message],
        sending: false,
        actions: reply.actions ?? [],
        approvals: [...s.approvals, ...(reply.pending_approvals ?? [])],
        notice: null,
      }))
      if (startedIn === null) onCreated(reply.conversation_id)
      else onActivity()
    } catch (e) {
      // Nothing was stored: drop the optimistic message and give the text back for a retry.
      setState((s) => ({ ...s, messages: s.messages.filter((m) => m.id !== pending.id), sending: false, error: message(e) }))
      setInput((current) => current || text)
    }
  }

  async function decide(a: PendingApproval, ok: boolean) {
    try {
      const result = ok ? await api.approve(a.id) : await api.reject(a.id)
      setState((s) => ({
        ...s,
        approvals: s.approvals.filter((x) => x.id !== a.id),
        notice: ok ? `Done: ${result.result_summary ?? a.summary}` : `Cancelled: ${a.summary}`,
      }))
    } catch (e) {
      setState((s) => ({ ...s, approvals: s.approvals.filter((x) => x.id !== a.id), error: message(e) }))
    }
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    void send(input)
  }

  function onKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault()
      void send(input)
    }
  }

  const canSend = input.trim().length > 0 && !state.sending && !state.loading
  const empty = state.messages.length === 0 && !state.sending

  return (
    <section className="chat" aria-label="Chat">
      <header className="chat-head">
        <button type="button" className="icon-btn history-toggle" aria-label="Conversation history" title="Conversation history" onClick={onShowHistory}>
          <History size={18} />
        </button>
        <h1 className="truncate">{state.title ?? 'New conversation'}</h1>
        <Link to="/assistant" className="icon-btn" aria-label="New conversation" title="New conversation">
          <SquarePen size={18} />
        </Link>
      </header>

      <div className="messages" ref={scroller} aria-live="polite">
        {state.loading ? (
          <div className="empty-chat">
            <Spinner />
          </div>
        ) : empty ? (
          <div className="empty-chat">
            <Orb size={88} />
            <h2 className="headline" style={{ fontSize: 22, marginTop: 8 }}>
              How can I help?
            </h2>
            <p className="body-2">Ask anything, or start with one of these.</p>
            <div className="suggestions">
              {SUGGESTIONS.map((s) => (
                <button key={s} type="button" className="suggestion" onClick={() => void send(s)}>
                  {s}
                </button>
              ))}
            </div>
          </div>
        ) : (
          <div className="messages-inner">
            {state.messages.map((m) =>
              m.role === 'user' ? (
                <div key={m.id} className="msg-user">
                  {m.content}
                </div>
              ) : (
                <div key={m.id} className="msg-ai">
                  <Orb size={28} />
                  <Markdown text={m.content} />
                </div>
              ),
            )}
            {!state.sending && state.actions.filter((a) => !HIDDEN_TOOLS.has(a.tool)).length > 0 && (
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, paddingLeft: 40 }} aria-label="What OrbitAI did">
                {state.actions
                  .filter((a) => !HIDDEN_TOOLS.has(a.tool))
                  .map((a, i) => (
                    <Chip key={i} tone={statusTone(a.status)} wrap>
                      {AGENT_NAMES[a.agent] ?? a.agent}: {a.summary || a.tool}
                    </Chip>
                  ))}
              </div>
            )}
            {state.sending && (
              <div className="thinking" role="status">
                <Orb size={28} active />
                Thinking…
              </div>
            )}
          </div>
        )}
      </div>

      {state.error && (
        <div style={{ padding: '0 16px', maxWidth: 792, width: '100%', margin: '0 auto' }}>
          <ErrorBanner message={state.error} action="Dismiss" onAction={() => setState((s) => ({ ...s, error: null }))} />
        </div>
      )}

      {(state.approvals.length > 0 || state.notice) && (
        <div style={{ padding: '0 16px', maxWidth: 792, width: '100%', margin: '0 auto', display: 'grid', gap: 8 }}>
          {state.notice && (
            <p className="caption" role="status" style={{ color: 'var(--cyan-400)' }}>
              {state.notice}
            </p>
          )}
          {state.approvals.map((a) => (
            <div key={a.id} className="card" style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
              <div style={{ flex: 1, minWidth: 200 }}>
                <div className="caption" style={{ color: 'var(--violet-400)' }}>
                  OrbitAI needs your OK
                </div>
                <div>{a.summary}</div>
              </div>
              <button className="btn btn-danger" onClick={() => void decide(a, true)}>
                Approve
              </button>
              <button className="btn btn-ghost" onClick={() => void decide(a, false)}>
                Reject
              </button>
            </div>
          ))}
        </div>
      )}

      <div className="composer">
        <form onSubmit={onSubmit}>
          <label htmlFor="composer" className="sr-only">
            Message OrbitAI
          </label>
          <textarea
            id="composer"
            ref={textarea}
            rows={1}
            placeholder="Message OrbitAI"
            value={input}
            maxLength={MAX_LENGTH}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={onKeyDown}
          />
          <button type="submit" className="send" disabled={!canSend} aria-label="Send message">
            {state.sending ? <Spinner label="Sending" /> : <ArrowUp size={20} />}
          </button>
        </form>
        <p className="composer-hint">Enter to send · Shift + Enter for a new line</p>
      </div>
    </section>
  )
}
