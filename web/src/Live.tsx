import { useEffect, useRef, useState, type CSSProperties } from 'react'
import L from 'leaflet'
import { MapContainer, Marker, Polyline, TileLayer, useMap } from 'react-leaflet'
import { api, UnauthorizedError, type LiveResponse } from './api'
import PairDialog from './PairDialog'
import { useArtTint } from './useArtTint'
import { useRoute, type Route } from './useRoute'

const POLL_MS = 5000
const DEFAULT_CENTER: [number, number] = [31.4697, 74.2728] // Lahore

const carIcon = (bearing = 0) =>
  L.divIcon({
    className: 'car-icon',
    html: `<div class="car-pulse"></div><div class="car-dot" style="transform: rotate(${bearing}deg)"><svg viewBox="0 0 24 24" width="22" height="22"><path d="M12 4.5l5.5 13-5.5-3.2-5.5 3.2z" fill="#0c0b0a"/></svg></div>`,
    iconSize: [44, 44],
    iconAnchor: [22, 22],
  })

const destIcon = L.divIcon({
  className: 'dest-icon',
  html: '<div class="dest-pin"><span></span></div>',
  iconSize: [30, 40],
  iconAnchor: [15, 38],
})

/**
 * Keeps the map useful: shows the whole route when a new one arrives,
 * then only moves when the car is about to leave the view (or follows it when there is no route).
 */
function MapCamera({ lat, lng, route }: { lat?: number; lng?: number; route: Route | null }) {
  const map = useMap()
  const first = useRef(true)
  const framedFor = useRef('')
  const routeKey = route?.to ?? ''
  const pathRef = useRef<[number, number][]>([])
  pathRef.current = route?.path ?? []

  useEffect(() => {
    if (lat === undefined || lng === undefined) return
    if (routeKey && framedFor.current !== routeKey) {
      // a new route: frame all of it at once (an animated zoom would be cut short by the next car update)
      framedFor.current = routeKey
      map.fitBounds(L.latLngBounds([...pathRef.current, [lat, lng]]), { padding: [56, 56], maxZoom: 16, animate: false })
    } else if (first.current) {
      map.setView([lat, lng], 15, { animate: false })
    } else if (routeKey) {
      if (!map.getBounds().pad(-0.15).contains([lat, lng])) map.panTo([lat, lng], { animate: true })
    } else {
      map.panTo([lat, lng], { animate: true })
    }
    if (!routeKey) framedFor.current = ''
    first.current = false
  }, [map, lat, lng, routeKey])
  return null
}

function ago(ts: number | null) {
  if (!ts) return 'never'
  const s = Math.max(0, Math.round((Date.now() - ts) / 1000))
  if (s < 5) return 'just now'
  if (s < 60) return `${s}s ago`
  if (s < 3600) return `${Math.round(s / 60)} min ago`
  return new Date(ts).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })
}

/** One clock style everywhere: "2:38 pm". */
function clock(text: string) {
  return text.replace(/\s*([AaPp])\.?\s?[Mm]\.?/, (_, ap: string) => ` ${ap.toLowerCase()}m`)
}

function km(v: number) {
  return v < 1 ? `${Math.round(v * 1000 / 10) * 10} m` : `${v.toFixed(1)} km`
}

function minutes(v: number) {
  const m = Math.max(1, Math.round(v))
  return m < 60 ? `${m} min` : `${Math.floor(m / 60)} h ${m % 60} min`
}

function appName(pkg?: string) {
  if (!pkg) return ''
  if (pkg.includes('spotify')) return 'Spotify'
  if (pkg.includes('apps.maps')) return 'Google Maps'
  return pkg
}

export default function Live({ onSignOut }: { onSignOut: () => void }) {
  const [data, setData] = useState<LiveResponse | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [pairing, setPairing] = useState(false)
  const [, tick] = useState(0)

  useEffect(() => {
    let stop = false
    let timer: number | undefined
    async function poll() {
      try {
        const d = await api.live()
        if (!stop) {
          setData(d)
          setError(null)
        }
      } catch (e) {
        if (e instanceof UnauthorizedError) return onSignOut()
        if (!stop) setError('Connection to the server lost. Retrying…')
      }
      if (!stop) timer = window.setTimeout(poll, POLL_MS)
    }
    poll()
    const clock = window.setInterval(() => tick((n) => n + 1), 1000)
    return () => {
      stop = true
      window.clearTimeout(timer)
      window.clearInterval(clock)
    }
  }, [onSignOut])

  const snap = data?.snapshot
  const loc = snap?.location
  const media = snap?.media
  const nav = snap?.nav
  const artSmall = media ? data?.artDataUrl ?? null : null
  // Spotify's 640 px cover when the phone provides it, else the 300 px image sent by the phone
  const art = media?.artUrl ?? artSmall
  const tint = useArtTint(artSmall)
  const playing = media?.state === 'playing'
  const dest = snap?.destination
  const destPoint = nav?.active && dest?.lat != null && dest?.lng != null ? { lat: dest.lat, lng: dest.lng } : undefined
  const route = useRoute(loc ? { lat: loc.lat, lng: loc.lng } : undefined, destPoint)

  return (
    <div className="app" style={{ '--tint': tint } as CSSProperties}>
      <div className="ambient" aria-hidden="true">
        {art && <img key={art} src={art} alt="" />}
      </div>

      <header className="topbar">
        <div className="wordmark">
          <span className="wordmark-mark" aria-hidden="true">◆</span>
          DriveSync
        </div>
        <div className="topbar-actions">
          <span className={`status ${data?.online ? 'is-online' : 'is-offline'}`}>
            <span className="status-dot" />
            <span>{data?.online ? 'Online' : 'Offline'}</span>
            <span className="status-sep" aria-hidden="true">·</span>
            <span className="status-seen">{ago(data?.lastSeen ?? null)}</span>
          </span>
          <button className="btn btn-ghost" onClick={() => setPairing(true)}>
            Pair phone
          </button>
          <button className="btn btn-quiet" onClick={onSignOut}>
            Sign out
          </button>
        </div>
      </header>

      {error && <div className="banner">{error}</div>}

      <main className="grid">
        <section className="stage" aria-label="Now playing">
          <div className="art-frame">
            {art ? (
              <img key={art} className="art" src={art} alt={media ? `${media.title} album art` : ''} />
            ) : (
              <div className="art art-empty" aria-hidden="true">
                <div className="record">
                  <div className="record-label" />
                </div>
              </div>
            )}
          </div>

          <div className="track">
            <div className="eyebrow">
              {playing && (
                <span className="bars" aria-hidden="true">
                  <i />
                  <i />
                  <i />
                </span>
              )}
              {media ? (
                <>
                  {playing ? 'Now playing' : media.state === 'paused' ? 'Paused' : 'Stopped'}
                  {media.app && <span className="eyebrow-dim"> · {appName(media.app)}</span>}
                </>
              ) : (
                'Silence'
              )}
            </div>
            <h1 className="track-title">{media ? media.title : 'Nothing playing'}</h1>
            <p className="track-artist">{media ? media.artist : 'Play something on Spotify and it will appear here.'}</p>
            {media?.album && media.album !== media.title && <p className="track-album">{media.album}</p>}
          </div>
        </section>

        <section className="side">
          <div className="card map-card">
            <MapContainer center={loc ? [loc.lat, loc.lng] : DEFAULT_CENTER} zoom={13} className="map" zoomControl={false}>
              <TileLayer
                attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
                url="https://tile.openstreetmap.org/{z}/{x}/{y}.png"
                maxZoom={19}
              />
              {route && (
                <>
                  {/* the road ahead: soft halo under a fine ivory line */}
                  <Polyline positions={route.path} pathOptions={{ color: '#f3ede2', weight: 9, opacity: 0.1, lineCap: 'round', lineJoin: 'round' }} />
                  <Polyline positions={route.path} pathOptions={{ color: '#f3ede2', weight: 3, opacity: 0.85, dashArray: '1 7', lineCap: 'round' }} />
                </>
              )}
              {data && data.track.length > 1 && (
                <Polyline positions={data.track} pathOptions={{ color: '#c9a96e', weight: 4, opacity: 0.95, lineCap: 'round', lineJoin: 'round' }} />
              )}
              {destPoint && <Marker position={[destPoint.lat, destPoint.lng]} icon={destIcon} />}
              {loc && <Marker position={[loc.lat, loc.lng]} icon={carIcon(loc.bearing)} />}
              <MapCamera lat={loc?.lat} lng={loc?.lng} route={route} />
            </MapContainer>
            {loc?.speedKmh != null && (
              <div className="speed-chip">
                <span className="speed-value">{Math.round(loc.speedKmh)}</span>
                <span className="speed-unit">km/h</span>
              </div>
            )}
            {data && !data.lastSeen && <div className="map-empty">Pair your phone and start a drive.</div>}
          </div>

          <div className="card nav-card">
            <div className="eyebrow">
              Navigation
              {nav?.active && nav.app && <span className="eyebrow-dim"> · {appName(nav.app)}</span>}
            </div>
            {nav?.active ? (
              <>
                {snap?.destination && <div className="destination">To {snap.destination.name}</div>}
                <div className="turn">
                  <span className="turn-text">{nav.nextTurn ?? 'Follow the route'}</span>
                  {nav.distanceToTurn && <span className="turn-dist">in {nav.distanceToTurn}</span>}
                </div>
                <div className="figures">
                  <Figure label="Arrival" value={nav.eta ? clock(nav.eta) : undefined} />
                  {/* newer Google Maps versions show these only as a progress bar, so hide them when absent */}
                  {(nav.remainingDistance || route) && (
                    <Figure label="Remaining" value={nav.remainingDistance ?? (route ? km(route.distanceKm) : undefined)} />
                  )}
                  {(nav.remainingTime || route) && (
                    <Figure label="Time left" value={nav.remainingTime ?? (route ? minutes(route.durationMin) : undefined)} />
                  )}
                </div>
              </>
            ) : (
              <p className="idle">No route in progress.</p>
            )}
          </div>

          <div className="card trip-card">
            <div className="eyebrow">Journey</div>
            {data?.trip ? (
              <div className="figures">
                <Figure label="Distance" value={`${data.trip.distanceKm.toFixed(1)} km`} />
                <Figure
                  label="Since"
                  value={clock(new Date(data.trip.startTs).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }))}
                />
                <Figure label="Duration" value={`${Math.max(0, Math.round((Date.now() - data.trip.startTs) / 60000))} min`} />
              </div>
            ) : (
              <p className="idle">Parked.</p>
            )}
          </div>
        </section>
      </main>

      {pairing && <PairDialog onClose={() => setPairing(false)} />}
    </div>
  )
}

function Figure({ label, value }: { label: string; value?: string }) {
  return (
    <div className="figure">
      <span className="figure-label">{label}</span>
      <span className="figure-value">{value ?? '—'}</span>
    </div>
  )
}
