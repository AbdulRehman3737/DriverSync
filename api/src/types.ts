/** One reading sent by the phone app (roughly every 5 seconds while driving). */
export interface Snapshot {
  /** epoch milliseconds when the phone took the reading */
  ts: number;
  location?: {
    lat: number;
    lng: number;
    speedKmh?: number;
    bearing?: number;
    accuracyM?: number;
  };
  media?: {
    title: string;
    artist: string;
    album?: string;
    state: 'playing' | 'paused' | 'stopped';
    app?: string;
    /** small JPEG data URL, sent only when the track changes */
    artDataUrl?: string;
    /** public high-resolution cover (Spotify CDN only) */
    artUrl?: string;
  };
  nav?: {
    active: boolean;
    app?: string;
    nextTurn?: string;
    distanceToTurn?: string;
    eta?: string;
    remainingDistance?: string;
    remainingTime?: string;
  };
  /** destination chosen in the app when the trip was started from it */
  destination?: { name: string; lat?: number; lng?: number };
}

export interface LiveState {
  snapshot: Snapshot;
  /** epoch ms of the newest snapshot (used to ignore out-of-order data) */
  ts: number;
  /** server clock when data last arrived (phone clocks can be off, so online/last seen use this) */
  receivedAt?: number;
  artDataUrl?: string;
  currentTripId?: string;
  tripStartTs?: number;
  lastActiveTs?: number;
  tripDistanceKm?: number;
  lastPoint?: { lat: number; lng: number; ts: number };
}

export interface TrackPoint {
  ts: number;
  lat: number;
  lng: number;
  speedKmh?: number;
}

export interface TripSummary {
  tripId: string;
  startTs: number;
  endTs?: number;
  distanceKm: number;
  durationMin: number;
  destination?: string;
  songs?: string[];
  status: 'open' | 'closed';
  aiSummary?: string;
}
