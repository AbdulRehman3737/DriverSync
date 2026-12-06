import { Injectable } from '@nestjs/common';
import { randomUUID } from 'crypto';
import { config } from '../config';
import { StoreService } from '../store/store.service';
import { LiveState, Snapshot, TripSummary } from '../types';
import { computeTripStats, haversineKm } from './trip-math';

const MOVING_KMH = 10;

/** Decides when trips start and end, and keeps the trip index up to date. */
@Injectable()
export class TripService {
  constructor(private readonly store: StoreService) {}

  /** A snapshot counts as "active driving" when the car moves or navigation is running. */
  isActive(s: Snapshot): boolean {
    return (s.location?.speedKmh ?? 0) >= MOVING_KMH || s.nav?.active === true;
  }

  /**
   * Updates trip fields on the live state for one snapshot (mutates `live`).
   * Returns the trip id the snapshot belongs to, if any.
   */
  async apply(live: LiveState, s: Snapshot): Promise<string | undefined> {
    // close a trip that has been idle for too long before looking at the new snapshot
    if (live.currentTripId && live.lastActiveTs && s.ts - live.lastActiveTs > config.tripIdleCloseMs) {
      await this.closeTrip(live, live.lastActiveTs);
    }

    if (this.isActive(s)) {
      if (!live.currentTripId) {
        live.currentTripId = randomUUID();
        live.tripStartTs = s.ts;
        live.tripDistanceKm = 0;
        live.lastPoint = undefined;
        await this.store.putTrip({
          tripId: live.currentTripId,
          startTs: s.ts,
          distanceKm: 0,
          durationMin: 0,
          destination: s.destination?.name,
          status: 'open',
        });
      }
      live.lastActiveTs = s.ts;
    }

    if (live.currentTripId && s.location) {
      const p = { lat: s.location.lat, lng: s.location.lng, ts: s.ts };
      if (!live.lastPoint) {
        live.lastPoint = p;
      } else if (s.ts > live.lastPoint.ts) {
        const step = haversineKm(live.lastPoint, p);
        const hours = (s.ts - live.lastPoint.ts) / 3_600_000;
        // a GPS jump (> 250 km/h) is ignored and does not become the new reference point
        if (step / hours <= 250) {
          live.tripDistanceKm = (live.tripDistanceKm ?? 0) + step;
          live.lastPoint = p;
        }
      }
    }
    return live.currentTripId;
  }

  /** Closes the current trip: computes final stats from stored points and saves the summary. */
  async closeTrip(live: LiveState, endTs: number): Promise<TripSummary | undefined> {
    const tripId = live.currentTripId;
    const startTs = live.tripStartTs;
    if (!tripId || startTs === undefined) return undefined;
    const points = await this.store.getPoints(tripId);
    const stats = computeTripStats(points);
    const summary: TripSummary = {
      tripId,
      startTs,
      endTs,
      distanceKm: stats.distanceKm,
      durationMin: Math.round(((endTs - startTs) / 60_000) * 10) / 10,
      destination: live.snapshot?.destination?.name,
      status: 'closed',
    };
    await this.store.putTrip(summary);
    live.currentTripId = undefined;
    live.tripStartTs = undefined;
    live.lastActiveTs = undefined;
    live.tripDistanceKm = undefined;
    live.lastPoint = undefined;
    return summary;
  }
}
