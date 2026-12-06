#!/usr/bin/env node
// Replays a fake drive (Spotify + Google Maps + GPS) against the DriveSync API,
// so the dashboard can be tested without the car.
//
//   node tools/simulate-drive.mjs [--url http://localhost:3000] [--password <owner password>] [--interval 2]
//
// The password defaults to DRIVESYNC_PASSWORD, or the "Dashboard login password" comment in api/.env.

import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const args = Object.fromEntries(
  process.argv.slice(2).reduce((acc, a, i, all) => (a.startsWith('--') ? [...acc, [a.slice(2), all[i + 1]]] : acc), []),
)
const BASE = (args.url ?? 'http://localhost:3000').replace(/\/$/, '')
const INTERVAL_S = Number(args.interval ?? 2)

function devPassword() {
  if (args.password) return args.password
  if (process.env.DRIVESYNC_PASSWORD) return process.env.DRIVESYNC_PASSWORD
  try {
    const env = readFileSync(join(dirname(fileURLToPath(import.meta.url)), '../api/.env'), 'utf8')
    return env.match(/Dashboard login password: (\S+)/)?.[1]
  } catch {
    return undefined
  }
}

async function post(path, body, token) {
  const res = await fetch(`${BASE}/api${path}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(body ?? {}),
  })
  if (!res.ok) throw new Error(`${path} -> ${res.status} ${await res.text()}`)
  return res.json()
}

// A drive across Lahore: Liberty Market -> Canal Road -> UMT, Johar Town.
const ROUTE = [
  [31.5106, 74.3441], [31.5052, 74.3383], [31.4986, 74.3325], [31.4921, 74.3262],
  [31.4857, 74.3191], [31.4801, 74.3112], [31.4752, 74.3031], [31.4712, 74.2949],
  [31.4688, 74.2861], [31.4673, 74.2788], [31.4666, 74.2721], [31.4656, 74.2665],
]
const STEPS = [
  { at: 0, turn: 'Head south on Main Blvd Gulberg', dist: '600 m' },
  { at: 0.2, turn: 'Turn right onto Canal Bank Rd', dist: '1.2 km' },
  { at: 0.55, turn: 'Keep left to stay on Canal Bank Rd', dist: '900 m' },
  { at: 0.8, turn: 'Turn left onto Johar Town Rd', dist: '400 m' },
  { at: 0.95, turn: 'UMT will be on the right', dist: '100 m' },
]
const SONGS = [
  { title: 'Midnight Highway', artist: 'The Night Drivers', album: 'Open Road', color: '#f97316' },
  { title: 'Canal Lights', artist: 'Lahore Lofi', album: 'City Loops', color: '#a855f7' },
  { title: 'Cruise Control', artist: 'Sunset Avenue', album: 'Weekend', color: '#22c55e' },
]

const art = (s) =>
  'data:image/svg+xml;base64,' +
  Buffer.from(
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><rect width="100" height="100" fill="${s.color}"/><circle cx="50" cy="50" r="28" fill="#0b1120"/><circle cx="50" cy="50" r="6" fill="${s.color}"/></svg>`,
  ).toString('base64')

const lerp = (a, b, t) => a + (b - a) * t
const toRad = (d) => (d * Math.PI) / 180
function bearing([lat1, lng1], [lat2, lng2]) {
  const y = Math.sin(toRad(lng2 - lng1)) * Math.cos(toRad(lat2))
  const x = Math.cos(toRad(lat1)) * Math.sin(toRad(lat2)) - Math.sin(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.cos(toRad(lng2 - lng1))
  return ((Math.atan2(y, x) * 180) / Math.PI + 360) % 360
}

async function main() {
  const password = devPassword()
  if (!password) throw new Error('No owner password: pass --password or set DRIVESYNC_PASSWORD')
  const { token: owner } = await post('/auth/login', { password })
  const { code } = await post('/devices/pair-code', {}, owner)
  const { token: device } = await post('/devices/pair', { code, deviceName: 'Simulator' })
  console.log(`Paired simulator. Driving every ${INTERVAL_S}s against ${BASE} (Ctrl+C to stop)`)

  const totalTicks = 60
  const startedAt = Date.now()
  for (let tick = 0; tick <= totalTicks; tick++) {
    const progress = tick / totalTicks
    const seg = Math.min(ROUTE.length - 2, Math.floor(progress * (ROUTE.length - 1)))
    const t = progress * (ROUTE.length - 1) - seg
    const a = ROUTE[seg]
    const b = ROUTE[seg + 1]
    const lat = lerp(a[0], b[0], t)
    const lng = lerp(a[1], b[1], t)
    const step = [...STEPS].reverse().find((s) => progress >= s.at)
    const song = SONGS[Math.floor(tick / 20) % SONGS.length]
    const arrived = tick === totalTicks
    const minutesLeft = Math.max(0, Math.round((1 - progress) * 14))
    const eta = new Date(startedAt + 14 * 60_000).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })

    const snapshot = {
      ts: Date.now(),
      location: { lat, lng, speedKmh: arrived ? 0 : 35 + Math.round(Math.random() * 20), bearing: bearing(a, b), accuracyM: 5 },
      media: {
        title: song.title,
        artist: song.artist,
        album: song.album,
        state: 'playing',
        app: 'com.spotify.music',
        ...(tick % 20 === 0 ? { artDataUrl: art(song) } : {}),
      },
      nav: arrived
        ? { active: false, app: 'com.google.android.apps.maps' }
        : {
            active: true,
            app: 'com.google.android.apps.maps',
            nextTurn: step.turn,
            distanceToTurn: step.dist,
            eta,
            remainingDistance: `${((1 - progress) * 8.4).toFixed(1)} km`,
            remainingTime: `${minutesLeft} min`,
          },
      destination: { name: 'UMT, Johar Town', lat: 31.4656, lng: 74.2665 },
    }
    const r = await post('/telemetry', { snapshots: [snapshot] }, device)
    process.stdout.write(`\r${String(Math.round(progress * 100)).padStart(3)}%  ${song.title.padEnd(18)} ${step.turn.padEnd(40)} ${JSON.stringify(r)}`)
    if (!arrived) await new Promise((res) => setTimeout(res, INTERVAL_S * 1000))
  }
  console.log('\nArrived. The trip closes after 5 minutes parked; the dashboard shows Offline after 2 minutes.')
}

main().catch((e) => {
  console.error(e.message)
  process.exit(1)
})
