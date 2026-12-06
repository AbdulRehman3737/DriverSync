import { SSMClient, GetParametersCommand } from '@aws-sdk/client-ssm';

export interface AppConfig {
  tableName: string;
  region: string;
  dynamoEndpoint?: string;
  ownerPasswordHash: string;
  jwtSecret: string;
  publicDir: string;
  /** after this many ms without telemetry the car is shown as offline */
  offlineAfterMs: number;
  /** a trip closes after this many ms without movement or navigation */
  tripIdleCloseMs: number;
}

export const config: AppConfig = {
  tableName: process.env.TABLE_NAME ?? 'drivesync',
  region: process.env.AWS_REGION ?? 'us-east-1',
  dynamoEndpoint: process.env.DYNAMO_ENDPOINT || undefined,
  ownerPasswordHash: process.env.OWNER_PASSWORD_HASH ?? '',
  jwtSecret: process.env.JWT_SECRET ?? '',
  publicDir: process.env.PUBLIC_DIR ?? `${__dirname}/../public`,
  offlineAfterMs: 2 * 60 * 1000,
  tripIdleCloseMs: 5 * 60 * 1000,
};

/**
 * In AWS the secrets live in SSM Parameter Store (standard tier, free).
 * Locally they come from .env. Call once at startup.
 */
export async function loadConfig(): Promise<void> {
  const prefix = process.env.SSM_PREFIX;
  if (prefix) {
    const ssm = new SSMClient({ region: config.region });
    const names = [`${prefix}/owner-password-hash`, `${prefix}/jwt-secret`];
    const res = await ssm.send(new GetParametersCommand({ Names: names, WithDecryption: true }));
    for (const p of res.Parameters ?? []) {
      if (p.Name?.endsWith('/owner-password-hash')) config.ownerPasswordHash = p.Value ?? '';
      if (p.Name?.endsWith('/jwt-secret')) config.jwtSecret = p.Value ?? '';
    }
  }
  if (!config.ownerPasswordHash || !config.jwtSecret) {
    throw new Error('OWNER_PASSWORD_HASH and JWT_SECRET must be configured (see .env.example)');
  }
}
