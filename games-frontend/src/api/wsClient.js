import { Client, ReconnectionTimeMode } from '@stomp/stompjs';
import { roomsApi, tokenForPath } from './api.js';

export const ROOM_DESTINATION_PREFIX = '/topic/rooms/';

const ROOM_EVENT_TYPES = new Set([
  'ROOM_STATE',
  'PHASE_CHANGED',
  'PLAYER_JOINED',
  'PLAYER_LEFT',
  'PLAYER_READY',
]);

/**
 * Resolve the native WebSocket endpoint. When VITE_API_BASE_URL is configured
 * (for example http://localhost:8080 or https://api.example.com), reuse its
 * host with a ws/wss scheme and append /ws. Otherwise use the page origin so
 * Nginx / the Vite dev proxy can forward /ws to the backend.
 */
export function resolveWebSocketUrl(
  apiBase = import.meta.env.VITE_API_BASE_URL,
  loc = typeof window !== 'undefined'
    ? window.location
    : { protocol: 'http:', host: 'localhost' }
) {
  if (apiBase) {
    try {
      const base = new URL(apiBase, `${loc.protocol}//${loc.host}`);
      const secure = base.protocol === 'https:' || base.protocol === 'wss:';
      return `${secure ? 'wss:' : 'ws:'}//${base.host}/ws`;
    } catch {
      // Fall through to the page origin if the configured base is invalid.
    }
  }
  const protocol = loc.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${protocol}//${loc.host}/ws`;
}

/**
 * Creates a STOMP room client bound to one room. The client:
 *  - re-reads the latest room token from sessionStorage before every connect
 *    attempt, so token rotation (POST /ready) is picked up on reconnect;
 *  - subscribes to /topic/rooms/{roomId} on every (re)connect;
 *  - performs one side-effect-free GET /api/rooms/{roomId}/state resync on
 *    every (re)connect to recover any events missed while offline;
 *  - routes room events to onRoomState and PRESENCE events to onPresence.
 */
export function createRoomClient({
  roomId,
  playerId,
  onRoomState,
  onPresence,
  onStatus,
  onAuthLost,
  onResyncError,
  onError,
  getRoomState = roomsApi.getRoomState,
  getToken = tokenForPath,
  clientFactory = (config) => new Client(config),
} = {}) {
  const destination = `${ROOM_DESTINATION_PREFIX}${roomId}`;
  let disposed = false;
  let subscription = null;
  let resyncSeq = 0;

  const resync = async () => {
    if (disposed) return;
    const requestId = ++resyncSeq;
    try {
      const state = await getRoomState(roomId);
      if (!disposed && requestId === resyncSeq) {
        onRoomState?.(state);
      }
    } catch (err) {
      if (!disposed && requestId === resyncSeq) {
        onResyncError?.(err);
      }
    }
  };

  const client = clientFactory({
    brokerURL: resolveWebSocketUrl(),
    reconnectDelay: 2000,
    maxReconnectDelay: 10000,
    reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
    beforeConnect: (target = client) => {
      const token = getToken(`/api/rooms/${roomId}`);
      if (!token) {
        target.connectHeaders = {};
        onAuthLost?.();
        onStatus?.('disconnected');
        // Abort this connect attempt and stop the reconnect loop; there is no
        // credential to authenticate with until the room is rejoined.
        void target.deactivate();
        return;
      }
      target.connectHeaders = {
        roomId,
        playerId,
        'X-Player-Token': token,
      };
    },
    onConnect: () => {
      if (disposed) return;
      onStatus?.('connected');
      subscription = client.subscribe(destination, (message) => {
        if (disposed) return;
        let event;
        try {
          event = JSON.parse(message.body);
        } catch {
          return;
        }
        if (!event || !event.type) return;
        if (ROOM_EVENT_TYPES.has(event.type)) {
          onRoomState?.(event.payload);
        } else if (event.type === 'PRESENCE') {
          onPresence?.(event.payload);
        } else if (event.type === 'ERROR') {
          onError?.(event.payload);
        }
      });
      void resync();
    },
    onDisconnect: () => {
      if (!disposed) onStatus?.('disconnected');
    },
    onWebSocketClose: () => {
      if (disposed) return;
      onStatus?.('disconnected');
      // Probe /state once after losing the socket. Transient failures are
      // ignored (the reconnect loop retries); a 404 lets the hook stop
      // reconnecting and surface "room no longer exists" after a backend
      // restart wiped the in-memory room.
      void resync();
    },
    onWebSocketError: () => {
      if (!disposed) onStatus?.('disconnected');
    },
    onStompError: () => {
      if (disposed) return;
      onStatus?.('disconnected');
      void resync();
    },
  });

  const activate = () => {
    if (disposed) return;
    onStatus?.('connecting');
    client.activate();
  };

  const deactivate = () => {
    disposed = true;
    try {
      subscription?.unsubscribe?.();
    } catch {
      // The broker may already have dropped the subscription on disconnect.
    }
    subscription = null;
    onStatus?.('disconnected');
    return Promise.resolve(client.deactivate()).catch(() => {});
  };

  return { client, destination, activate, deactivate, resync };
}
