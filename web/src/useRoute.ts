import { useEffect, useRef, useState } from 'react'

export interface Route {
  /** [lat, lng] points along the road route */
  path: [number, number][]
  distanceKm: number
  durationMin: number
  /** where the route was asked for, to tell when it is out of date */
  to: string
}

type LatLng = { lat: number; lng: number }

// Free OpenStreetMap routing (OSRM). Asked rarely: on a new destination, or when the car leaves the route.
const OSRM = 'https://router.project-osrm.org/route/v1/driving'
const OFF_ROUTE_M = 250
const MIN_GAP_MS = 30_000

function metres(a: LatLng, b: LatLng) {
  const toRad = (d: number) => (d * Math.PI) / 180
  const x = toRad(b.lng - a.lng) * Math.cos(toRad((a.lat + b.lat) / 2))
  const y = toRad(b.lat - a.lat)
  return Math.sqrt(x * x + y * y) * 6_371_000
}

/** Distance from the car to the nearest route vertex (vertices are dense enough for this purpose). */
function distanceToPath(p: LatLng, path: [number, number][]) {
  let best = Infinity
  for (const [lat, lng] of path) best = Math.min(best, metres(p, { lat, lng }))
  return best
}

/** Road route from the car to the destination, plus what is left of it. */
export function useRoute(car: LatLng | undefined, dest: LatLng | undefined): Route | null {
  const [route, setRoute] = useState<Route | null>(null)
  const lastFetch = useRef(0)
  const inFlight = useRef(false)
  const destKey = dest ? `${dest.lat.toFixed(5)},${dest.lng.toFixed(5)}` : ''

  useEffect(() => {
    if (!car || !dest) {
      setRoute(null)
      return
    }
    const stale = !route || route.to !== destKey
    const offRoute = route && distanceToPath(car, route.path) > OFF_ROUTE_M
    const tooSoon = Date.now() - lastFetch.current < MIN_GAP_MS
    if (inFlight.current || (!stale && !offRoute) || (!stale && tooSoon)) return

    inFlight.current = true
    lastFetch.current = Date.now()
    const url = `${OSRM}/${car.lng},${car.lat};${dest.lng},${dest.lat}?overview=full&geometries=geojson`
    fetch(url)
      .then((r) => (r.ok ? r.json() : Promise.reject(r.status)))
      .then((j) => {
        const r = j.routes?.[0]
        if (!r) return
        setRoute({
          path: (r.geometry.coordinates as [number, number][]).map(([lng, lat]) => [lat, lng]),
          distanceKm: r.distance / 1000,
          durationMin: r.duration / 60,
          to: destKey,
        })
      })
      .catch(() => {
        /* routing is a nice-to-have: keep the last route and try again later */
      })
      .finally(() => {
        inFlight.current = false
      })
  }, [car?.lat, car?.lng, destKey]) // eslint-disable-line react-hooks/exhaustive-deps

  if (!route || !car) return route
  // trim the part already driven: start the line at the route point nearest the car
  let nearest = 0
  let best = Infinity
  route.path.forEach(([lat, lng], i) => {
    const d = metres(car, { lat, lng })
    if (d < best) {
      best = d
      nearest = i
    }
  })
  const ahead = route.path.slice(nearest)
  let leftM = 0
  for (let i = 1; i < ahead.length; i++) {
    leftM += metres({ lat: ahead[i - 1][0], lng: ahead[i - 1][1] }, { lat: ahead[i][0], lng: ahead[i][1] })
  }
  const share = route.distanceKm > 0 ? leftM / 1000 / route.distanceKm : 1
  return {
    ...route,
    path: [[car.lat, car.lng], ...ahead],
    distanceKm: leftM / 1000,
    durationMin: route.durationMin * share,
  }
}
