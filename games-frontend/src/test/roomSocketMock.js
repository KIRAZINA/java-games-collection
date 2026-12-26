import { useEffect, useRef, useState } from 'react';
import { roomsApi } from '../api/api.js';

/**
 * Test double for useRoomSocket. It mimics the real hook's connect-time
 * behaviour: one side-effect-free GET /state resync whenever the room/player
 * changes (standing in for the STOMP onConnect resync), plus controllable
 * status and event dispatch for component tests.
 */
export const roomSocketMock = {
  current: null,
  instances: [],
  reset() {
    this.current = null;
    this.instances = [];
  },
  emitRoomState(payload) {
    this.current?.callbacks.onRoomState?.(payload);
  },
  emitPresence(payload) {
    this.current?.callbacks.onPresence?.(payload);
  },
  emitError(err) {
    this.current?.callbacks.onError?.(err);
  },
  emitAuthLost() {
    this.current?.callbacks.onAuthLost?.();
  },
  setStatus(status) {
    this.current?.setStatus(status);
  },
};

export function useRoomSocket(roomId, playerId, callbacks = {}) {
  const [status, setStatus] = useState(roomId && playerId ? 'connected' : 'disconnected');
  const callbacksRef = useRef(callbacks);
  callbacksRef.current = callbacks;

  useEffect(() => {
    if (!roomId || !playerId) {
      setStatus('disconnected');
      return undefined;
    }

    let cancelled = false;
    setStatus('connected');
    const entry = {
      roomId,
      playerId,
      resyncCount: 0,
      callbacks: {
        get onRoomState() { return callbacksRef.current.onRoomState; },
        get onPresence() { return callbacksRef.current.onPresence; },
        get onError() { return callbacksRef.current.onError; },
        get onAuthLost() { return callbacksRef.current.onAuthLost; },
      },
      setStatus: (next) => {
        if (!cancelled) setStatus(next);
      },
      async resync() {
        entry.resyncCount += 1;
        try {
          const state = await roomsApi.getRoomState(roomId);
          if (!cancelled) callbacksRef.current.onRoomState?.(state);
          return state;
        } catch (err) {
          if (!cancelled) callbacksRef.current.onError?.(err);
          return undefined;
        }
      },
    };

    roomSocketMock.current = entry;
    roomSocketMock.instances.push(entry);
    void entry.resync();

    return () => {
      cancelled = true;
      if (roomSocketMock.current === entry) roomSocketMock.current = null;
    };
  }, [roomId, playerId]);

  return {
    status,
    resync: () => roomSocketMock.current?.resync(),
  };
}
