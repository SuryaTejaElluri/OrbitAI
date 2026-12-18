import { Bot, Cpu, ListChecks, MessageSquare, Mic, MonitorSmartphone, Sparkles } from 'lucide-react'
import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { Conversation } from '../api/types'
import { useAuth } from '../auth/AuthContext'
import { Chip, Orb, type Tone } from '../components/ui'
import { greeting, relativeTime } from '../lib/time'

interface Health {
  online: boolean | null
  latencyMs?: number
  version?: string
}

export function DashboardPage() {
  const { user } = useAuth()
  const [health, setHealth] = useState<Health>({ online: null })
  const [recent, setRecent] = useState<Conversation[]>([])
  const name = user?.display_name || user?.email?.split('@')[0]

  const refresh = useCallback(async () => {
    setHealth({ online: null })
    const started = performance.now()
    try {
      const h = await api.health()
      setHealth({ online: true, latencyMs: Math.round(performance.now() - started), version: h.version })
    } catch {
      setHealth({ online: false })
    }
    try {
      setRecent((await api.conversations()).items.slice(0, 4))
    } catch {
      setRecent([])
    }
  }, [])

  useEffect(() => {
    void refresh()
  }, [refresh])

  const brain: [string, string, Tone] =
    health.online === null
      ? ['Checking…', '…', 'planned']
      : health.online
        ? [`Online · ${health.latencyMs} ms · v${health.version}`, 'Live', 'live']
        : ["Can't reach the server", 'Offline', 'danger']

  return (
    <div className="page">
      <div className="page-inner">
        <header className="page-header">
          <div>
            <h1 className="headline">
              {greeting()}
              {name ? `, ${name}` : ''}
            </h1>
            <p className="body-2">Your personal AI operating system</p>
          </div>
          <Orb size={56} />
        </header>

        <section className="card" aria-labelledby="system-label">
          <div className="label" id="system-label">
            System
          </div>
          <StatusRow title="OrbitAI brain" detail={brain[0]} chip={brain[1]} tone={brain[2]} />
          <StatusRow title="This browser" detail="Signed in · session in a secure, script-proof cookie" chip="Ready" tone="ready" />
          <StatusRow title="Phone + earbuds" detail="Android app ready; voice arrives in Phase 2" chip="Planned" tone="planned" />
          {health.online === false && (
            <button className="btn btn-ghost" onClick={() => void refresh()}>
              Try again
            </button>
          )}
        </section>

        <div className="grid-2">
          <Link to="/assistant" className="card card-button" style={{ color: 'inherit', textDecoration: 'none' }}>
            <Sparkles size={22} color="var(--violet-400)" aria-hidden="true" />
            <div className="title" style={{ marginTop: 12 }}>
              Ask OrbitAI
            </div>
            <div className="caption">Start a conversation</div>
          </Link>
          <Link to="/voice" className="card card-button" style={{ color: 'inherit', textDecoration: 'none' }}>
            <Mic size={22} color="var(--violet-400)" aria-hidden="true" />
            <div className="title" style={{ marginTop: 12 }}>
              Push to talk
            </div>
            <div className="caption">On your phone, Phase 2</div>
          </Link>
        </div>

        <div className="grid-2">
          <section className="card" aria-labelledby="recent-label">
            <div className="label" id="recent-label">
              Recent conversations
            </div>
            {recent.length === 0 ? (
              <p className="body-2">No conversations yet.</p>
            ) : (
              recent.map((c) => (
                <Link key={c.id} to={`/assistant/${c.id}`} className="row-link">
                  <MessageSquare size={18} aria-hidden="true" />
                  <span className="grow">
                    <span className="truncate" style={{ display: 'block' }}>
                      {c.title}
                    </span>
                    <span className="caption">{relativeTime(c.updated_at)}</span>
                  </span>
                </Link>
              ))
            )}
          </section>

          <section className="card" aria-labelledby="cap-label">
            <div className="label" id="cap-label">
              Capabilities
            </div>
            <Capability to="/assistant" icon={<Sparkles size={18} />} title="AI Assistant" chip="Ready" tone="ready" />
            <Capability to="/memory" icon={<Cpu size={18} />} title="Personal memory" chip="Phase 3" tone="planned" />
            <Capability to="/tasks" icon={<ListChecks size={18} />} title="Tasks & planning" chip="Phase 4" tone="planned" />
            <Capability to="/agents" icon={<Bot size={18} />} title="Agents" chip="Phase 4" tone="planned" />
            <Capability to="/devices" icon={<MonitorSmartphone size={18} />} title="Device sync" chip="Phase 5" tone="planned" />
          </section>
        </div>
      </div>
    </div>
  )
}

function StatusRow({ title, detail, chip, tone }: { title: string; detail: string; chip: string; tone: Tone }) {
  return (
    <div className="status-row">
      <div>
        <div className="title" style={{ fontSize: 15 }}>
          {title}
        </div>
        <div className="caption">{detail}</div>
      </div>
      <Chip tone={tone}>{chip}</Chip>
    </div>
  )
}

function Capability({ to, icon, title, chip, tone }: { to: string; icon: React.ReactNode; title: string; chip: string; tone: Tone }) {
  return (
    <Link to={to} className="row-link">
      {icon}
      <span className="grow">{title}</span>
      <Chip tone={tone}>{chip}</Chip>
    </Link>
  )
}
