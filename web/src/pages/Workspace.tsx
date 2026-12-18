import { Bell, Check, FileText, Globe, Laptop, Phone, Pin, Smartphone, Trash2, Upload, Watch, X } from 'lucide-react'
import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react'
import { ApiError, api } from '../api/client'
import { onLiveChange } from '../api/live'
import type { AgentRun, ApprovalItem, Device, DocumentInfo, Memory, Passage, Suggestion, Task } from '../api/types'
import { ConfirmDialog } from '../components/ConfirmDialog'
import { Chip, ErrorBanner, Spinner, type Tone } from '../components/ui'
import { relativeTime } from '../lib/time'

const message = (e: unknown) => (e instanceof ApiError ? e.message : 'Something went wrong. Please try again.')

/** Load on mount (and on reload()), with an error message. */
function useLoad<T>(load: () => Promise<T>, deps: unknown[] = []) {
  const [data, setData] = useState<T | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [version, setVersion] = useState(0)
  useEffect(() => {
    let cancelled = false
    load()
      .then((d) => !cancelled && (setData(d), setError(null)))
      .catch((e) => !cancelled && setError(message(e)))
    return () => {
      cancelled = true
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [version, ...deps])
  return { data, error, setError, reload: useCallback(() => setVersion((v) => v + 1), []) }
}

/** Reload when another device changes one of these topics (live sync). */
function useLiveRefresh(topics: string, reload: () => void) {
  useEffect(() => onLiveChange((changed) => topics.split(',').some((t) => changed.has(t)) && reload()), [topics, reload])
}

function Page({ title, intro, children }: { title: string; intro?: string; children: React.ReactNode }) {
  return (
    <div className="page">
      <div className="page-inner" style={{ maxWidth: 820 }}>
        <div>
          <h1 className="headline">{title}</h1>
          {intro && <p className="body-2">{intro}</p>}
        </div>
        {children}
      </div>
    </div>
  )
}

export const statusTone = (status: string): Tone =>
  status === 'success' ? 'live' : status === 'awaiting_approval' || status === 'suggested' ? 'ready' : status === 'failed' || status === 'rejected' ? 'danger' : 'planned'

// ---- Memory ----------------------------------------------------------------------------------------

export function MemoryPage() {
  const [query, setQuery] = useState('')
  const [debounced, setDebounced] = useState('')
  const [draft, setDraft] = useState('')
  const [forget, setForget] = useState<Memory | null>(null)
  useEffect(() => {
    const t = setTimeout(() => setDebounced(query.trim()), 300)
    return () => clearTimeout(t)
  }, [query])
  const memories = useLoad(() => api.memories(debounced || undefined), [debounced])
  const suggestions = useLoad(() => api.suggestions())
  useLiveRefresh('memories', memories.reload)
  useLiveRefresh('memories', suggestions.reload)

  async function act(fn: () => Promise<unknown>) {
    try {
      await fn()
      memories.reload()
      suggestions.reload()
    } catch (e) {
      memories.setError(message(e))
    }
  }

  return (
    <Page title="Personal Memory" intro="Only what you ask OrbitAI to remember (or accept below) is kept. Search finds memories by meaning.">
      {(suggestions.data?.length ?? 0) > 0 && (
        <section className="card" aria-labelledby="sugg">
          <div className="label" id="sugg">
            Suggested by OrbitAI
          </div>
          {suggestions.data!.map((s: Suggestion) => (
            <div key={s.id} className="status-row">
              <div>{s.content}</div>
              <button className="btn btn-ghost" onClick={() => void act(() => api.acceptSuggestion(s.id))}>
                <Check size={16} /> Remember
              </button>
              <button className="icon-btn" aria-label="Dismiss suggestion" onClick={() => void act(() => api.rejectSuggestion(s.id))}>
                <X size={18} />
              </button>
            </div>
          ))}
        </section>
      )}

      <form
        className="card"
        style={{ display: 'flex', gap: 8 }}
        onSubmit={(e: FormEvent) => {
          e.preventDefault()
          if (draft.trim()) void act(() => api.addMemory(draft.trim())).then(() => setDraft(''))
        }}
      >
        <label htmlFor="new-memory" className="sr-only">
          Add a memory
        </label>
        <input id="new-memory" className="input" placeholder="Add a memory, e.g. My locker code is 4412" value={draft} onChange={(e) => setDraft(e.target.value)} />
        <button className="btn btn-primary" disabled={!draft.trim()}>
          Save
        </button>
      </form>

      <div className="field">
        <label htmlFor="memory-search">Search memories</label>
        <input id="memory-search" className="input" placeholder="e.g. when is Priya's birthday" value={query} onChange={(e) => setQuery(e.target.value)} />
      </div>

      {memories.error && <ErrorBanner message={memories.error} action="Retry" onAction={memories.reload} />}
      {memories.data === null ? (
        <Spinner />
      ) : memories.data.items.length === 0 ? (
        <p className="body-2">{debounced ? 'No matching memories.' : 'Nothing remembered yet. Try saying "Remember that…" in chat or voice.'}</p>
      ) : (
        <section className="card">
          {memories.data.items.map((m) => (
            <div key={m.id} className="status-row">
              <div>
                <div>{m.content}</div>
                <div className="caption">
                  {m.kind} · saved {relativeTime(m.created_at)}
                  {m.score != null && ` · match ${Math.round(m.score * 100)}%`}
                </div>
              </div>
              <button className="icon-btn" aria-label={m.pinned ? 'Unpin' : 'Pin'} aria-pressed={m.pinned} onClick={() => void act(() => api.patchMemory(m.id, { pinned: !m.pinned }))}>
                <Pin size={18} color={m.pinned ? 'var(--cyan-400)' : undefined} />
              </button>
              <button className="icon-btn" aria-label={`Forget "${m.content}"`} onClick={() => setForget(m)}>
                <Trash2 size={18} />
              </button>
            </div>
          ))}
        </section>
      )}
      <ConfirmDialog
        open={forget !== null}
        title="Forget this?"
        body={`"${forget?.content ?? ''}" will be permanently deleted.`}
        confirmLabel="Forget"
        danger
        onConfirm={() => {
          const m = forget
          setForget(null)
          if (m) void act(() => api.deleteMemory(m.id))
        }}
        onCancel={() => setForget(null)}
      />
    </Page>
  )
}

// ---- Tasks -----------------------------------------------------------------------------------------

const fmt = (iso: string | null) =>
  iso ? new Date(iso).toLocaleString(undefined, { weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : null

export function TasksPage() {
  const [show, setShow] = useState<'todo' | 'done'>('todo')
  const tasks = useLoad(() => api.tasks(show), [show])
  useLiveRefresh('tasks', tasks.reload)
  const [title, setTitle] = useState('')
  const [when, setWhen] = useState('')

  async function act(fn: () => Promise<unknown>) {
    try {
      await fn()
      tasks.reload()
    } catch (e) {
      tasks.setError(message(e))
    }
  }

  return (
    <Page title="Tasks & Planning" intro='Add tasks here, or just say "Remind me to call Priya tomorrow at 5" in chat or voice. Reminders ring on your phone.'>
      <form
        className="card"
        style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}
        onSubmit={(e: FormEvent) => {
          e.preventDefault()
          const due = when ? new Date(when).toISOString() : undefined
          if (title.trim()) void act(() => api.addTask(title.trim(), due)).then(() => (setTitle(''), setWhen('')))
        }}
      >
        <label htmlFor="task-title" className="sr-only">
          New task
        </label>
        <input id="task-title" className="input" style={{ flex: '2 1 240px' }} placeholder="New task" value={title} onChange={(e) => setTitle(e.target.value)} />
        <label htmlFor="task-when" className="sr-only">
          Due and reminder time
        </label>
        <input id="task-when" className="input" style={{ flex: '1 1 200px' }} type="datetime-local" value={when} onChange={(e) => setWhen(e.target.value)} />
        <button className="btn btn-primary" disabled={!title.trim()}>
          Add
        </button>
      </form>

      <div className="segmented" role="group" aria-label="Show tasks" style={{ maxWidth: 320 }}>
        <button type="button" aria-pressed={show === 'todo'} onClick={() => setShow('todo')}>
          Open
        </button>
        <button type="button" aria-pressed={show === 'done'} onClick={() => setShow('done')}>
          Done
        </button>
      </div>

      {tasks.error && <ErrorBanner message={tasks.error} action="Retry" onAction={tasks.reload} />}
      {tasks.data === null ? (
        <Spinner />
      ) : tasks.data.length === 0 ? (
        <p className="body-2">{show === 'todo' ? 'No open tasks.' : 'Nothing completed yet.'}</p>
      ) : (
        <section className="card">
          {tasks.data.map((t: Task) => (
            <div key={t.id} className="status-row">
              {t.status === 'todo' ? (
                <button className="icon-btn" aria-label={`Mark "${t.title}" done`} onClick={() => void act(() => api.patchTask(t.id, { status: 'done' }))}>
                  <Check size={18} />
                </button>
              ) : (
                <Check size={18} color="var(--success)" aria-label="Done" />
              )}
              <div>
                <div style={t.status === 'done' ? { textDecoration: 'line-through', color: 'var(--text-2)' } : undefined}>{t.title}</div>
                {t.action?.type === 'call' && (
                  <Chip tone="ready">
                    <Phone size={12} aria-hidden="true" /> Call {t.action.contact} from your phone
                  </Chip>
                )}
                <div className="caption">
                  {[fmt(t.due_at) && `Due ${fmt(t.due_at)}`, t.priority !== 'medium' && t.priority, t.source === 'agent' && 'added by OrbitAI'].filter(Boolean).join(' · ')}
                  {t.remind_at && t.status === 'todo' && (
                    <>
                      {' '}
                      <Bell size={12} aria-label="Reminder set" />
                    </>
                  )}
                </div>
              </div>
              <button className="icon-btn" aria-label={`Delete "${t.title}"`} onClick={() => void act(() => api.deleteTask(t.id))}>
                <Trash2 size={18} />
              </button>
            </div>
          ))}
        </section>
      )}
    </Page>
  )
}

// ---- Documents ---------------------------------------------------------------------------------------

export function DocumentsPage() {
  const docs = useLoad(() => api.documents())
  useLiveRefresh('documents', docs.reload)
  const [uploading, setUploading] = useState(false)
  const [query, setQuery] = useState('')
  const [results, setResults] = useState<Passage[] | null>(null)
  const [remove, setRemove] = useState<DocumentInfo | null>(null)
  const input = useRef<HTMLInputElement>(null)

  async function upload(files: FileList | null) {
    if (!files?.length) return
    setUploading(true)
    try {
      for (const file of Array.from(files)) await api.uploadDocument(file)
      docs.reload()
    } catch (e) {
      docs.setError(message(e))
    } finally {
      setUploading(false)
      if (input.current) input.current.value = ''
    }
  }

  return (
    <Page title="Research & Documents" intro="Upload PDFs and notes. Then ask OrbitAI about them in chat or voice; answers name the source file. Only the text is kept.">
      <div className="card" style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
        <input ref={input} id="doc-upload" type="file" accept=".pdf,.docx,.txt,.md,.markdown,.csv" multiple hidden onChange={(e) => void upload(e.target.files)} />
        <button className="btn btn-primary" onClick={() => input.current?.click()} disabled={uploading}>
          {uploading ? <Spinner label="Uploading" /> : <Upload size={18} />} Upload documents
        </button>
        <span className="caption">PDF, text or Markdown · up to 10 MB each</span>
      </div>

      {docs.error && <ErrorBanner message={docs.error} action="Dismiss" onAction={() => docs.setError(null)} />}
      {docs.data && docs.data.length > 0 && (
        <section className="card">
          <div className="label">Your documents</div>
          {docs.data.map((d) => (
            <div key={d.id} className="status-row">
              <FileText size={18} color="var(--violet-400)" aria-hidden="true" />
              <div>
                <div>{d.filename}</div>
                <div className="caption">
                  {Math.round(d.char_count / 5).toLocaleString()} words · {d.chunk_count} sections · {relativeTime(d.created_at)}
                </div>
              </div>
              <button className="icon-btn" aria-label={`Delete ${d.filename}`} onClick={() => setRemove(d)}>
                <Trash2 size={18} />
              </button>
            </div>
          ))}
        </section>
      )}

      <form
        className="card"
        style={{ display: 'grid', gap: 12 }}
        onSubmit={(e: FormEvent) => {
          e.preventDefault()
          if (query.trim()) api.searchDocuments(query.trim()).then(setResults).catch((err) => docs.setError(message(err)))
        }}
      >
        <label htmlFor="doc-search">Search your documents</label>
        <div style={{ display: 'flex', gap: 8 }}>
          <input id="doc-search" className="input" placeholder="e.g. launch date" value={query} onChange={(e) => setQuery(e.target.value)} />
          <button className="btn btn-ghost" disabled={!query.trim()}>
            Search
          </button>
        </div>
        {results &&
          (results.length === 0 ? (
            <p className="body-2">Nothing relevant found.</p>
          ) : (
            results.map((r) => (
              <div key={`${r.document_id}-${r.part}`} className="card" style={{ background: 'var(--space-800)' }}>
                <div className="caption">
                  {r.filename} · part {r.part} · match {Math.round(r.score * 100)}%
                </div>
                <p style={{ marginTop: 6, whiteSpace: 'pre-wrap' }}>{r.content.length > 600 ? r.content.slice(0, 600) + '…' : r.content}</p>
              </div>
            ))
          ))}
      </form>

      <ConfirmDialog
        open={remove !== null}
        title="Delete document?"
        body={`"${remove?.filename ?? ''}" and its indexed text will be permanently deleted.`}
        confirmLabel="Delete"
        danger
        onConfirm={() => {
          const d = remove
          setRemove(null)
          if (d) api.deleteDocument(d.id).then(docs.reload).catch((e) => docs.setError(message(e)))
        }}
        onCancel={() => setRemove(null)}
      />
    </Page>
  )
}

// ---- Agent activity & approvals ------------------------------------------------------------------------

export function ActivityPage() {
  const approvals = useLoad(() => api.approvals())
  const runs = useLoad(() => api.agentRuns())
  useLiveRefresh('approvals,activity', approvals.reload)
  useLiveRefresh('activity', runs.reload)
  const [notice, setNotice] = useState<string | null>(null)

  async function decide(a: ApprovalItem, ok: boolean) {
    try {
      const r = ok ? await api.approve(a.id) : await api.reject(a.id)
      setNotice(ok ? `Done: ${r.result_summary ?? a.summary}` : `Rejected: ${a.summary}`)
      approvals.reload()
      runs.reload()
    } catch (e) {
      approvals.setError(message(e))
    }
  }

  return (
    <Page title="Agent Activity" intro="What OrbitAI's agents did for you, and actions waiting for your approval.">
      {notice && (
        <p className="card" role="status">
          {notice}
        </p>
      )}
      {approvals.error && <ErrorBanner message={approvals.error} />}
      <section className="card" aria-labelledby="appr">
        <div className="label" id="appr">
          {approvals.data?.length ? 'Waiting for your approval' : 'No actions waiting for you'}
        </div>
        {approvals.data?.map((a) => (
          <div key={a.id} className="status-row">
            <div>
              <div>{a.summary}</div>
              <div className="caption">Requested {relativeTime(a.created_at)} · can't be undone</div>
            </div>
            <button className="btn btn-danger" onClick={() => void decide(a, true)}>
              Approve
            </button>
            <button className="btn btn-ghost" onClick={() => void decide(a, false)}>
              Reject
            </button>
          </div>
        ))}
      </section>

      <section className="card" aria-labelledby="runs">
        <div className="label" id="runs">
          Recent agent runs
        </div>
        {runs.data === null ? (
          <Spinner />
        ) : runs.data.length === 0 ? (
          <p className="body-2">Nothing yet. Ask OrbitAI to do something.</p>
        ) : (
          runs.data.map((r: AgentRun) => (
            <div key={r.id} style={{ padding: '10px 0', borderBottom: '1px solid var(--space-700)' }}>
              <div className="truncate">{r.request}</div>
              <div className="caption">
                {relativeTime(r.started_at)} · agents: {r.agents.join(', ')}
              </div>
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, marginTop: 6 }}>
                {r.tools.map((t) => (
                  <Chip key={t.id} tone={statusTone(t.status)} wrap>
                    {t.agent}: {t.tool_name.replace(/_/g, ' ')} · {t.status.replace(/_/g, ' ')}
                  </Chip>
                ))}
              </div>
            </div>
          ))
        )}
      </section>
    </Page>
  )
}

// ---- Devices -----------------------------------------------------------------------------------------

const platformIcon = { android: Smartphone, windows: Laptop, web: Globe, wear: Watch } as const
const platformLabel = { android: 'Android phone', windows: 'Windows companion', web: 'Web dashboard', wear: 'Watch' } as const

export function DevicesPage() {
  const devices = useLoad(() => api.devices())
  useLiveRefresh('devices', devices.reload)
  const [removing, setRemoving] = useState<Device | null>(null)

  return (
    <Page
      title="Connected Devices"
      intro="Your phone, laptop and browsers share one live context: a task added by voice shows up here at once. Online means connected for live sync right now."
    >
      {devices.error && <ErrorBanner message={devices.error} action="Retry" onAction={devices.reload} />}
      {devices.data === null && !devices.error && <Spinner />}
      <ul className="list" aria-label="Devices">
        {(devices.data ?? []).map((d) => {
          const Icon = platformIcon[d.platform] ?? Globe
          return (
            <li key={d.id} className="card row" style={{ alignItems: 'center', gap: 'var(--s-3)' }}>
              <Icon size={22} aria-hidden="true" />
              <div style={{ flex: 1, minWidth: 0 }}>
                <div>{d.name}</div>
                <div className="caption">
                  {platformLabel[d.platform] ?? d.platform} · last seen {relativeTime(d.last_seen_at)}
                </div>
              </div>
              <Chip tone={d.online ? 'live' : 'planned'}>{d.online ? 'Online' : 'Offline'}</Chip>
              <button className="icon-btn" aria-label={`Remove ${d.name}`} onClick={() => setRemoving(d)}>
                <Trash2 size={18} aria-hidden="true" />
              </button>
            </li>
          )
        })}
      </ul>
      <section className="card" aria-labelledby="companion-title">
        <h2 id="companion-title" className="title">
          Windows laptop companion
        </h2>
        <p className="body-2">
          A small tray app that shows your OrbitAI reminders as Windows notifications and opens apps you approve when you say
          {' "open Notepad on my laptop"'}. Set it up from the <code>companion</code> folder of the OrbitAI project
          (see its README): run <code>python -m orbit_companion</code> and sign in once.
        </p>
      </section>
      <ConfirmDialog
        open={removing !== null}
        title="Remove this device?"
        body={removing ? `${removing.name} will be removed from your list. It reappears if it signs in again.` : ''}
        confirmLabel="Remove"
        onCancel={() => setRemoving(null)}
        onConfirm={() => {
          const d = removing
          setRemoving(null)
          if (d) api.deleteDevice(d.id).then(devices.reload).catch((e) => devices.setError(message(e)))
        }}
      />
    </Page>
  )
}
