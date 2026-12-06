import { Injectable } from '@nestjs/common';
import { DynamoDBClient } from '@aws-sdk/client-dynamodb';
import {
  DeleteCommand,
  DynamoDBDocumentClient,
  GetCommand,
  PutCommand,
  QueryCommand,
} from '@aws-sdk/lib-dynamodb';
import { config } from '../config';
import { LiveState, TrackPoint, TripSummary } from '../types';

/**
 * Single-table DynamoDB access.
 *   OWNER        / LIVE             latest car state
 *   OWNER        / TRIP#<startTs>   trip summary (index of trips)
 *   TRIP#<id>    / PT#<ts>          track points of a trip
 *   DEVICE#<id>  / META             paired phone (hashed token)
 *   PAIR#<code>  / META             short-lived pairing code
 */
export function createDocClient(): DynamoDBDocumentClient {
  const base = new DynamoDBClient({
    region: config.region,
    ...(config.dynamoEndpoint
      ? { endpoint: config.dynamoEndpoint, credentials: { accessKeyId: 'local', secretAccessKey: 'local' } }
      : {}),
  });
  return DynamoDBDocumentClient.from(base, { marshallOptions: { removeUndefinedValues: true } });
}

@Injectable()
export class StoreService {
  constructor(private readonly db: DynamoDBDocumentClient) {}

  private get table() {
    return config.tableName;
  }

  async getLive(): Promise<LiveState | undefined> {
    const r = await this.db.send(new GetCommand({ TableName: this.table, Key: { pk: 'OWNER', sk: 'LIVE' } }));
    return r.Item?.data as LiveState | undefined;
  }

  async putLive(state: LiveState): Promise<void> {
    await this.db.send(new PutCommand({ TableName: this.table, Item: { pk: 'OWNER', sk: 'LIVE', data: state } }));
  }

  async putPoint(tripId: string, p: TrackPoint): Promise<void> {
    await this.db.send(
      new PutCommand({ TableName: this.table, Item: { pk: `TRIP#${tripId}`, sk: `PT#${String(p.ts).padStart(15, '0')}`, ...p } }),
    );
  }

  async getPoints(tripId: string, limit = 2000): Promise<TrackPoint[]> {
    const r = await this.db.send(
      new QueryCommand({
        TableName: this.table,
        KeyConditionExpression: 'pk = :pk AND begins_with(sk, :pt)',
        ExpressionAttributeValues: { ':pk': `TRIP#${tripId}`, ':pt': 'PT#' },
        Limit: limit,
      }),
    );
    return (r.Items ?? []).map((i) => ({ ts: i.ts, lat: i.lat, lng: i.lng, speedKmh: i.speedKmh }));
  }

  async putTrip(t: TripSummary): Promise<void> {
    await this.db.send(
      new PutCommand({ TableName: this.table, Item: { pk: 'OWNER', sk: `TRIP#${String(t.startTs).padStart(15, '0')}`, ...t } }),
    );
  }

  async listTrips(limit = 50): Promise<TripSummary[]> {
    const r = await this.db.send(
      new QueryCommand({
        TableName: this.table,
        KeyConditionExpression: 'pk = :pk AND begins_with(sk, :t)',
        ExpressionAttributeValues: { ':pk': 'OWNER', ':t': 'TRIP#' },
        ScanIndexForward: false,
        Limit: limit,
      }),
    );
    return (r.Items ?? []).map(({ pk, sk, ...t }) => t as TripSummary);
  }

  async getDevice(deviceId: string): Promise<{ tokenHash: string; name: string } | undefined> {
    const r = await this.db.send(new GetCommand({ TableName: this.table, Key: { pk: `DEVICE#${deviceId}`, sk: 'META' } }));
    return r.Item as { tokenHash: string; name: string } | undefined;
  }

  async putDevice(deviceId: string, name: string, tokenHash: string): Promise<void> {
    await this.db.send(
      new PutCommand({ TableName: this.table, Item: { pk: `DEVICE#${deviceId}`, sk: 'META', name, tokenHash, createdAt: Date.now() } }),
    );
  }

  async putPairCode(code: string, expiresAtSec: number): Promise<void> {
    await this.db.send(
      new PutCommand({ TableName: this.table, Item: { pk: `PAIR#${code}`, sk: 'META', expiresAt: expiresAtSec } }),
    );
  }

  async takePairCode(code: string): Promise<{ expiresAt: number } | undefined> {
    const r = await this.db.send(
      new DeleteCommand({ TableName: this.table, Key: { pk: `PAIR#${code}`, sk: 'META' }, ReturnValues: 'ALL_OLD' }),
    );
    return r.Attributes as { expiresAt: number } | undefined;
  }
}
