import { LogOut } from 'lucide-react'
import { useState } from 'react'
import { API_BASE } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { ConfirmDialog } from '../components/ConfirmDialog'

const APP_VERSION = '0.1.0'

export function SettingsPage() {
  const { user, signOut } = useAuth()
  const [confirm, setConfirm] = useState(false)

  return (
    <div className="page">
      <div className="page-inner" style={{ maxWidth: 720 }}>
        <h1 className="headline">Settings &amp; Privacy</h1>

        <section className="card" aria-labelledby="account-label">
          <div className="label" id="account-label">
            Account
          </div>
          <dl className="fields">
            <dt>Name</dt>
            <dd>{user?.display_name || '—'}</dd>
            <dt>Email</dt>
            <dd>{user?.email || '—'}</dd>
          </dl>
        </section>

        <section className="card" aria-labelledby="server-label">
          <div className="label" id="server-label">
            Server
          </div>
          <dl className="fields">
            <dt>Backend</dt>
            <dd>{window.location.origin + API_BASE}</dd>
            <dt>Web app version</dt>
            <dd>
              {APP_VERSION}
              {import.meta.env.DEV ? ' (development)' : ''}
            </dd>
          </dl>
        </section>

        <section className="card" aria-labelledby="privacy-label">
          <div className="label" id="privacy-label">
            Privacy
          </div>
          <p className="body-2">
            In this browser your sign-in is kept in a secure cookie that page scripts cannot read, and the short-lived access key exists only in
            memory. AI keys stay on the OrbitAI server. Conversations are stored in your account only; long-term memory is created only when you
            ask (Phase 3).
          </p>
        </section>

        <div>
          <button type="button" className="btn btn-danger" onClick={() => setConfirm(true)}>
            <LogOut size={18} aria-hidden="true" />
            Sign out
          </button>
        </div>
      </div>

      <ConfirmDialog
        open={confirm}
        title="Sign out of OrbitAI?"
        body="This browser will be signed out. Your conversations stay in your account."
        confirmLabel="Sign out"
        danger
        onConfirm={() => {
          setConfirm(false)
          void signOut()
        }}
        onCancel={() => setConfirm(false)}
      />
    </div>
  )
}
