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
  { to: '/memory', label: 'Memory', icon: Cpu },
  { to: '/tasks', label: 'Tasks & Planning', icon: ListChecks },
  { to: '/research', label: 'Research & Docs', icon: Library },
  { to: '/voice', label: 'Voice', icon: Mic, phase: 'Phone' },
]

export const systemNav: NavItem[] = [
  { to: '/agents', label: 'Agent Activity', icon: Bot },
  { to: '/devices', label: 'Connected Devices', icon: MonitorSmartphone, phase: 'P5' },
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
