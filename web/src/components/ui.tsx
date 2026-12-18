import { AlertCircle } from 'lucide-react'
import type { ReactNode } from 'react'

/** OrbitAI's identity: violet-to-cyan core, breathing slowly, with an orbiting satellite. */
export function Orb({ size, active = false, label }: { size: number; active?: boolean; label?: string }) {
  return (
    <div
      className={`orb${active ? ' active' : ''}`}
      style={{ width: size, height: size }}
      role={label ? 'img' : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
    >
      <div className="orb-halo" />
      <div className="orb-ring" />
      <div className="orb-core" />
    </div>
  )
}

export type Tone = 'live' | 'ready' | 'planned' | 'danger'

export function Chip({ tone, children, wrap = false }: { tone: Tone; children: ReactNode; wrap?: boolean }) {
  return (
    <span className={`chip chip-${tone}${wrap ? ' chip-wrap' : ''}`}>
      {(tone === 'live' || tone === 'danger') && <span className="chip-dot" aria-hidden="true" />}
      {children}
    </span>
  )
}

export function ErrorBanner({ message, action, onAction }: { message: string; action?: string; onAction?: () => void }) {
  return (
    <div className="banner-error" role="alert">
      <AlertCircle size={18} aria-hidden="true" />
      <p>{message}</p>
      {action && onAction && (
        <button type="button" onClick={onAction}>
          {action}
        </button>
      )}
    </div>
  )
}

export function Spinner({ label = 'Loading' }: { label?: string }) {
  return <span className="spinner" role="status" aria-label={label} />
}
