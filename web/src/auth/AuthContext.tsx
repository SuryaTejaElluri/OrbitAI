import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api, onSessionChange, refreshSession } from '../api/client'
import type { User } from '../api/types'

type Status = 'loading' | 'signedOut' | 'signedIn'

interface AuthValue {
  status: Status
  user: User | null
  signIn: (email: string, password: string) => Promise<void>
  register: (email: string, password: string, displayName?: string) => Promise<void>
  signOut: () => Promise<void>
}

const AuthContext = createContext<AuthValue | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [status, setStatus] = useState<Status>('loading')
  const [user, setUser] = useState<User | null>(null)

  const loadUser = useCallback(async () => {
    try {
      setUser(await api.me())
    } catch {
      setUser(null)
    }
  }, [])

  useEffect(() => {
    // The session ends on its own when a refresh is rejected (e.g. signed out elsewhere).
    const unsubscribe = onSessionChange((signedIn) => {
      setStatus(signedIn ? 'signedIn' : 'signedOut')
      if (!signedIn) setUser(null)
    })
    // Restore the session from the httpOnly cookie on page load.
    refreshSession()
      .then((ok) => {
        setStatus(ok ? 'signedIn' : 'signedOut')
        if (ok) void loadUser()
      })
      .catch(() => setStatus('signedOut'))
    return unsubscribe
  }, [loadUser])

  const value = useMemo<AuthValue>(
    () => ({
      status,
      user,
      signIn: async (email, password) => {
        await api.signIn(email, password)
        await loadUser()
      },
      register: async (email, password, displayName) => {
        await api.register(email, password, displayName)
        await loadUser()
      },
      signOut: () => api.signOut(),
    }),
    [status, user, loadUser],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthValue {
  const value = useContext(AuthContext)
  if (!value) throw new Error('useAuth must be used inside <AuthProvider>')
  return value
}
