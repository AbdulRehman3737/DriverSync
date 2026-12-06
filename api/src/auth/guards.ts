import { CanActivate, ExecutionContext, Injectable, UnauthorizedException } from '@nestjs/common';
import { AuthService } from './auth.service';
import { DevicesService } from '../devices/devices.service';

function bearer(ctx: ExecutionContext): string | undefined {
  const h = ctx.switchToHttp().getRequest().headers?.authorization as string | undefined;
  return h?.startsWith('Bearer ') ? h.slice(7) : undefined;
}

/** Allows only the logged-in owner (dashboard JWT). */
@Injectable()
export class OwnerGuard implements CanActivate {
  constructor(private readonly auth: AuthService) {}
  canActivate(ctx: ExecutionContext): boolean {
    const token = bearer(ctx);
    if (!token || !this.auth.verifyOwnerToken(token)) throw new UnauthorizedException();
    return true;
  }
}

/** Allows only a paired phone (device token). */
@Injectable()
export class DeviceGuard implements CanActivate {
  constructor(private readonly devices: DevicesService) {}
  async canActivate(ctx: ExecutionContext): Promise<boolean> {
    const token = bearer(ctx);
    const deviceId = token ? await this.devices.verifyToken(token) : undefined;
    if (!deviceId) throw new UnauthorizedException();
    ctx.switchToHttp().getRequest().deviceId = deviceId;
    return true;
  }
}
