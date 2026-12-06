import { Injectable, UnauthorizedException } from '@nestjs/common';
import * as bcrypt from 'bcryptjs';
import * as jwt from 'jsonwebtoken';
import { config } from '../config';

const TOKEN_TTL = '7d';

@Injectable()
export class AuthService {
  async login(password: unknown): Promise<{ token: string }> {
    if (typeof password !== 'string' || password.length === 0 || password.length > 200) {
      throw new UnauthorizedException('Invalid credentials');
    }
    const ok = await bcrypt.compare(password, config.ownerPasswordHash);
    if (!ok) throw new UnauthorizedException('Invalid credentials');
    return { token: jwt.sign({ sub: 'owner', role: 'owner' }, config.jwtSecret, { expiresIn: TOKEN_TTL }) };
  }

  /** Returns true when the token is a valid, unexpired owner token. */
  verifyOwnerToken(token: string): boolean {
    try {
      const payload = jwt.verify(token, config.jwtSecret) as jwt.JwtPayload;
      return payload.role === 'owner';
    } catch {
      return false;
    }
  }
}
