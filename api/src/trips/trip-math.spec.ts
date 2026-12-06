import { computeTripStats, haversineKm } from './trip-math';

describe('trip math', () => {
  it('computes great-circle distance', () => {
    // Lahore to Islamabad is about 270 km in a straight line
    expect(haversineKm({ lat: 31.5204, lng: 74.3587 }, { lat: 33.6844, lng: 73.0479 })).toBeCloseTo(270, -1);
  });

  it('returns zero for fewer than two points', () => {
    expect(computeTripStats([{ ts: 1, lat: 0, lng: 0 }])).toEqual({ distanceKm: 0, durationMin: 0 });
  });

  it('sums distance and ignores GPS jumps', () => {
    const t = 1_700_000_000_000;
    const stats = computeTripStats([
      { ts: t + 120_000, lat: 31.52, lng: 74.36 }, // unsorted on purpose
      { ts: t, lat: 31.5, lng: 74.36 },
      { ts: t + 60_000, lat: 31.51, lng: 74.36 },
      { ts: t + 61_000, lat: 35.0, lng: 74.36 }, // impossible jump
    ]);
    expect(stats.distanceKm).toBeGreaterThan(2.1);
    expect(stats.distanceKm).toBeLessThan(2.3);
    expect(stats.durationMin).toBe(2);
  });
});
