import { useEffect } from 'react'
import { NavLink, Outlet } from 'react-router'
import { api } from '../api/client'
import { startLive, stopLive } from '../api/live'
import { useAuth } from '../auth/AuthContext'
import { mobileNav, primaryNav, systemNav, type NavItem } from './nav'
import { Chip, Orb } from './ui'

function SideLink({ item }: { item: NavItem }) {
  const Icon = item.icon
  return (
    <NavLink to={item.to} end={item.to === '/'} className={({ isActive }) => `nav-link${isActive ? ' active' : ''}`}>
      <Icon size={20} aria-hidden="true" />
      <span>{item.label}</span>
      {item.phase && (
        <Chip tone="planned">
          {item.phase.startsWith('P') && item.phase.length <= 3 && <span className="sr-only">Arrives in phase </span>}
          {item.phase}
        </Chip>
      )}
    </NavLink>
  )
}

export function Shell() {
  const { user } = useAuth()
  const name = user?.display_name || user?.email?.split('@')[0] || ''

  // Live sync with the user's other devices while the dashboard is open; listed under Devices.
  useEffect(() => {
    if (!user) return
    api.registerThisBrowser().catch(() => undefined)
    startLive()
    return stopLive
  }, [user])

  return (
    <div className="shell">
      <aside className="sidebar" aria-label="Main navigation">
        <div className="brand">
          <Orb size={32} />
          OrbitAI
        </div>
        <nav className="nav-group" aria-label="Workspace">
          <div className="label">Workspace</div>
          {primaryNav.map((item) => (
            <SideLink key={item.to} item={item} />
          ))}
        </nav>
        <nav className="nav-group" aria-label="System">
          <div className="label">System</div>
          {systemNav.map((item) => (
            <SideLink key={item.to} item={item} />
          ))}
        </nav>
        <div className="sidebar-footer">
          <div className="avatar" aria-hidden="true">
            {(name[0] ?? '?').toUpperCase()}
          </div>
          <div style={{ minWidth: 0 }}>
            <div className="truncate" style={{ fontSize: 14, fontWeight: 500 }}>
              {name || 'Signed in'}
            </div>
            <div className="caption truncate">{user?.email}</div>
          </div>
        </div>
      </aside>

      <main className="main">
        <Outlet />
      </main>

      <nav className="bottom-nav" aria-label="Main navigation">
        {mobileNav.map((item) => {
          const Icon = item.icon
          return (
            <NavLink key={item.to} to={item.to} end={item.to === '/'} className={({ isActive }) => (isActive ? 'active' : '')}>
              <Icon size={22} aria-hidden="true" />
              {item.label}
            </NavLink>
          )
        })}
      </nav>
    </div>
  )
}
