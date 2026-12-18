import { Eye, EyeOff } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { ApiError } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { ErrorBanner, Orb, Spinner } from '../components/ui'

type Mode = 'signIn' | 'register'
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

export function SignInPage() {
  const auth = useAuth()
  const [mode, setMode] = useState<Mode>('signIn')
  const [name, setName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [showPassword, setShowPassword] = useState(false)
  const [busy, setBusy] = useState(false)
  const [errors, setErrors] = useState<{ email?: string; password?: string; form?: string }>({})
  const registering = mode === 'register'

  function switchMode(next: Mode) {
    setMode(next)
    setErrors({})
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (busy) return
    const next: typeof errors = {}
    if (!EMAIL.test(email.trim())) next.email = 'Enter a valid email address.'
    if (!password) next.password = 'Enter your password.'
    else if (registering && password.length < 8) next.password = 'Use at least 8 characters.'
    else if (password.length > 128) next.password = 'Use at most 128 characters.'
    setErrors(next)
    if (next.email || next.password) return

    setBusy(true)
    try {
      if (registering) await auth.register(email, password, name)
      else await auth.signIn(email, password)
      // Success: the app switches to the dashboard by itself.
    } catch (e) {
      setErrors({ form: e instanceof ApiError ? e.message : 'Something went wrong. Please try again.' })
      setBusy(false)
    }
  }

  return (
    <div className="auth">
      <form className="auth-card" onSubmit={submit} noValidate>
        <div className="auth-hero">
          <Orb size={104} />
          <h1 className="display">OrbitAI</h1>
          <p className="body-2">One AI brain. Every device. One continuous context.</p>
        </div>

        <div className="segmented" role="group" aria-label="Choose sign in or create account">
          <button type="button" aria-pressed={!registering} onClick={() => switchMode('signIn')} disabled={busy}>
            Sign in
          </button>
          <button type="button" aria-pressed={registering} onClick={() => switchMode('register')} disabled={busy}>
            Create account
          </button>
        </div>

        {registering && (
          <div className="field">
            <label htmlFor="name">Your name (optional)</label>
            <input id="name" className="input" value={name} onChange={(e) => setName(e.target.value.slice(0, 100))} autoComplete="name" disabled={busy} />
          </div>
        )}

        <div className="field">
          <label htmlFor="email">Email</label>
          <input
            id="email"
            className="input"
            type="email"
            value={email}
            onChange={(e) => {
              setEmail(e.target.value)
              setErrors((x) => ({ ...x, email: undefined, form: undefined }))
            }}
            autoComplete="email"
            aria-invalid={errors.email ? true : undefined}
            aria-describedby={errors.email ? 'email-error' : undefined}
            disabled={busy}
          />
          {errors.email && (
            <span id="email-error" className="field-error">
              {errors.email}
            </span>
          )}
        </div>

        <div className="field">
          <label htmlFor="password">Password</label>
          <div className="password-wrap">
            <input
              id="password"
              className="input"
              type={showPassword ? 'text' : 'password'}
              value={password}
              onChange={(e) => {
                setPassword(e.target.value)
                setErrors((x) => ({ ...x, password: undefined, form: undefined }))
              }}
              autoComplete={registering ? 'new-password' : 'current-password'}
              aria-invalid={errors.password ? true : undefined}
              aria-describedby={errors.password ? 'password-error' : registering ? 'password-hint' : undefined}
              disabled={busy}
            />
            <button type="button" className="icon-btn" onClick={() => setShowPassword((v) => !v)} aria-label={showPassword ? 'Hide password' : 'Show password'}>
              {showPassword ? <EyeOff size={20} /> : <Eye size={20} />}
            </button>
          </div>
          {errors.password ? (
            <span id="password-error" className="field-error">
              {errors.password}
            </span>
          ) : (
            registering && (
              <span id="password-hint" className="field-hint">
                At least 8 characters
              </span>
            )
          )}
        </div>

        {errors.form && <ErrorBanner message={errors.form} />}

        <button type="submit" className="btn btn-primary" style={{ minHeight: 52 }} disabled={busy}>
          {busy ? <Spinner label={registering ? 'Creating account' : 'Signing in'} /> : registering ? 'Create account' : 'Sign in'}
        </button>

        <p className="caption" style={{ textAlign: 'center' }}>
          Your conversations stay in your own OrbitAI account. AI keys never leave the server.
        </p>
      </form>
    </div>
  )
}
