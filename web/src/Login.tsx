import { useState, type FormEvent } from 'react'
import { api, UnauthorizedError } from './api'

export default function Login({ onLogin }: { onLogin: (token: string) => void }) {
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      onLogin((await api.login(password)).token)
    } catch (err) {
      setError(err instanceof UnauthorizedError ? 'That password is not right.' : 'Could not reach the server.')
    } finally {
      setBusy(false)
    }
  }

  return (
    <main className="login">
      <div className="ambient" aria-hidden="true" />
      <form className="card login-card" onSubmit={submit}>
        <span className="login-mark" aria-hidden="true">◆</span>
        <h1 className="login-title">DriveSync</h1>
        <p className="login-sub">Your journey, in real time.</p>
        <div className="rule" />
        <div className="field">
          <label htmlFor="pw">Owner password</label>
          <input
            id="pw"
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            autoFocus
          />
        </div>
        {error && <p className="error">{error}</p>}
        <button className="btn btn-primary" disabled={busy || !password}>
          {busy ? 'Signing in…' : 'Enter'}
        </button>
      </form>
    </main>
  )
}
