import { Body, Controller, Get, HttpCode, Param, Post, UseGuards } from '@nestjs/common';
import { AuthService } from './auth/auth.service';
import { DeviceGuard, OwnerGuard } from './auth/guards';
import { config } from './config';
import { DevicesService } from './devices/devices.service';
import { StoreService } from './store/store.service';
import { TelemetryService } from './telemetry/telemetry.service';
import { TripService } from './trips/trip.service';

@Controller('api')
export class HealthController {
  @Get('health')
  health() {
    return { ok: true, time: Date.now() };
  }
}

@Controller('api/auth')
export class AuthController {
  constructor(private readonly auth: AuthService) {}

  @Post('login')
  @HttpCode(200)
  login(@Body() body: { password?: unknown }) {
    return this.auth.login(body?.password);
  }
}

@Controller('api/devices')
export class DevicesController {
  constructor(private readonly devices: DevicesService) {}

  @Post('pair-code')
  @UseGuards(OwnerGuard)
  pairCode() {
    return this.devices.createPairCode();
  }

  @Post('pair')
  @HttpCode(200)
  pair(@Body() body: { code?: unknown; deviceName?: unknown }) {
    return this.devices.pair(body?.code, body?.deviceName);
  }
}

@Controller('api/telemetry')
export class TelemetryController {
  constructor(private readonly telemetry: TelemetryService) {}

  @Post()
  @HttpCode(200)
  @UseGuards(DeviceGuard)
  ingest(@Body() body: { snapshots?: unknown }) {
    return this.telemetry.ingest(body?.snapshots);
  }
}

@Controller('api')
@UseGuards(OwnerGuard)
export class LiveController {
  constructor(
    private readonly store: StoreService,
    private readonly trips: TripService,
  ) {}

  /** Everything the dashboard needs for the live screen. */
  @Get('live')
  async live() {
    const live = await this.store.getLive();
    if (!live) return { online: false, lastSeen: null, snapshot: null, trip: null, track: [] };
    const now = Date.now();
    // close an idle trip even if the phone stopped sending (e.g. the car was switched off)
    if (live.currentTripId && live.lastActiveTs && now - live.lastActiveTs > config.tripIdleCloseMs) {
      await this.trips.closeTrip(live, live.lastActiveTs);
      await this.store.putLive(live);
    }
    const track = live.currentTripId ? await this.store.getPoints(live.currentTripId) : [];
    return {
      online: now - (live.receivedAt ?? live.ts) < config.offlineAfterMs,
      lastSeen: live.receivedAt ?? live.ts,
      snapshot: live.snapshot,
      artDataUrl: live.artDataUrl ?? null,
      trip: live.currentTripId
        ? { id: live.currentTripId, startTs: live.tripStartTs, distanceKm: Math.round((live.tripDistanceKm ?? 0) * 100) / 100 }
        : null,
      track: track.map((p) => [p.lat, p.lng]),
    };
  }

  @Get('trips')
  listTrips() {
    return this.store.listTrips();
  }

  @Get('trips/:id/points')
  points(@Param('id') id: string) {
    return this.store.getPoints(id.replace(/[^0-9a-f-]/gi, '').slice(0, 36));
  }
}
