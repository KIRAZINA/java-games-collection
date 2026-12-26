import { useCallback, useEffect, useRef, useState } from 'react';
import { createRoomClient } from '../api/wsClient.js';

/**
 * React binding around the STOMP room client. Connects only while both roomId
 * and playerId are present, keeps callbacks fresh without reconnecting, and
 * cleanly deactivates the client on unmount or room change.
 */
export function useRoomSocket(roomId, playerId, callbacks = {}) {
  const [status, setStatus] = useState(roomId ? 'connecting' : 'disconnected');
  const callbacksRef = useRef(callbacks);
  callbacksRef.current = callbacks;
  const clientRef = useRef(null);

  useEffect(() => {
    if (!roomId || !playerId) {
      setStatus('disconnected');
      clientRef.current = null;
      return undefined;
    }

    let cancelled = false;
    setStatus('connecting');

    const socket = createRoomClient({
      roomId,
      playerId,
      onRoomState: (payload) => {
        if (!cancelled) callbacksRef.current.onRoomState?.(payload);
      },
      onPresence: (payload) => {
        if (!cancelled) callbacksRef.current.onPresence?.(payload);
      },
      onError: (payload) => {
        if (!cancelled) callbacksRef.current.onError?.(payload);
      },
      onAuthLost: () => {
        if (!cancelled) callbacksRef.current.onAuthLost?.();
      },
      onResyncError: (err) => {
        if (cancelled) return;
        if (err?.status === 403) {
          // Token rejected on the resync request: treat as auth loss and stop
          // the reconnect loop instead of retrying with a dead credential.
          void socket.deactivate();
          setStatus('disconnected');
          callbacksRef.current.onAuthLost?.();
          return;
        }
        callbacksRef.current.onError?.(err);
        if (err?.status === 404) {
          // A deleted room will never recover; stop automatic reconnects.
          void socket.deactivate();
          setStatus('disconnected');
        }
      },
      onStatus: (nextStatus) => {
        if (!cancelled) setStatus(nextStatus);
      },
    });

    clientRef.current = socket;
    socket.activate();

    return () => {
      cancelled = true;
      clientRef.current = null;
      void socket.deactivate();
    };
  }, [roomId, playerId]);

  const resync = useCallback(() => clientRef.current?.resync(), []);

  return { status, resync };
}
