import { ExecutionContext, UnauthorizedException } from '@nestjs/common';
import * as jwt from 'jsonwebtoken';
import { config } from '../config';
import { AuthService } from './auth.service';
import { DeviceGuard, OwnerGuard } from './guards';
import { DevicesService } from '../devices/devices.service';

function ctx(authorization?: string) {
  const req: any = { headers: authorization ? { authorization } : {} };
  return { req, ctx: { switchToHttp: () => ({ getRequest: () => req }) } as unknown as ExecutionContext };
}

beforeAll(() => {
  config.jwtSecret = 'test-secret';
});

describe('OwnerGuard', () => {
  const guard = new OwnerGuard(new AuthService());
  it('accepts a valid owner token', () => {
    const token = jwt.sign({ role: 'owner' }, 'test-secret');
    expect(guard.canActivate(ctx(`Bearer ${token}`).ctx)).toBe(true);
  });
  it('rejects a missing, forged or non-owner token', () => {
    expect(() => guard.canActivate(ctx().ctx)).toThrow(UnauthorizedException);
    expect(() => guard.canActivate(ctx(`Bearer ${jwt.sign({ role: 'owner' }, 'wrong')}`).ctx)).toThrow(UnauthorizedException);
    expect(() => guard.canActivate(ctx(`Bearer ${jwt.sign({ role: 'device' }, 'test-secret')}`).ctx)).toThrow(UnauthorizedException);
  });
});

describe('DeviceGuard', () => {
  it('sets deviceId for a valid device token and rejects others', async () => {
    const devices = { verifyToken: async (t: string) => (t === 'good' ? 'dev-1' : undefined) } as unknown as DevicesService;
    const guard = new DeviceGuard(devices);
    const ok = ctx('Bearer good');
    await expect(guard.canActivate(ok.ctx)).resolves.toBe(true);
    expect(ok.req.deviceId).toBe('dev-1');
    await expect(guard.canActivate(ctx('Bearer bad').ctx)).rejects.toThrow(UnauthorizedException);
  });
});
