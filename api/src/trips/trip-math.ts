import { TrackPoint } from '../types';

const EARTH_RADIUS_KM = 6371;

/** Great-circle distance between two coordinates, in kilometres. */
export function haversineKm(a: { lat: number; lng: number }, b: { lat: number; lng: number }): number {
  const toRad = (d: number) => (d * Math.PI) / 180;
  const dLat = toRad(b.lat - a.lat);
  const dLng = toRad(b.lng - a.lng);
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(toRad(a.lat)) * Math.cos(toRad(b.lat)) * Math.sin(dLng / 2) ** 2;
  return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(h));
}

/** Distance and duration of a track. Points are sorted by time first. */
export function computeTripStats(points: TrackPoint[]): { distanceKm: number; durationMin: number } {
  if (points.length < 2) return { distanceKm: 0, durationMin: 0 };
  const sorted = [...points].sort((a, b) => a.ts - b.ts);
  let distanceKm = 0;
  let prev = sorted[0];
  for (let i = 1; i < sorted.length; i++) {
    const step = haversineKm(prev, sorted[i]);
    // ignore GPS jumps that would mean > 250 km/h; keep measuring from the last good point
    const hours = (sorted[i].ts - prev.ts) / 3_600_000;
    if (hours > 0 && step / hours > 250) continue;
    distanceKm += step;
    prev = sorted[i];
  }
  const durationMin = (sorted[sorted.length - 1].ts - sorted[0].ts) / 60_000;
  return { distanceKm: round(distanceKm, 2), durationMin: round(durationMin, 1) };
}

function round(n: number, digits: number): number {
  const f = 10 ** digits;
  return Math.round(n * f) / f;
}
