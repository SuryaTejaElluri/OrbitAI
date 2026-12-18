import { AlertCircle } from 'lucide-react'
import { useId, type ReactNode } from 'react'

const STAR_PATH = 'M0 -6.2 C0.9 -1.6 1.6 -0.9 6.2 0 C1.6 0.9 0.9 1.6 0 6.2 C-0.9 1.6 -1.6 0.9 -6.2 0 C-1.6 -0.9 -0.9 -1.6 0 -6.2 Z'
// The orbit as a closed path (starting at the right), for the star's motion.
const ORBIT_PATH = 'M85 54 A31 11 0 1 1 23 54 A31 11 0 1 1 85 54'
const prefersReducedMotion = () => typeof window !== 'undefined' && !!window.matchMedia?.('(prefers-reduced-motion: reduce)').matches

/** The orbiting star. Without `dur` it rests where it sits in the logo. The orbit path starts at the
    right and runs through the near (lower) half first, so the front copy hides for the second half. */
function Star({ id, dur, behind = false }: { id: string; dur?: string; behind?: boolean }) {
  return (
    <g transform={dur ? undefined : 'translate(82.4 58.2)'} opacity={behind ? 0.55 : undefined}>
      {dur && <animateMotion dur={dur} repeatCount="indefinite" path={ORBIT_PATH} />}
      {dur && !behind && <animate attributeName="opacity" values="1;0" keyTimes="0;0.5" calcMode="discrete" dur={dur} repeatCount="indefinite" />}
      <circle r="7" fill={`url(#${id}t)`} />
      <path d={STAR_PATH} fill="#FFFFFF" />
    </g>
  )
}

/** OrbitAI's identity (same as the app logo): glowing core, tilted orbit, a star travelling around it. */
export function Orb({ size, active = false, label }: { size: number; active?: boolean; label?: string }) {
  const id = useId().replace(/:/g, '')
  const still = prefersReducedMotion()
  const dur = active ? '2.4s' : '9s'
  return (
    <svg
      className="orb"
      width={size}
      height={size}
      viewBox="20 20 68 68"
      role={label ? 'img' : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
    >
      <defs>
        <radialGradient id={`${id}g`} cx="54" cy="54" r="26" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#A78BFA" stopOpacity="0.45" />
          <stop offset="1" stopColor="#A78BFA" stopOpacity="0" />
        </radialGradient>
        <linearGradient id={`${id}c`} x1="38" y1="37" x2="70" y2="71" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#B9A2FF" />
          <stop offset="0.55" stopColor="#7C8CF8" />
          <stop offset="1" stopColor="#22D3EE" />
        </linearGradient>
        <radialGradient id={`${id}s`} cx="48" cy="46" r="10" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#FFFFFF" stopOpacity="0.55" />
          <stop offset="1" stopColor="#FFFFFF" stopOpacity="0" />
        </radialGradient>
        <radialGradient id={`${id}t`} cx="0" cy="0" r="7" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#22D3EE" stopOpacity="0.75" />
          <stop offset="1" stopColor="#22D3EE" stopOpacity="0" />
        </radialGradient>
      </defs>
      <circle cx="54" cy="54" r="26" fill={`url(#${id}g)`} />
      <g transform="rotate(-22 54 54)">
        <path d="M23 54 A31 11 0 0 1 85 54" fill="none" stroke="#22D3EE" strokeOpacity="0.45" strokeWidth="2.2" strokeLinecap="round" />
        {/* The star is drawn twice: a dimmer copy behind the core (seen on the far half of the orbit)
            and a bright copy in front, shown only on the near half, so it really goes round. */}
        {!still && <Star id={id} dur={dur} behind />}
        <g className={`orb-core${active ? ' active' : ''}`}>
          <circle cx="54" cy="54" r="17" fill={`url(#${id}c)`} />
          <circle cx="54" cy="54" r="17" fill={`url(#${id}s)`} />
        </g>
        <path d="M23 54 A31 11 0 0 0 85 54" fill="none" stroke="#22D3EE" strokeWidth="2.4" strokeLinecap="round" />
        <Star id={id} dur={still ? undefined : dur} />
      </g>
    </svg>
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
