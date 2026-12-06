import { mockClient } from 'aws-sdk-client-mock';
import { DynamoDBDocumentClient, GetCommand, PutCommand, QueryCommand } from '@aws-sdk/lib-dynamodb';
import { DynamoDBClient } from '@aws-sdk/client-dynamodb';
import { StoreService } from '../store/store.service';
import { TripService } from '../trips/trip.service';
import { TelemetryService, sanitize } from './telemetry.service';

const T0 = Date.now() - 60_000;
const ddb = DynamoDBDocumentClient.from(new DynamoDBClient({ region: 'us-east-1' }));
const mock = mockClient(ddb);

function service() {
  const store = new StoreService(ddb);
  return new TelemetryService(store, new TripService(store));
}
const puts = () => mock.commandCalls(PutCommand).map((c) => c.args[0].input.Item!);
const livePut = () => puts().find((i) => i.sk === 'LIVE');
const pointPuts = () => puts().filter((i) => String(i.sk).startsWith('PT#'));

beforeEach(() => {
  mock.reset();
  mock.on(PutCommand).resolves({});
  mock.on(QueryCommand).resolves({ Items: [] });
});

describe('TelemetryService.ingest', () => {
  it('stores a valid moving snapshot as live state and as a track point', async () => {
    mock.on(GetCommand).resolves({});
    const r = await service().ingest([
      { ts: T0, location: { lat: 31.47, lng: 74.27, speedKmh: 40 }, media: { title: 'Song', artist: 'A', state: 'playing' } },
    ]);
    expect(r).toEqual({ accepted: 1, ignored: 0 });
    expect(livePut()!.data.snapshot.media.title).toBe('Song');
    expect(livePut()!.data.currentTripId).toBeDefined();
    expect(pointPuts()).toHaveLength(1);
  });

  it('does not store a track point when the snapshot has no location', async () => {
    mock.on(GetCommand).resolves({});
    await service().ingest([{ ts: T0, nav: { active: true, nextTurn: 'Turn left' } }]);
    expect(livePut()!.data.snapshot.nav.nextTurn).toBe('Turn left');
    expect(pointPuts()).toHaveLength(0);
  });

  it('never overwrites newer live state with an older snapshot', async () => {
    mock.on(GetCommand).resolves({ Item: { data: { ts: T0 + 10_000, snapshot: { ts: T0 + 10_000 } } } });
    const r = await service().ingest([{ ts: T0, location: { lat: 31.47, lng: 74.27, speedKmh: 40 } }]);
    expect(r).toEqual({ accepted: 0, ignored: 1 });
    expect(livePut()).toBeUndefined();
  });

  it('rejects an empty batch', async () => {
    await expect(service().ingest([])).rejects.toThrow();
  });
});

describe('sanitize', () => {
  it('drops snapshots with a bad timestamp and invalid coordinates', () => {
    expect(sanitize({ ts: 5 })).toBeNull();
    expect(sanitize({ ts: T0, location: { lat: 200, lng: 0 } })!.location).toBeUndefined();
  });
  it('only accepts data:image album art', () => {
    const s = sanitize({ ts: T0, media: { title: 'x', artDataUrl: 'javascript:alert(1)' } });
    expect(s!.media!.artDataUrl).toBeUndefined();
  });
});
