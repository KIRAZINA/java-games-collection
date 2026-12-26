import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { createRoomClient, resolveWebSocketUrl } from '../api/wsClient.js';
import { setRoomToken, clearRoomToken } from '../api/api.js';

function makeFakeClient() {
  const unsubscribe = vi.fn();
  const subscription = { unsubscribe };
  const fake = {
    connectHeaders: {},
    activate: vi.fn(),
    deactivate: vi.fn(() => Promise.resolve()),
    subscribe: vi.fn(() => subscription),
  };
  return { fake, unsubscribe };
}

function setup(overrides = {}) {
  const { fake, unsubscribe } = makeFakeClient();
  let capturedConfig;
  const onRoomState = vi.fn();
  const onPresence = vi.fn();
  const onStatus = vi.fn();
  const onAuthLost = vi.fn();
  const onError = vi.fn();
  const onResyncError = vi.fn();
  const getRoomState = vi.fn().mockResolvedValue({ roomId: 'room-1', roomPhase: 'PLAYING', players: [] });

  const client = createRoomClient({
    roomId: 'room-1',
    playerId: 'player-1',
    onRoomState,
    onPresence,
    onStatus,
    onAuthLost,
    onError,
    onResyncError,
    getRoomState,
    clientFactory: (config) => {
      capturedConfig = config;
      return fake;
    },
    ...overrides,
  });

  return {
    client, fake, unsubscribe, capturedConfig,
    onRoomState, onPresence, onStatus, onAuthLost, onError, onResyncError, getRoomState,
  };
}

beforeEach(() => {
  sessionStorage.clear();
});

afterEach(() => {
  sessionStorage.clear();
  vi.restoreAllMocks();
});

describe('resolveWebSocketUrl', () => {
  it('derives ws/wss from VITE_API_BASE_URL and appends /ws', () => {
    expect(resolveWebSocketUrl('http://localhost:8080', { protocol: 'http:', host: 'localhost:5173' }))
      .toBe('ws://localhost:8080/ws');
    expect(resolveWebSocketUrl('https://api.example.com', { protocol: 'https:', host: 'app.example.com' }))
      .toBe('wss://api.example.com/ws');
  });

  it('falls back to the page origin when no API base URL is configured', () => {
    expect(resolveWebSocketUrl('', { protocol: 'http:', host: 'localhost:5173' }))
      .toBe('ws://localhost:5173/ws');
    expect(resolveWebSocketUrl('', { protocol: 'https:', host: 'games.example.com' }))
      .toBe('wss://games.example.com/ws');
  });
});

describe('createRoomClient', () => {
  it('uses a 2s reconnect delay and derives the broker URL', () => {
    setRoomToken('room-1', 'tok');
    const { capturedConfig } = setup();
    expect(capturedConfig.reconnectDelay).toBe(2000);
    expect(capturedConfig.brokerURL).toMatch(/^wss?:\/\/.+\/ws$/);
  });

  it('reads the latest rotated token into CONNECT headers on every connect attempt', () => {
    setRoomToken('room-1', 'tok-v1');
    const { capturedConfig, fake } = setup();

    capturedConfig.beforeConnect(fake);
    expect(fake.connectHeaders).toEqual({
      roomId: 'room-1',
      playerId: 'player-1',
      'X-Player-Token': 'tok-v1',
    });

    // Simulates POST /ready rotating the token in sessionStorage while the
    // socket is offline; the next reconnect must use the replacement.
    setRoomToken('room-1', 'tok-v2');
    capturedConfig.beforeConnect(fake);
    expect(fake.connectHeaders).toEqual({
      roomId: 'room-1',
      playerId: 'player-1',
      'X-Player-Token': 'tok-v2',
    });
  });

  it('does not connect without a token and signals auth loss', () => {
    clearRoomToken('room-1');
    sessionStorage.removeItem('roomTokens');
    const { capturedConfig, fake, onAuthLost, onStatus } = setup();

    capturedConfig.beforeConnect(fake);

    expect(fake.connectHeaders).toEqual({});
    expect(fake.deactivate).toHaveBeenCalledTimes(1);
    expect(onAuthLost).toHaveBeenCalledTimes(1);
    expect(onStatus).toHaveBeenCalledWith('disconnected');
  });

  it('subscribes to the room topic, resyncs state, and dispatches ROOM_STATE / PRESENCE events', async () => {
    setRoomToken('room-1', 'tok');
    const {
      client, fake, capturedConfig, onRoomState, onPresence, onStatus, getRoomState,
    } = setup();

    client.activate();
    expect(fake.activate).toHaveBeenCalledTimes(1);
    expect(onStatus).toHaveBeenCalledWith('connecting');

    capturedConfig.onConnect();

    expect(fake.subscribe).toHaveBeenCalledTimes(1);
    const [destination, handler] = fake.subscribe.mock.calls[0];
    expect(destination).toBe('/topic/rooms/room-1');
    expect(onStatus).toHaveBeenCalledWith('connected');
    expect(getRoomState).toHaveBeenCalledWith('room-1');

    // The connect-time GET /state resync is delivered to onRoomState.
    const resynced = { roomId: 'room-1', roomPhase: 'PLAYING', players: [] };
    await vi.waitFor(() => expect(onRoomState).toHaveBeenCalledWith(resynced));
    onRoomState.mockClear();

    const roomPayload = { roomId: 'room-1', roomPhase: 'READY_CHECK', players: [], timeRemaining: 2 };
    handler({ body: JSON.stringify({ type: 'ROOM_STATE', roomId: 'room-1', payload: roomPayload }) });
    expect(onRoomState).toHaveBeenCalledWith(roomPayload);

    for (const type of ['PHASE_CHANGED', 'PLAYER_JOINED', 'PLAYER_LEFT', 'PLAYER_READY']) {
      const payload = { type, roomPhase: 'LOBBY', players: [] };
      handler({ body: JSON.stringify({ type, roomId: 'room-1', payload }) });
      expect(onRoomState).toHaveBeenCalledWith(payload);
    }

    const presence = { playerId: 'player-2', connected: false, graceSeconds: 10 };
    handler({ body: JSON.stringify({ type: 'PRESENCE', roomId: 'room-1', payload: presence }) });
    expect(onPresence).toHaveBeenCalledWith(presence);
    expect(onRoomState).not.toHaveBeenCalledWith(presence);
  });

  it('re-subscribes, re-reads the rotated token, and resyncs again on reconnect', async () => {
    setRoomToken('room-1', 'tok-v1');
    const { client, fake, capturedConfig, onRoomState, onStatus, getRoomState } = setup();

    client.activate();
    capturedConfig.beforeConnect(fake);
    expect(fake.connectHeaders['X-Player-Token']).toBe('tok-v1');
    capturedConfig.onConnect();
    expect(fake.subscribe).toHaveBeenCalledTimes(1);
    expect(getRoomState).toHaveBeenCalledTimes(1);
    await vi.waitFor(() => expect(onRoomState).toHaveBeenCalledTimes(1));

    // Socket drops, token rotates while offline, then reconnect fires.
    setRoomToken('room-1', 'tok-v2');
    capturedConfig.beforeConnect(fake);
    expect(fake.connectHeaders['X-Player-Token']).toBe('tok-v2');
    capturedConfig.onConnect();

    expect(fake.subscribe).toHaveBeenCalledTimes(2);
    expect(fake.subscribe.mock.calls[1][0]).toBe('/topic/rooms/room-1');
    expect(getRoomState).toHaveBeenCalledTimes(2);
    await vi.waitFor(() => expect(onRoomState).toHaveBeenCalledTimes(2));
    expect(onStatus).toHaveBeenLastCalledWith('connected');
  });

  it('probes state after an unexpected socket close and reports a 404 resync error', async () => {
    setRoomToken('room-1', 'tok');
    const notFound = Object.assign(new Error('Room not found'), { status: 404 });
    const { capturedConfig, fake, onRoomState, onStatus, onResyncError, getRoomState } = setup();

    capturedConfig.beforeConnect(fake);
    capturedConfig.onConnect();
    // Let the connect-time resync settle before the socket drops.
    await vi.waitFor(() => expect(onRoomState).toHaveBeenCalledTimes(1));
    expect(getRoomState).toHaveBeenCalledTimes(1);

    getRoomState.mockRejectedValueOnce(notFound);
    capturedConfig.onWebSocketClose();

    expect(onStatus).toHaveBeenCalledWith('disconnected');
    await vi.waitFor(() => expect(onResyncError).toHaveBeenCalledWith(notFound));
    expect(getRoomState).toHaveBeenCalledTimes(2);
  });

  it('unsubscribes and deactivates cleanly, ignoring late events', async () => {
    setRoomToken('room-1', 'tok');
    const { client, fake, unsubscribe, capturedConfig, onRoomState, onStatus } = setup();
    client.activate();
    capturedConfig.onConnect();
    onRoomState.mockClear();

    await client.deactivate();

    expect(unsubscribe).toHaveBeenCalledTimes(1);
    expect(fake.deactivate).toHaveBeenCalledTimes(1);
    expect(onStatus).toHaveBeenCalledWith('disconnected');

    const [, handler] = fake.subscribe.mock.calls[0];
    handler({ body: JSON.stringify({ type: 'ROOM_STATE', payload: { roomPhase: 'PLAYING' } }) });
    expect(onRoomState).not.toHaveBeenCalled();
  });
});
