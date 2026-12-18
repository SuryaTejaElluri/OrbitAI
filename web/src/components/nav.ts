import {
  Bot,
  Cpu,
  LayoutDashboard,
  Library,
  ListChecks,
  Mic,
  MonitorSmartphone,
  MoreHorizontal,
  Settings,
  Sparkles,
  type LucideIcon,
} from 'lucide-react'

export interface NavItem {
  to: string
  label: string
  icon: LucideIcon
  phase?: string // set for screens that arrive in a later phase
}

// The 9 primary screens from the product spec.
export const primaryNav: NavItem[] = [
  { to: '/', label: 'Dashboard', icon: LayoutDashboard },
  { to: '/assistant', label: 'AI Assistant', icon: Sparkles },
  { to: '/voice', label: 'Voice', icon: Mic, phase: 'P2' },
  { to: '/memory', label: 'Memory', icon: Cpu, phase: 'P3' },
  { to: '/tasks', label: 'Tasks & Planning', icon: ListChecks, phase: 'P4' },
  { to: '/research', label: 'Research & Docs', icon: Library, phase: 'P3' },
]

export const systemNav: NavItem[] = [
  { to: '/devices', label: 'Connected Devices', icon: MonitorSmartphone, phase: 'P5' },
  { to: '/agents', label: 'Agent Activity', icon: Bot, phase: 'P4' },
  { to: '/settings', label: 'Settings & Privacy', icon: Settings },
]

// Phone-width layout: 5 bottom tabs, the rest under "More".
export const mobileNav: NavItem[] = [
  { to: '/', label: 'Home', icon: LayoutDashboard },
  { to: '/assistant', label: 'Assistant', icon: Sparkles },
  { to: '/voice', label: 'Voice', icon: Mic },
  { to: '/memory', label: 'Memory', icon: Cpu },
  { to: '/more', label: 'More', icon: MoreHorizontal },
]
