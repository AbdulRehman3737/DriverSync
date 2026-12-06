# DriveSync AI

A connected-car companion for an Android head unit or phone. The phone shares **what Spotify is playing**, **what Google Maps is navigating to** and **where the car is**. The owner watches it live on a web dashboard from anywhere.

SSED 09 · UMT · Abdul Rehman (251)

```
Android app (Kotlin)  ──HTTPS──▶  NestJS API on AWS Lambda (Function URL)  ──▶  DynamoDB
  Spotify media session              + React dashboard served from /api/public
  Google Maps notification                     ▲
  GPS, offline queue                           └── Web browser (Leaflet + OpenStreetMap)
```

Everything runs on AWS **Always-Free** services: Lambda, DynamoDB (provisioned 5/5), SSM Parameter Store (standard tier) and CloudWatch Logs. There is no S3, no API Gateway and no NAT. The AI features (trip summaries and "ask your trips") come in milestone 2 and run locally with Ollama.

| Folder | What |
| --- | --- |
| `api/` | NestJS API: auth, phone pairing, telemetry ingest, live state, trips. Jest tests. |
| `web/` | React + Vite dashboard: login, live map, now playing, navigation, pair phone. Builds into `api/public`. |
| `android/app` | Kotlin + Jetpack Compose phone app. Unit tests for the Maps parser, the media mapper, the offline queue and the car link. |
| `android/car` | **DriveSync Car**, the head unit app: album art, directions and a live map, fed straight from the phone over its hotspot. |
| `tools/simulate-drive.mjs` | Replays a fake drive, so you can test the dashboard without the car. |
| `infra/deploy.mjs` | One-command AWS deploy with AWS SDK v3. |

## Run locally

Prerequisites: Node 22, Docker Desktop, and JDK 17 plus the Android SDK (for the app).

```powershell
cd api
npm install
npm run db:local          # DynamoDB Local in Docker on :8000
copy .env.example .env    # then fill in the two values below
npm run hash-password -- "choose-a-password"   # paste into OWNER_PASSWORD_HASH
node -e "console.log(require('crypto').randomBytes(48).toString('base64url'))"   # paste into JWT_SECRET
npm run db:init           # creates the table
cd ..\web
npm install
npm run build             # dashboard -> api/public
cd ..\api
npm run dev               # http://localhost:3000
```

Open http://localhost:3000 and sign in. In another terminal:

```powershell
node tools/simulate-drive.mjs --password "choose-a-password"
```

The car moves across Lahore with a Spotify song and Google Maps directions. To change the dashboard with hot reload, run `npm run dev` in `web/` (port 5173, proxies `/api` to :3000).

Tests: `npm test` in `api/`. For Android, run `gradlew test` in `android/`.

## Phone app

```powershell
cd android
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot"   # Gradle 8.11 needs JDK 17-23
.\gradlew assembleDebug
```

Install `android/app/build/outputs/apk/debug/app-debug.apk` on the phone or head unit. Then:

1. On the dashboard, click **Pair phone** to get a 6-digit code (valid 10 minutes, works once).
2. In the app, enter the server address and the code.
   - Local testing: `http://<your PC's LAN IP>:3000` (debug builds allow plain HTTP).
   - After deploy: the Function URL.
3. Grant **Notification access** (this reads Google Maps and Spotify), **Location**, **Notifications** and **Battery: don't restrict**.
4. Turn on **Share my drive**. Start a trip from the app, or just open Google Maps and play Spotify.

**Route on the map:** start a trip from the app's "Start a trip" box. The app looks the place up with Android's built-in geocoder and opens Google Maps on exactly that point. The dashboard then draws the road route ahead using the free OSRM routing service (router.project-osrm.org). It asks again only when the destination changes or the car leaves the route, and fills "Remaining" and "Time left" when Maps doesn't provide them. If you start navigation directly in Google Maps, the dashboard shows only the trail you've driven.

How it reads the apps:
- **Spotify**: through Android's media session API (title, artist, album art, play state). Spotify needs no special setup.
- **Google Maps**: by parsing its ongoing navigation notification (next turn, distance, ETA, remaining distance and time). This notification is not a public API, so the parser in `MapsNotificationParser.kt` is defensive and covered by unit tests.

## Car display (head unit app)

**DriveSync Car** (`android/car`) runs on the car's aftermarket Android head unit, in place of Android Auto. It shows large album art with play/pause/skip, Google Maps' next turn, ETA and remaining distance, and a dark live map with the route, the trail behind you and your speed.

It talks to the phone directly over the local network, not through AWS. Updates are near-instant and need no mobile data, except for map tiles and routes, which come through the phone's hotspot.

```
Phone app ──local Wi-Fi (phone hotspot), port 47800──▶ DriveSync Car on the head unit
   └──HTTPS──▶ AWS (remote dashboard, unchanged)
```

Setup:
1. Build both apps with `.\gradlew assembleDebug` in `android/`, or download the APKs from the latest GitHub Actions run: `drivesync-debug-apk` (phone) and `drivesync-car-debug-apk` (head unit). Install `android/car/build/outputs/apk/debug/car-debug.apk` on the head unit, for example from a USB stick with its file manager.
2. Turn on the phone's hotspot and connect the head unit's Wi-Fi to it.
3. In the phone app, switch on **Share my drive**. Then under **Car display**, tap **Pair car display**.
4. Open DriveSync Car on the head unit. It finds the phone by itself and asks for the 6-digit code. Type the code and you're done: from then on it reconnects automatically.
5. Optional: set DriveSync Car as the head unit's auto-start app, if the unit has that setting. The app also tries to open itself at boot.

How it finds the phone: on the phone's hotspot, the phone is the network's gateway, so the head unit tries that address first. On a shared Wi-Fi network, it uses DNS-SD (`_drivesync._tcp`). You can also type the phone's address, which the phone app shows under Car display.

Security:
- Pairing codes last 5 minutes, work once and allow 5 tries.
- Each display gets its own random token, and the phone stores only its SHA-256 hash.
- The phone answers only private, local addresses and ignores anything arriving over mobile data.
- **Forget car displays** on the phone revokes every display at once.

Map tiles come from OpenStreetMap and are cached on the head unit (up to about 300 MB), so they still show where signal is poor. Routes come from OSRM.

## Deploy to AWS

```powershell
cd infra
npm install
node deploy.mjs --password "choose-a-password" --email you@example.com
```

The script creates or updates:
- The DynamoDB table, with TTL for pairing codes.
- SSM SecureString parameters for the password hash and JWT secret.
- A least-privilege IAM role.
- The Lambda function: Node 22, 512 MB, direct zip upload of about 4 MB, reserved concurrency 5 where the account quota allows.
- A public Function URL.
- 7-day log retention.
- A zero-spend budget email alert.

It prints the dashboard URL. Run it again to deploy new code; the password is kept unless `--password` is given. `node deploy.mjs --package-only` builds the zip without calling AWS.

> Use an IAM user or role for deploying, not the root account's access keys.

### Pause and resume AWS

**AWS is currently paused.** The Lambda's reserved concurrency is set to 0, so it refuses every request with HTTP 429, and refused requests are never billed. GitHub Actions still runs the tests but skips the deploy.

Nothing has been deleted:
- the table and its data
- the SSM parameters and password
- the Function URL (the phone's pairing stays valid)
- the IAM roles
- the budget alert

All of these sit in the Always-Free tier.

Resume:

```powershell
aws lambda delete-function-concurrency --function-name drivesync-api
gh variable set AWS_DEPLOY_ENABLED --body true
```

Pause again:

```powershell
aws lambda put-function-concurrency --function-name drivesync-api --reserved-concurrent-executions 0
gh variable set AWS_DEPLOY_ENABLED --body false
```

## API

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| GET | `/api/health` | none | health check |
| POST | `/api/auth/login` | none | `{password}` → `{token}` (owner JWT, 7 days) |
| POST | `/api/devices/pair-code` | owner | 6-digit pairing code |
| POST | `/api/devices/pair` | none | `{code, deviceName}` → `{deviceId, token}` |
| POST | `/api/telemetry` | device | `{snapshots: [...]}`, up to 500 per batch |
| GET | `/api/live` | owner | latest snapshot, online flag, current trip and track |
| GET | `/api/trips` | owner | trip list (newest first) |
| GET | `/api/trips/:id/points` | owner | track points of a trip |

Rules:
- A trip starts at ≥ 10 km/h or when navigation starts, and closes after 5 minutes idle.
- The car shows as offline after 2 minutes without data.
- Older snapshots never overwrite newer live state.
- GPS jumps above 250 km/h are ignored.
