import { Module } from '@nestjs/common';
import { ServeStaticModule } from '@nestjs/serve-static';
import { DynamoDBDocumentClient } from '@aws-sdk/lib-dynamodb';
import { existsSync } from 'fs';
import { AuthService } from './auth/auth.service';
import { DeviceGuard, OwnerGuard } from './auth/guards';
import { config } from './config';
import { AuthController, DevicesController, HealthController, LiveController, TelemetryController } from './controllers';
import { DevicesService } from './devices/devices.service';
import { createDocClient, StoreService } from './store/store.service';
import { TelemetryService } from './telemetry/telemetry.service';
import { TripService } from './trips/trip.service';

const staticModules = existsSync(config.publicDir)
  ? [ServeStaticModule.forRoot({ rootPath: config.publicDir, exclude: ['/api/{*path}'] })]
  : [];

@Module({
  imports: [...staticModules],
  controllers: [HealthController, AuthController, DevicesController, TelemetryController, LiveController],
  providers: [
    { provide: DynamoDBDocumentClient, useFactory: createDocClient },
    StoreService,
    AuthService,
    DevicesService,
    TripService,
    TelemetryService,
    OwnerGuard,
    DeviceGuard,
  ],
})
export class AppModule {}
