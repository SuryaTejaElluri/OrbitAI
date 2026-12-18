import { Download, LogOut, Trash2 } from 'lucide-react'
import { useState } from 'react'
import { API_BASE, ApiError, api } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { ConfirmDialog } from '../components/ConfirmDialog'

const APP_VERSION = '0.1.0'

export function SettingsPage() {
  const { user, signOut } = useAuth()
  const [confirm, setConfirm] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [password, setPassword] = useState('')
  const [deleteError, setDeleteError] = useState<string | null>(null)

  async function exportData() {
    const data = await api.exportData()
    const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }))
    const a = document.createElement('a')
    a.href = url
    a.download = `orbitai-export-${new Date().toISOString().slice(0, 10)}.json`
    a.click()
    URL.revokeObjectURL(url)
  }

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

        <section className="card" aria-labelledby="data-label">
          <div className="label" id="data-label">
            Your data
          </div>
          <p className="body-2">Download everything OrbitAI stores for you (account, conversations, memories, tasks, documents, activity) as JSON.</p>
          <div style={{ display: 'flex', gap: 8, marginTop: 12, flexWrap: 'wrap' }}>
            <button type="button" className="btn btn-ghost" onClick={() => void exportData()}>
              <Download size={18} aria-hidden="true" /> Export my data
            </button>
            <button type="button" className="btn btn-danger" onClick={() => setDeleting(true)}>
              <Trash2 size={18} aria-hidden="true" /> Delete account
            </button>
          </div>
          {deleting && (
            <form
              style={{ display: 'grid', gap: 8, marginTop: 16 }}
              onSubmit={(e) => {
                e.preventDefault()
                api.deleteAccount(password).catch((err) => setDeleteError(err instanceof ApiError ? err.message : 'Could not delete the account.'))
              }}
            >
              <p className="field-error">This permanently deletes your account and everything in it, on every device. It can't be undone.</p>
              <label htmlFor="del-pw">Type your password to confirm</label>
              <input id="del-pw" className="input" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} />
              {deleteError && <span className="field-error">{deleteError}</span>}
              <div style={{ display: 'flex', gap: 8 }}>
                <button className="btn btn-danger" disabled={!password}>
                  Delete everything
                </button>
                <button type="button" className="btn btn-ghost" onClick={() => (setDeleting(false), setPassword(''))}>
                  Cancel
                </button>
              </div>
            </form>
          )}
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
