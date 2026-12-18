import { Bot, CheckCircle2, ChevronRight, Cpu, Library, ListChecks, Mic, MonitorSmartphone, Settings, type LucideIcon } from 'lucide-react'
import { Link } from 'react-router'
import { Chip } from '../components/ui'

interface Feature {
  title: string
  icon: LucideIcon
  phase: string
  summary: string
  points: string[]
}

// Honest placeholders: what each later-phase screen will do, and when.
export const features: Record<string, Feature> = {
  voice: {
    title: 'Voice Assistant',
    icon: Mic,
    phase: 'the Android app',
    summary: 'Voice lives on your phone: hold to talk through your earbuds, even with OrbitAI closed or the phone locked.',
    points: ['Push-to-talk with OnePlus Buds 3', 'Natural spoken replies in your ears', 'Earbud gesture opens OrbitAI as your assistant', 'Everything you say is in the same account as this dashboard'],
  },
  memory: {
    title: 'Personal Memory',
    icon: Cpu,
    phase: 'Phase 3',
    summary: 'Things you ask OrbitAI to remember, searchable by meaning and fully under your control.',
    points: ['"Remember that…" saves a memory', 'Semantic search across memories and documents', 'Edit or delete anything', 'Nothing is stored without your intent'],
  },
  tasks: {
    title: 'Tasks & Planning',
    icon: ListChecks,
    phase: 'Phase 4',
    summary: 'Tasks created from natural language, with deadlines, priorities and daily plans.',
    points: ['"Finish the AI project tomorrow" becomes a task', 'A daily plan every morning', 'Reminders on every device'],
  },
  research: {
    title: 'Research & Documents',
    icon: Library,
    phase: 'Phase 3',
    summary: 'Upload documents and ask questions answered from your own knowledge.',
    points: ['PDF, Markdown and text uploads', 'Answers that cite your documents', 'Saved research references'],
  },
  devices: {
    title: 'Connected Devices',
    icon: MonitorSmartphone,
    phase: 'Phase 5',
    summary: 'Your phone, earbuds, laptop and watch sharing one live context.',
    points: ['Live sync between devices', 'Windows desktop companion', 'Wear OS watch (Phase 6)'],
  },
  agents: {
    title: 'Agent Activity',
    icon: Bot,
    phase: 'Phase 4',
    summary: 'See what each agent did, which tools it used, and approve sensitive actions.',
    points: ['Memory, Task, Research, Workflow and Context agents', 'Approval requests for sensitive actions', 'A full audit log'],
  },
}

export function ComingSoonPage({ feature }: { feature: Feature }) {
  const Icon = feature.icon
  return (
    <div className="page">
      <div className="page-inner" style={{ maxWidth: 720 }}>
        <h1 className="headline">{feature.title}</h1>
        <section className="card">
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <Icon size={32} color="var(--violet-400)" aria-hidden="true" />
            <Chip tone="planned">{feature.phase.startsWith('Phase') ? `Arrives in ${feature.phase}` : `On ${feature.phase}`}</Chip>
          </div>
          <p style={{ marginTop: 16 }}>{feature.summary}</p>
        </section>
        <section className="card" aria-labelledby="what-label">
          <div className="label" id="what-label">
            What it will do
          </div>
          <ul className="points">
            {feature.points.map((p) => (
              <li key={p}>
                <CheckCircle2 size={18} aria-hidden="true" />
                <span>{p}</span>
              </li>
            ))}
          </ul>
        </section>
      </div>
    </div>
  )
}

/** Phone-width "More" tab: the screens that don't fit in the bottom bar. */
export function MorePage() {
  const items: [string, string, LucideIcon][] = [
    ['/tasks', 'Tasks & Planning', ListChecks],
    ['/research', 'Research & Documents', Library],
    ['/agents', 'Agent Activity', Bot],
    ['/devices', 'Connected Devices', MonitorSmartphone],
    ['/settings', 'Settings & Privacy', Settings],
  ]
  return (
    <div className="page">
      <div className="page-inner">
        <h1 className="headline">More</h1>
        <section className="card">
          {items.map(([to, label, Icon]) => (
            <Link key={to} to={to} className="row-link">
              <Icon size={20} aria-hidden="true" />
              <span className="grow">{label}</span>
              <ChevronRight size={18} color="var(--text-2)" aria-hidden="true" />
            </Link>
          ))}
        </section>
      </div>
    </div>
  )
}
