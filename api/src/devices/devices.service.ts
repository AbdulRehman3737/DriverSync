import { BadRequestException, Injectable } from '@nestjs/common';
import { createHash, randomBytes, randomInt, randomUUID, timingSafeEqual } from 'crypto';
import { StoreService } from '../store/store.service';

const PAIR_CODE_TTL_SEC = 10 * 60;

const sha256 = (s: string) => createHash('sha256').update(s).digest('hex');

@Injectable()
export class DevicesService {
  constructor(private readonly store: StoreService) {}

  /** Owner asks for a 6-digit code to type into the phone app. */
  async createPairCode(): Promise<{ code: string; expiresAt: number }> {
    const code = String(randomInt(0, 1_000_000)).padStart(6, '0');
    const expiresAt = Math.floor(Date.now() / 1000) + PAIR_CODE_TTL_SEC;
    await this.store.putPairCode(code, expiresAt);
    return { code, expiresAt: expiresAt * 1000 };
  }

  /** Phone exchanges a valid code for a long-lived device token (only its hash is stored). */
  async pair(code: unknown, deviceName: unknown): Promise<{ deviceId: string; token: string }> {
    if (typeof code !== 'string' || !/^\d{6}$/.test(code)) throw new BadRequestException('Invalid pairing code');
    const entry = await this.store.takePairCode(code); // one-time use
    if (!entry || entry.expiresAt * 1000 < Date.now()) throw new BadRequestException('Invalid or expired pairing code');
    const deviceId = randomUUID();
    const secret = randomBytes(32).toString('base64url');
    const name = typeof deviceName === 'string' ? deviceName.slice(0, 60) : 'Phone';
    await this.store.putDevice(deviceId, name, sha256(secret));
    return { deviceId, token: `${deviceId}.${secret}` };
  }

  /** Returns the device id for a valid token, otherwise undefined. */
  async verifyToken(token: string): Promise<string | undefined> {
    const dot = token.indexOf('.');
    if (dot <= 0) return undefined;
    const deviceId = token.slice(0, dot);
    const secret = token.slice(dot + 1);
    if (!/^[0-9a-f-]{36}$/.test(deviceId)) return undefined;
    const device = await this.store.getDevice(deviceId);
    if (!device) return undefined;
    const a = Buffer.from(sha256(secret));
    const b = Buffer.from(device.tokenHash);
    return a.length === b.length && timingSafeEqual(a, b) ? deviceId : undefined;
  }
}
