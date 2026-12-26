# Java Games Collection

Web-based gaming platform featuring Blackjack, Minesweeper, and 2048 with a React frontend, a Spring Boot backend, real-time STOMP updates, and a pluggable storage backend (in-memory or Redis).

## Games

| Game | Description |
|------|-------------|
| **Blackjack** | Casino card game with dealer AI (Basic/Conservative/Aggressive), dealer peek, 5-Card Charlie, and bankruptcy bailout |
| **Minesweeper** | Classic logic puzzle with first-click safety zone, flagging, BFS flood-fill, and next-board progression |
| **2048** | Sliding tile puzzle with keyboard/button controls, score tracking, and move counting |

## Project Structure

```
java-games-collection/
├── games-backend/          # Spring Boot 3.3.5 REST + STOMP API (Java 17)
│   ├── src/main/java/.../backend/
│   │   ├── blackjack/      # Blackjack domain, service, controller, session store
│   │   ├── minesweeper/    # Minesweeper domain, service, controller, session store
│   │   ├── twentyfortyeight/ # 2048 domain, service, controller, session store
│   │   ├── common/         # Room system, stores, ws/ (STOMP, presence, event bus)
│   │   └── config/         # Rate limiting, CORS, STOMP auth, metrics, exception handling
│   └── src/test/
├── games-frontend/         # React 18 + Vite 8 + @stomp/stompjs
│   ├── src/
│   │   ├── components/     # Blackjack, Minesweeper, Game2048, RoomLobby, etc.
│   │   ├── api/api.js      # Central fetch wrapper + room token store
│   │   ├── App.jsx         # Multi-view router (no react-router)
│   │   └── styles.css      # Animations, responsive layout
│   ├── src/test/           # Vitest suites
│   └── e2e/                # Playwright specs (live STOMP)
├── scripts/                # smoke.sh, load-check.mjs, e2e/ harnesses
├── docker-compose.yml      # redis + backend + frontend
├── pom.xml
└── README.md
```

## Architecture

### Multiplayer Rooms ("Parallel Races")

Each player in a room has their own independent game session. Rooms aggregate progress via `GET /api/rooms/{roomId}/progress` and full state via `GET /api/rooms/{roomId}/state`. There is no shared table — all games run in parallel within the room context, and room mutations are pushed to clients over STOMP (`/topic/rooms/{roomId}`) with REST short-polling as a fallback.

### Backend (games-backend)

Pure domain layer with no framework coupling — domain classes (`BlackjackSession`, `MinesweeperSession`, `Game2048Session`) contain no Spring annotations. Services wrap domain objects with the HTTP/STOMP lifecycle. Storage is pluggable via `games.storage`:

- `in-memory` (default for local dev and unit tests): `ConcurrentHashMap`-backed stores; no Redis daemon required.
- `redis` (default in `prod` / `docker-compose.yml`): rooms, memberships, sessions, tokens, idempotency, and rate-limit state live in Redis; room events fan out over Redis Pub/Sub so multiple backend replicas share state.

**Key design decisions:**
- Server-authoritative: all game logic runs on the backend; frontend sends intents only
- No relational database: state lives in-memory or in Redis (ephemeral game sessions)
- Room auto-cleanup: empty rooms removed immediately; TTL-based eviction runs every 60s (2h active / 5m empty / 10m solo)
- Rate limiting: per-IP — Bucket4j in `in-memory` mode (200 tokens, 30 refill/10s, max 10_000 buckets, LRU eviction after 5min idle); Redis fixed-window counter in `redis` mode (`games:ratelimit:{ip}:{windowEpoch}`, 200 requests / 60s, fails open on Redis error); GET requests exempt; `X-Forwarded-For` trusted only when `GAMES_RATE_LIMIT_TRUST_XFF=true`
- CORS: exact-match allow-list from `GAMES_CORS_ALLOWED_ORIGINS` (defaults: `http://localhost:5173`, `http://localhost:3000`); disallowed origins receive 403 on preflight; preflight `Access-Control-Allow-Headers` = `Authorization, Content-Type, Origin, Accept, X-Requested-With, Idempotency-Key, X-Player-Token, X-Request-Id`
- Idempotency: optional `Idempotency-Key` header on mutating POST endpoints; same key returns the cached response within 10 minutes
- Resource errors return 404 (`ResourceNotFoundException`); bad input 400; phase conflicts 409; auth failures 403

### Real-time STOMP / WebSocket

Native WebSocket STOMP endpoint at `/ws` (no SockJS fallback), in-memory simple broker with `/topic` and `/queue` destinations.

**Contract:**
- **Endpoint:** `/ws` (allowed origins shared with the HTTP CORS list)
- **CONNECT headers (required):** `roomId`, `playerId`, `X-Player-Token` — verified against the room token store; missing/invalid credentials are rejected
- **SUBSCRIBE authorization:** a session may only subscribe to `/topic/rooms/{roomId}` for the room it authenticated with
- **Topic:** `/topic/rooms/{roomId}`
- **Envelope:** `RoomEvent { type, roomId, timestamp, payload }`
- **Event types:** `ROOM_STATE`, `PHASE_CHANGED`, `PLAYER_JOINED`, `PLAYER_LEFT`, `PLAYER_READY`, `PRESENCE`, `ERROR`
- **Presence:** `PRESENCE` events carry online/offline state; a fully disconnected player is removed from the room after a **20s grace period** (`games.ws.disconnect-grace-ms=20000`), cancelled if they reconnect
- **Fan-out:** `in-memory` mode publishes to the local broker; `redis` mode publishes to Redis channel `games:room-events` and every replica relays to its locally connected clients

### Security model (per room, not per user account)

- `X-Player-Token`: random UUID issued on room create/join/spectate; required for `/state`, `/progress`, `/leave`, `/sessions`, `/ready`, `/rematch`, `DELETE /api/rooms/{id}`, `DELETE /spectate`, `/player/{playerId}`, and STOMP `CONNECT`
- Token **rotation**: `POST /api/rooms/{roomId}/ready` rotates the caller's token and returns the replacement in the response body; the previous token stops working
- Room password: BCrypt-hashed when a room is created; verified on join
- Only the room owner may delete the room
- Server-side dealer hole-card masking: the dealer's second card and total are withheld from every payload until the round is `ROUND_OVER` (or the session is closed); the reveal happens only in `BlackjackSession` snapshot generation
- Room phases and time-limited games (including multiplayer Blackjack) settle via a server-side 1s phase tick (`tickRoomPhases`) — no client polling required. Solo Blackjack stays untimed (`timeLimitSeconds` clamped to 0); the winner is the highest balance, ties broken by lexicographically smaller playerId

### Multiplayer lifecycle

`POST /api/rooms` (create, returns owner token) → `POST /{id}/join` (returns player token) → `POST /{id}/ready` (rotates token; when all ready: blackjack starts immediately, other games enter a 3s `READY_CHECK`) → `POST /{id}/sessions` (register the player's game session) → play via game endpoints → `playing` reaches its time limit and `settleGame` sets `GAME_OVER` with a deterministic winner → `POST /{id}/rematch` resets the room to the lobby for the same players.

### Frontend (games-frontend)

Conditional rendering via page state (no `react-router-dom`). No heavy state management — `useState` + prop drilling only. API calls go through a single `api.js` fetch wrapper, which stores room tokens in `sessionStorage` and attaches `X-Player-Token` to room-scoped requests. Real-time updates use `@stomp/stompjs`.

**UI features:**
- Dealer card masking (second card hidden during PLAYER_TURN, revealed on ROUND_OVER)
- Balance flash animations (green for wins, red for losses)
- Live countdown (5s auto-advance between rounds)
- Notification toast (blackjack, dealer peek, bailout messages)
- Bankruptcy banner (orange alert when balance reaches zero)
- Live opponent polling + STOMP room updates
- Minesweeper "Next Board" button on win
- Rematch flow for multiplayer rooms

## Requirements

- JDK 17+
- Maven 3.9+
- Node.js 18+ and npm
- Docker and Docker Compose (optional)
- Redis 7 (only when `games.storage=redis`; provided by `docker-compose.yml`)

## Development

### Backend

```bash
# Build
mvn clean install

# Run tests (352 tests)
cd games-backend && mvn test

# Start server (in-memory storage, no Redis needed)
cd games-backend && mvn spring-boot:run
```

API available at `http://localhost:8080`

### Frontend

```bash
cd games-frontend
npm install
cp .env.example .env
npm run dev
```

Frontend at `http://localhost:5173`

### Run All Tests

```bash
# Backend (352 tests)
cd games-backend && mvn test

# Frontend (14 files / 143 tests)
cd games-frontend && npm test

# E2E (7 Playwright tests, live STOMP; start the backend first)
cd games-frontend && npm run e2e
```

### Smoke and load checks

API smoke script against a running backend:

```bash
bash scripts/smoke.sh                                  # http://localhost:8080
BASE_URL=https://api.example.com bash scripts/smoke.sh # remote deployment
```

Concurrent room/auth smoke check (zero dependencies, Node 20):

```bash
node scripts/load-check.mjs                  # 5 rooms against http://localhost:8080
BASE_URL=http://localhost:8080 ROOMS=10 node scripts/load-check.mjs
```

`load-check.mjs` creates N rooms, joins a second player per room, marks both ready, verifies authenticated `GET /state` succeeds and unauthenticated `GET /state` returns 403, cleans up, and prints p50/p95 HTTP latency. It is an on-demand operator tool, not part of CI.

## Docker

```bash
docker-compose up --build
```

Access at `http://localhost:80`

Compose starts `redis` (`redis:7-alpine`, append-only, healthchecked), `backend` (`GAMES_STORAGE=redis`, `SPRING_DATA_REDIS_HOST=redis`, `GAMES_RATE_LIMIT_TRUST_XFF=true`, `SPRING_PROFILES_ACTIVE=prod`), and `frontend` (nginx on port 80).

## Configuration & Environment Variables

| Variable / property | Default | Purpose |
|---------------------|---------|---------|
| `PORT` | `8080` | HTTP port |
| `GAMES_STORAGE` (`games.storage`) | `in-memory` (`redis` in `prod`) | Storage backend: `in-memory` or `redis` |
| `SPRING_DATA_REDIS_HOST` | `localhost` | Redis host (when `games.storage=redis`) |
| `SPRING_DATA_REDIS_PORT` | `6379` | Redis port |
| `SPRING_DATA_REDIS_PASSWORD` | — | Optional Redis password |
| `GAMES_CORS_ALLOWED_ORIGINS` | localhost dev defaults | Comma-separated allowed origins (HTTP CORS + STOMP handshake) |
| `GAMES_RATE_LIMIT_TRUST_XFF` | `false` | Trust `X-Forwarded-For` rightmost hop for client IP |
| `GAMES_REQUIRE_HTTPS` | `false` | Reject non-HTTPS requests (behind a TLS proxy) |
| `games.ws.disconnect-grace-ms` | `20000` | WebSocket disconnect grace period before removing a player |

## Observability

Actuator endpoints exposed (all `GET`, exempt from rate limiting):

| Endpoint | Purpose |
|----------|---------|
| `/actuator/health` | Liveness/readiness (`show-details=never`) |
| `/actuator/info` | Build version/time from `build-info` goal |
| `/actuator/metrics` | Micrometer metrics (JSON) |
| `/actuator/prometheus` | Prometheus scrape |

Custom metrics:

| Metric (Micrometer) | Prometheus | Type | Meaning |
|---------------------|-----------|------|---------|
| `games.rooms.active` | `games_rooms_active` | Gauge | Rooms currently in the room store |
| `games.players.active` | `games_players_active` | Gauge | Player-to-room memberships |
| `games.rooms.created` | `games_rooms_total` | Counter | Rooms created since process start |
| `games.rooms.rematches` | `games_rooms_rematches_total` | Counter | Rematch transitions |
| `games.ws.sessions.active` | `games_ws_sessions_active` | Gauge | Active STOMP WebSocket sessions (this instance) |
| `games.ws.events.published` | `games_ws_events_published_total{type=...}` | Counter | Room events published |

> Note: Micrometer's Prometheus naming convention maps the counter `games.rooms.created` to `games_rooms_total` (the reserved `created` suffix is dropped), while `/actuator/metrics` still reports it as `games.rooms.created`.

## State Model (Deployment Note)

With `games.storage=in-memory`, all active games, rooms, memberships, and tokens live in `ConcurrentHashMap` and reset on restart. With `games.storage=redis`, rooms, memberships, session mappings, active game sessions, tokens, idempotency records, and rate-limit counters live in Redis and are shared across replicas; no relational database is used.

The only intentionally per-replica state is the WebSocket TCP session / presence tracking in `RoomPresenceService` — each STOMP socket belongs to the JVM holding its connection, so active-session counts and disconnect grace timers are per-instance. Room events fan out across replicas via Redis Pub/Sub (`games:room-events`), so clients on every replica see the same room state.

## Proxy Contract (Deployment)

Deployed behind a TLS-terminating proxy (e.g. Render, or nginx in compose), the app relies on
`server.forward-headers-strategy=framework` (configured) and expects the proxy
to set and forward these headers — **do not strip them**:

| Header | Set by | Effect |
|--------|--------|--------|
| `X-Forwarded-Proto` | proxy | Original client scheme (`https`/`http`); drives scheme-aware logic and the optional `GAMES_REQUIRE_HTTPS` enforcement |
| `X-Forwarded-For` | proxy | Client IP chain; used for rate limiting only when `GAMES_RATE_LIMIT_TRUST_XFF=true` (rightmost hop) |
| `X-Forwarded-Host` | proxy | Original host used for URL/redirect resolution |
| `X-Request-Id` | client/proxy (optional) | Correlation id: echoed back on the response and injected into every log line via MDC (`requestId`); generated when absent |

Operational notes:

- **CORS origins**: `GAMES_CORS_ALLOWED_ORIGINS` must contain every origin that will call the API, comma-separated (also used for the STOMP handshake). A mismatch is the most common production failure.
- **HTTP→HTTPS redirect** must be performed by the proxy; the app never redirects.
- **HSTS** must be sent by the proxy; the app never sends `Strict-Transport-Security`.
- **Optional enforcement**: set `GAMES_REQUIRE_HTTPS=true` and requests arriving without `X-Forwarded-Proto: https` get `400 {"error":"HTTPS required","status":400}`.
- `/actuator/health` is exempt from rate limiting so probes never see `429`.

## API Overview

### Game Sessions

| Method | Path | Description |
|--------|------|-------------|
| POST | `/api/blackjack/sessions` | Create Blackjack session |
| GET | `/api/blackjack/sessions/{id}` | Get state |
| DELETE | `/api/blackjack/sessions/{id}` | Close session |
| POST | `.../{id}/rounds` | Start new round |
| POST | `.../{id}/bets` | Place bet |
| POST | `.../{id}/hit` | Hit |
| POST | `.../{id}/stand` | Stand |

| Method | Path | Description |
|--------|------|-------------|
| POST | `/api/minesweeper/sessions` | Create Minesweeper session |
| GET/POST/DELETE | as above | Open, flag, reset, next-board |

| Method | Path | Description |
|--------|------|-------------|
| POST | `/api/2048/sessions` | Create 2048 session |
| GET/POST/DELETE | as above | Move, reset |

### Rooms

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/rooms` | — | List public (non-solo) rooms |
| GET | `/api/rooms?type=BLACKJACK` | — | List rooms by type |
| POST | `/api/rooms` | — | Create room (returns owner `playerToken`) |
| GET | `/api/rooms/{id}` | — | Get room details |
| POST | `/api/rooms/{id}/join` | password if protected | Join room (returns `playerToken`) |
| POST | `/api/rooms/{id}/spectate` | — | Join as spectator (returns `playerToken`) |
| DELETE | `/api/rooms/{id}/leave` | `X-Player-Token` | Leave room |
| DELETE | `/api/rooms/{id}/spectate` | `X-Player-Token` | Leave as spectator |
| DELETE | `/api/rooms/{id}` | `X-Player-Token` (owner) | Delete room |
| GET | `/api/rooms/{id}/state` | `X-Player-Token` | Full room state |
| GET | `/api/rooms/{id}/progress` | `X-Player-Token` | Lightweight player progress |
| POST | `/api/rooms/{id}/sessions` | `X-Player-Token` | Register game session |
| POST | `/api/rooms/{id}/ready` | `X-Player-Token` | Mark ready; rotates token |
| POST | `/api/rooms/{id}/rematch` | `X-Player-Token` | Reset a `GAME_OVER` room to the lobby |
| GET | `/api/rooms/player/{playerId}` | `X-Player-Token` | Rooms for a player |

## Blackjack Rules

- **Dealer Peek**: If dealer has natural 21 after deal, round settles immediately (no player action)
- **5-Card Charlie**: Player with 5 cards without busting auto-wins (even money)
- **Bankruptcy Bailout**: When balance reaches 0, the next `startRound` refills to $100 and skips the hand
- **Blackjack Payout**: 3:2 (2.5× bet)
- **Win Payout**: 2× bet
- **Tie**: Bet returned (push)
- **Bet Range**: $1 – $1,000
- **Dealer Difficulty**: BASIC (hits <17), CONSERVATIVE (hits <16), AGGRESSIVE (hits <18)

## Testing

### Backend Tests (352 tests)

| Suite | Scope |
|-------|-------|
| `HandTest` (19) | value(), blackjack(), bust(), clear() |
| `BlackjackSessionTest` (38) | State machine, payouts, dealer difficulty, deck reshuffle, bankruptcy bailout, dealer peek, 5-Card Charlie, notifications |
| `MinesweeperSessionTest` | First-click safety, win/loss, flag, BFS, reset |
| `Game2048SessionTest` (18) | Move directions, score, game-over, reset |
| `GamesBackendIntegrationTest` (34) | All three games + room lifecycle + TTL eviction |
| `PlayerTokenTest` (25) | Token issue, rotation on ready, per-room scoping, 403 on missing/stale token |
| `IdempotencyAndHardeningTest` (12) | Idempotency replay, rate-limit hardening |
| `AdversarialRoomTest` (12) | Concurrent join/leave/cleanup races |
| `RoomRematchTest` | Rematch lifecycle and authorization |
| `RoomOpponentCardsTest` | Dealer hole-card masking across rooms |
| `GameMetricsBinderTest` | Custom gauges/counters |
| `Redis*StoreTest` / `RedisRateLimiterTest` | Redis adapters mocked against `StringRedisTemplate` |

### Frontend Tests (14 files / 143 tests)

Vitest + Testing Library (jsdom): components, API wrapper, token loss, polling resilience, error boundary, quick-play resilience, room winner logic.

### E2E (7 Playwright tests)

`games-frontend/e2e/step6b.spec.ts` runs against a live backend + STOMP `/ws`.

## Build

```bash
# Backend JAR
mvn clean package           # games-backend/target/games-backend-1.0-SNAPSHOT.jar

# Frontend bundle
cd games-frontend && npm run build   # dist/
```
