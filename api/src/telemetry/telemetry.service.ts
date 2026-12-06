import { BadRequestException, Injectable } from '@nestjs/common';
import { StoreService } from '../store/store.service';
import { TripService } from '../trips/trip.service';
import { LiveState, Snapshot } from '../types';

const MAX_BATCH = 500;
const MAX_ART_BYTES = 200_000; // 512 px JPEG; the live item stays well under DynamoDB's 400 KB

@Injectable()
export class TelemetryService {
  constructor(
    private readonly store: StoreService,
    private readonly trips: TripService,
  ) {}

  /**
   * Stores a batch of snapshots from the phone (sorted oldest first).
   * - live state is updated only by snapshots newer than the stored one
   * - every snapshot with a location inside a trip becomes a track point
   */
  async ingest(raw: unknown): Promise<{ accepted: number; ignored: number }> {
    if (!Array.isArray(raw) || raw.length === 0) throw new BadRequestException('snapshots must be a non-empty array');
    if (raw.length > MAX_BATCH) throw new BadRequestException(`at most ${MAX_BATCH} snapshots per request`);

    const snapshots = raw.map(sanitize).filter((s): s is Snapshot => s !== null).sort((a, b) => a.ts - b.ts);
    let live: LiveState | undefined = await this.store.getLive();
    let accepted = 0;
    let ignored = raw.length - snapshots.length;
    let changed = false;

    for (const s of snapshots) {
      if (live && s.ts <= live.ts) {
        ignored++;
        continue; // out of order or duplicate: never overwrite newer live state
      }
      if (!live) live = { snapshot: s, ts: s.ts };
      const tripId = await this.trips.apply(live, s);
      if (tripId && s.location) {
        await this.store.putPoint(tripId, {
          ts: s.ts,
          lat: s.location.lat,
          lng: s.location.lng,
          speedKmh: s.location.speedKmh,
        });
      }
      if (!s.media) live.artDataUrl = undefined; // nothing playing: drop the old album art
      else if (s.media.artDataUrl) live.artDataUrl = s.media.artDataUrl;
      else if (!(live.snapshot.media && sameTrack(live.snapshot.media, s.media))) live.artDataUrl = undefined;
      const media = s.media ? { ...s.media, artDataUrl: undefined } : undefined;
      live.snapshot = { ...s, media, destination: s.destination ?? live.snapshot.destination };
      if (!s.nav?.active && !live.currentTripId) live.snapshot.destination = undefined;
      live.ts = s.ts;
      accepted++;
      changed = true;
    }

    if (changed && live) {
      live.receivedAt = Date.now();
      await this.store.putLive(live);
    }
    return { accepted, ignored };
  }
}

function sameTrack(a: { title: string; artist: string }, b: { title: string; artist: string }) {
  return a.title === b.title && a.artist === b.artist;
}

function str(v: unknown, max = 200): string | undefined {
  return typeof v === 'string' && v.length > 0 ? v.slice(0, max) : undefined;
}

function num(v: unknown): number | undefined {
  return typeof v === 'number' && Number.isFinite(v) ? v : undefined;
}

/** Validates one snapshot from an untrusted client. Returns null if unusable. */
export function sanitize(input: any): Snapshot | null {
  if (!input || typeof input !== 'object') return null;
  const ts = num(input.ts);
  if (ts === undefined || ts < 1_600_000_000_000 || ts > Date.now() + 5 * 60_000) return null;
  const s: Snapshot = { ts };

  const loc = input.location;
  const lat = num(loc?.lat);
  const lng = num(loc?.lng);
  if (lat !== undefined && lng !== undefined && Math.abs(lat) <= 90 && Math.abs(lng) <= 180) {
    s.location = { lat, lng, speedKmh: num(loc.speedKmh), bearing: num(loc.bearing), accuracyM: num(loc.accuracyM) };
  }

  const m = input.media;
  if (m && typeof m === 'object' && str(m.title)) {
    const state = ['playing', 'paused', 'stopped'].includes(m.state) ? m.state : 'stopped';
    // reject oversized art instead of truncating it (a cut-off data URL is a broken image)
    const art = typeof m.artDataUrl === 'string' && m.artDataUrl.length <= MAX_ART_BYTES ? m.artDataUrl : undefined;
    s.media = {
      title: str(m.title)!,
      artist: str(m.artist) ?? 'Unknown artist',
      album: str(m.album),
      state,
      app: str(m.app, 80),
      artDataUrl: art && art.startsWith('data:image/') ? art : undefined,
      // only Spotify's image CDN is allowed, so the dashboard never loads arbitrary URLs
      artUrl: typeof m.artUrl === 'string' && /^https:\/\/i\.scdn\.co\/image\/[A-Za-z0-9]{10,64}$/.test(m.artUrl) ? m.artUrl : undefined,
    };
  }

  const n = input.nav;
  if (n && typeof n === 'object') {
    s.nav = {
      active: n.active === true,
      app: str(n.app, 80),
      nextTurn: str(n.nextTurn),
      distanceToTurn: str(n.distanceToTurn, 40),
      eta: str(n.eta, 40),
      remainingDistance: str(n.remainingDistance, 40),
      remainingTime: str(n.remainingTime, 40),
    };
  }

  const d = input.destination;
  if (d && typeof d === 'object' && str(d.name)) {
    s.destination = { name: str(d.name)!, lat: num(d.lat), lng: num(d.lng) };
  }
  return s;
}
