export interface LiveResponse {
  online: boolean
  lastSeen: number | null
  snapshot: {
    ts: number
    location?: { lat: number; lng: number; speedKmh?: number; bearing?: number }
    media?: { title: string; artist: string; album?: string; artUrl?: string; state: 'playing' | 'paused' | 'stopped'; app?: string }
    nav?: {
      active: boolean
      app?: string
      nextTurn?: string
      distanceToTurn?: string
      eta?: string
      remainingDistance?: string
      remainingTime?: string
    }
    destination?: { name: string; lat?: number; lng?: number }
  } | null
  artDataUrl: string | null
  trip: { id: string; startTs: number; distanceKm: number } | null
  track: [number, number][]
}

const TOKEN_KEY = 'drivesync.token'

export const auth = {
  get token() {
    return localStorage.getItem(TOKEN_KEY)
  },
  set(token: string | null) {
    if (token) localStorage.setItem(TOKEN_KEY, token)
    else localStorage.removeItem(TOKEN_KEY)
  },
}

export class UnauthorizedError extends Error {}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(`/api${path}`, {
    ...init,
    headers: {
      'content-type': 'application/json',
      ...(auth.token ? { authorization: `Bearer ${auth.token}` } : {}),
      ...init.headers,
    },
  })
  if (res.status === 401) throw new UnauthorizedError('Unauthorized')
  if (!res.ok) throw new Error(`Request failed (${res.status})`)
  return res.json() as Promise<T>
}

export const api = {
  login: (password: string) =>
    request<{ token: string }>('/auth/login', { method: 'POST', body: JSON.stringify({ password }) }),
  live: () => request<LiveResponse>('/live'),
  pairCode: () => request<{ code: string; expiresAt: number }>('/devices/pair-code', { method: 'POST' }),
}
