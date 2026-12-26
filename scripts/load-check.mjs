#!/usr/bin/env node
/**
 * Phase 5.2 — lightweight concurrency / auth smoke check.
 *
 * Creates N multiplayer rooms, joins a second player, marks both ready, calls
 * GET /state with a valid X-Player-Token, asserts an unauthenticated GET /state
 * is refused (403), and deletes every room. Zero dependencies, Node 20.
 *
 *   BASE_URL=http://localhost:8080 ROOMS=5 node scripts/load-check.mjs
 *
 * Exit code 0 when every step passes, 1 otherwise.
 */

const BASE_URL = (process.env.BASE_URL ?? 'http://localhost:8080').replace(/\/+$/, '');
const ROOMS = Number.parseInt(process.env.ROOMS ?? '5', 10);
const GAME_TYPE = process.env.GAME_TYPE ?? 'MINESWEEPER';
const GAME_KEY = process.env.GAME_KEY ?? 'minesweeper';

const latencies = [];
const failures = [];

function pct(values, p) {
  if (values.length === 0) return 0;
  const sorted = [...values].sort((a, b) => a - b);
  const idx = Math.min(sorted.length - 1, Math.ceil((p / 100) * sorted.length) - 1);
  return sorted[Math.max(0, idx)];
}

async function call(method, path, { token, body } = {}) {
  const started = Date.now();
  let response;
  try {
    response = await fetch(`${BASE_URL}${path}`, {
      method,
      headers: {
        'Content-Type': 'application/json',
        ...(token ? { 'X-Player-Token': token } : {}),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
  } catch (err) {
    latencies.push(Date.now() - started);
    throw new Error(`${method} ${path} unreachable: ${err.message}`);
  }
  latencies.push(Date.now() - started);
  const text = await response.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    /* non-JSON body (204, plain text) */
  }
  return { status: response.status, json, text };
}

function expect(label, actual, wanted) {
  if (actual !== wanted) {
    failures.push(`${label}: expected ${wanted}, got ${actual}`);
    return false;
  }
  return true;
}

async function runRoom(index) {
  const ownerId = `load-owner-${index}-${Date.now()}`;
  const ownerName = `Owner ${index}`;
  const guestId = `load-guest-${index}-${Date.now()}`;
  const guestName = `Guest ${index}`;

  const created = await call('POST', '/api/rooms', {
    body: {
      roomName: `load-check-${index}`,
      gameType: GAME_TYPE,
      settings: {
        gameType: GAME_TYPE,
        settings: GAME_KEY === 'minesweeper'
          ? { rows: 9, cols: 9, mines: 10 }
          : { initialBalance: 100, difficulty: 'BASIC' },
        passwordProtected: false,
        passwordHash: '',
        allowBots: false,
        maxPlayers: 4,
        timeLimitSeconds: 60,
        isSinglePlayer: false,
      },
      ownerId,
      ownerName,
    },
  });
  if (!expect(`create room ${index}`, created.status, 201)) return;
  const roomId = created.json.roomId;
  let ownerToken = created.json.playerToken;

  try {
    const joined = await call('POST', `/api/rooms/${roomId}/join`, {
      body: { playerId: guestId, playerName: guestName },
    });
    if (!expect(`join room ${index}`, joined.status, 200)) return;
    const guestToken = joined.json.playerToken;

    const readyOwner = await call('POST', `/api/rooms/${roomId}/ready`, {
      token: ownerToken,
      body: { playerId: ownerId },
    });
    if (!expect(`ready owner ${index}`, readyOwner.status, 200)) return;
    ownerToken = readyOwner.json.playerToken;

    const readyGuest = await call('POST', `/api/rooms/${roomId}/ready`, {
      token: guestToken,
      body: { playerId: guestId },
    });
    expect(`ready guest ${index}`, readyGuest.status, 200);

    const state = await call('GET', `/api/rooms/${roomId}/state`, { token: ownerToken });
    expect(`authenticated state ${index}`, state.status, 200);

    const anonymous = await call('GET', `/api/rooms/${roomId}/state`);
    expect(`unauthenticated state ${index}`, anonymous.status, 403);
  } finally {
    await call('DELETE', `/api/rooms/${roomId}`, {
      token: ownerToken,
      body: { requesterId: ownerId },
    }).catch(() => {});
  }
}

async function main() {
  console.log(`load-check: ${ROOMS} room(s) against ${BASE_URL} (${GAME_TYPE})`);
  const started = Date.now();
  const results = await Promise.allSettled(
    Array.from({ length: ROOMS }, (_, i) => runRoom(i + 1))
  );
  for (const r of results) {
    if (r.status === 'rejected') failures.push(`room task failed: ${r.reason?.message ?? r.reason}`);
  }

  const elapsed = Date.now() - started;
  console.log(`requests: ${latencies.length} in ${elapsed} ms`);
  console.log(`latency:  p50=${pct(latencies, 50)} ms  p95=${pct(latencies, 95)} ms`);

  if (failures.length > 0) {
    console.log(`FAIL (${failures.length}):`);
    for (const f of failures) console.log(`  - ${f}`);
    process.exit(1);
  }
  console.log(`PASS: ${ROOMS} room(s) created, joined, readied, state authorised, and deleted.`);
}

main().catch((err) => {
  console.error(`FAIL: ${err.message}`);
  process.exit(1);
});
