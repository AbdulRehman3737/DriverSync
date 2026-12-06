import { useEffect, useState } from 'react'
import { api } from './api'

export default function PairDialog({ onClose }: { onClose: () => void }) {
  const [code, setCode] = useState<{ code: string; expiresAt: number } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [, tick] = useState(0)

  useEffect(() => {
    api.pairCode().then(setCode, () => setError('Could not create a pairing code.'))
  }, [])

  useEffect(() => {
    const t = window.setInterval(() => tick((n) => n + 1), 1000)
    const esc = (e: KeyboardEvent) => e.key === 'Escape' && onClose()
    window.addEventListener('keydown', esc)
    return () => {
      window.clearInterval(t)
      window.removeEventListener('keydown', esc)
    }
  }, [onClose])

  const left = code ? Math.max(0, Math.round((code.expiresAt - Date.now()) / 1000)) : 0

  return (
    <div className="overlay" onClick={onClose}>
      <div className="card dialog" role="dialog" aria-modal="true" aria-labelledby="pair-title" onClick={(e) => e.stopPropagation()}>
        <h2 id="pair-title" className="dialog-title">Pair your phone</h2>
        <p>Open DriveSync on the phone, then enter this server address and the code below.</p>
        <div className="server">{window.location.origin}</div>
        {error && <p className="error">{error}</p>}
        {code && (
          <>
            <div className="code">{left > 0 ? code.code : '— — —'}</div>
            <p className="small">
              {left > 0
                ? `Expires in ${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}. Works once.`
                : 'Expired. Close and try again.'}
            </p>
          </>
        )}
        <button className="btn btn-primary" onClick={onClose}>
          Done
        </button>
      </div>
    </div>
  )
}
