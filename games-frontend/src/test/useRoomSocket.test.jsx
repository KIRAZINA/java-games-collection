import { render, screen, act } from '@testing-library/react';
import { vi, describe, it, expect, beforeEach, afterEach } from 'vitest';

vi.mock('../api/wsClient.js', () => ({
  createRoomClient: vi.fn(),
}));

import { createRoomClient } from '../api/wsClient.js';
import { useRoomSocket } from '../hooks/useRoomSocket.js';

let lastSocket;

function makeSocket() {
  const socket = {
    activate: vi.fn(),
    deactivate: vi.fn(() => Promise.resolve()),
    resync: vi.fn(),
    opts: null,
  };
  return socket;
}

function Harness({ roomId = 'room-1', playerId = 'player-1', callbacks }) {
  const { status, resync } = useRoomSocket(roomId, playerId, callbacks);
  return (
    <div>
      <span data-testid="status">{status}</span>
      <button onClick={resync}>resync</button>
    </div>
  );
}

describe('useRoomSocket', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    lastSocket = makeSocket();
    createRoomClient.mockImplementation((opts) => {
      lastSocket.opts = opts;
      return lastSocket;
    });
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('creates and activates a client for the room and exposes connection status', () => {
    render(<Harness callbacks={{}} />);

    expect(createRoomClient).toHaveBeenCalledTimes(1);
    expect(lastSocket.opts.roomId).toBe('room-1');
    expect(lastSocket.opts.playerId).toBe('player-1');
    expect(lastSocket.activate).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId('status')).toHaveTextContent('connecting');

    act(() => {
      lastSocket.opts.onStatus('connected');
    });
    expect(screen.getByTestId('status')).toHaveTextContent('connected');
  });

  it('routes room state and presence callbacks to the latest callbacks', () => {
    const firstState = vi.fn();
    const firstPresence = vi.fn();
    const secondState = vi.fn();
    const secondPresence = vi.fn();

    const { rerender } = render(
      <Harness callbacks={{ onRoomState: firstState, onPresence: firstPresence }} />
    );

    act(() => {
      lastSocket.opts.onRoomState({ roomPhase: 'PLAYING' });
      lastSocket.opts.onPresence({ playerId: 'p-2', connected: true });
    });
    expect(firstState).toHaveBeenCalledWith({ roomPhase: 'PLAYING' });
    expect(firstPresence).toHaveBeenCalledWith({ playerId: 'p-2', connected: true });

    rerender(<Harness callbacks={{ onRoomState: secondState, onPresence: secondPresence }} />);
    act(() => {
      lastSocket.opts.onRoomState({ roomPhase: 'GAME_OVER' });
      lastSocket.opts.onPresence({ playerId: 'p-2', connected: false });
    });
    expect(secondState).toHaveBeenCalledWith({ roomPhase: 'GAME_OVER' });
    expect(secondPresence).toHaveBeenCalledWith({ playerId: 'p-2', connected: false });
    expect(firstState).toHaveBeenCalledTimes(1);
  });

  it('deactivates the client cleanly on unmount', () => {
    const { unmount } = render(<Harness callbacks={{}} />);
    expect(lastSocket.deactivate).not.toHaveBeenCalled();

    unmount();
    expect(lastSocket.deactivate).toHaveBeenCalledTimes(1);
  });

  it('deactivates the old client and creates a new one when the room changes', () => {
    const first = makeSocket();
    const second = makeSocket();
    createRoomClient
      .mockImplementationOnce((opts) => { first.opts = opts; return first; })
      .mockImplementationOnce((opts) => { second.opts = opts; return second; });

    const { rerender } = render(<Harness roomId="room-1" callbacks={{}} />);
    rerender(<Harness roomId="room-2" callbacks={{}} />);

    expect(first.deactivate).toHaveBeenCalledTimes(1);
    expect(second.activate).toHaveBeenCalledTimes(1);
    expect(second.opts.roomId).toBe('room-2');
  });

  it('does not connect until both roomId and playerId are present', () => {
    render(<Harness roomId={null} playerId="player-1" callbacks={{}} />);
    expect(createRoomClient).not.toHaveBeenCalled();
    expect(screen.getByTestId('status')).toHaveTextContent('disconnected');
  });

  it('stops retrying and reports the error when resync returns 404', () => {
    const onError = vi.fn();
    render(<Harness callbacks={{ onError }} />);

    act(() => {
      lastSocket.opts.onResyncError(Object.assign(new Error('not found'), { status: 404 }));
    });

    expect(onError).toHaveBeenCalledTimes(1);
    expect(lastSocket.deactivate).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId('status')).toHaveTextContent('disconnected');
  });

  it('treats a 403 resync as auth loss and stops reconnecting', () => {
    const onAuthLost = vi.fn();
    const onError = vi.fn();
    render(<Harness callbacks={{ onAuthLost, onError }} />);

    act(() => {
      lastSocket.opts.onResyncError(Object.assign(new Error('forbidden'), { status: 403 }));
    });

    expect(onAuthLost).toHaveBeenCalledTimes(1);
    expect(onError).not.toHaveBeenCalled();
    expect(lastSocket.deactivate).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId('status')).toHaveTextContent('disconnected');
  });

  it('exposes a resync function that delegates to the active client', () => {
    render(<Harness callbacks={{}} />);
    screen.getByRole('button', { name: 'resync' }).click();
    expect(lastSocket.resync).toHaveBeenCalledTimes(1);
  });
});
