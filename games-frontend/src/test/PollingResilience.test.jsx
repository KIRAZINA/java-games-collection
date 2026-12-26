import { render, screen, act, waitFor } from '@testing-library/react';
import { vi, describe, it, expect, beforeEach, afterEach } from 'vitest';
import { Blackjack } from '../components/Blackjack.jsx';
import { Minesweeper } from '../components/Minesweeper.jsx';
import { Game2048 } from '../components/Game2048.jsx';

vi.mock('../api/api.js', () => ({
  blackjackApi: {
    createSession: vi.fn(), getState: vi.fn(), startRound: vi.fn(),
    placeBet: vi.fn(), hit: vi.fn(), stand: vi.fn(), closeSession: vi.fn(),
  },
  minesweeperApi: {
    createSession: vi.fn(), getState: vi.fn(), open: vi.fn(), toggleFlag: vi.fn(),
    reset: vi.fn(), nextBoard: vi.fn(), closeSession: vi.fn(),
  },
  game2048Api: {
    createSession: vi.fn(), getState: vi.fn(), move: vi.fn(), reset: vi.fn(), closeSession: vi.fn(),
  },
  roomsApi: {
    getRoomState: vi.fn(), getRoomProgress: vi.fn(), registerSession: vi.fn(),
    markReady: vi.fn(), leaveRoom: vi.fn(),
  },
}));

vi.mock('../hooks/useRoomSocket.js', async () => {
  const mod = await import('./roomSocketMock.js');
  return { useRoomSocket: mod.useRoomSocket };
});

import { blackjackApi, minesweeperApi, game2048Api, roomsApi } from '../api/api.js';
import { roomSocketMock } from './roomSocketMock.js';

const bettingState = {
  sessionId: 'bj-1', phase: 'BETTING', winner: 'NONE', difficulty: 'BASIC',
  balance: 100, currentBet: 0, playerCards: [], playerValue: 0,
  dealerCards: [], dealerValue: null, cardsRemaining: 52, canContinue: true,
  notifications: [],
};

const minesweeperState = {
  sessionId: 'ms-1', rows: 9, cols: 9, totalMines: 10, flagsPlaced: 0,
  remainingMines: 10, firstClickDone: false, gameOver: false, won: false,
  boardsCleared: 0, score: 0, isLocked: false,
  cells: Array.from({ length: 81 }, (_, i) => ({
    row: Math.floor(i / 9), col: i % 9, state: 'COVERED', adjacentMines: 0, mine: false,
  })),
};

const g2048State = {
  sessionId: 'g-1', size: 4, score: 0, gameOver: false, moved: false,
  movesMade: 0, tiles: [{ row: 0, col: 0, value: 2 }], iceBlockCount: 0,
};

const playingState = { roomPhase: 'PLAYING', timeRemaining: 60, players: [] };

function errWithStatus(status, message) {
  return Object.assign(new Error(message), { status });
}

async function flushMicrotasks() {
  await act(async () => {});
}

describe('Area 3 - WebSocket room updates and error resilience', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    roomSocketMock.reset();
    blackjackApi.createSession.mockResolvedValue(bettingState);
    minesweeperApi.createSession.mockResolvedValue(minesweeperState);
    game2048Api.createSession.mockResolvedValue(g2048State);
    roomsApi.getRoomState.mockResolvedValue(playingState);
    roomsApi.registerSession.mockResolvedValue({});
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  // ── Unmount cleanup ────────────────────────────────────────────────

  it('unmounting before the initial resync resolves issues no further requests and warns nothing', async () => {
    const errSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    let resolvePoll;
    roomsApi.getRoomState.mockReturnValue(new Promise((res) => { resolvePoll = res; }));

    const { unmount } = render(
      <Blackjack roomId="r-1" playerId="p-1" playerName="Pat" />
    );
    await flushMicrotasks();

    // One connect-time resync GET /state, no polling interval.
    expect(roomsApi.getRoomState).toHaveBeenCalledTimes(1);
    expect(roomsApi.getRoomProgress).not.toHaveBeenCalled();

    unmount();
    resolvePoll(playingState);
    await flushMicrotasks();

    expect(roomsApi.getRoomState).toHaveBeenCalledTimes(1);
    expect(roomsApi.getRoomProgress).not.toHaveBeenCalled();
    expect(errSpy).not.toHaveBeenCalled();
    errSpy.mockRestore();
  });

  // ── 404: room gone ─────────────────────────────────────────────────

  it('Blackjack: resync 404 shows "room no longer exists" and stops resyncing (no stuck spinner)', async () => {
    const gone = errWithStatus(404, 'Room not found: r-1');
    roomsApi.getRoomState.mockRejectedValue(gone);

    render(<Blackjack roomId="r-1" playerId="p-1" playerName="Pat" />);
    await flushMicrotasks();

    expect(screen.getByRole('alert')).toHaveTextContent(/room no longer exists/i);
    expect(screen.queryByText('Waiting for players')).not.toBeInTheDocument();
    expect(roomsApi.getRoomState).toHaveBeenCalledTimes(1);

    await flushMicrotasks();
    expect(roomsApi.getRoomState).toHaveBeenCalledTimes(1);
  });

  it('Minesweeper: resync 404 shows "room no longer exists" and stops resyncing', async () => {
    const gone = errWithStatus(404, 'Room not found: r-2');
    roomsApi.getRoomState.mockRejectedValue(gone);

    render(<Minesweeper roomId="r-2" playerId="p-1" playerName="Pat" />);
    await flushMicrotasks();

    expect(screen.getByRole('alert')).toHaveTextContent(/room no longer exists/i);
    expect(screen.queryByText('Waiting for players')).not.toBeInTheDocument();
    await flushMicrotasks();
    expect(roomsApi.getRoomState).toHaveBeenCalledTimes(1);
  });

  it('Game2048: resync 404 shows "room no longer exists" and stops resyncing', async () => {
    const gone = errWithStatus(404, 'Room not found: r-3');
    roomsApi.getRoomState.mockRejectedValue(gone);

    render(<Game2048 roomId="r-3" playerId="p-1" playerName="Pat" />);
    await flushMicrotasks();

    expect(screen.getByRole('alert')).toHaveTextContent(/room no longer exists/i);
    expect(screen.queryByText('Waiting for players')).not.toBeInTheDocument();
    await flushMicrotasks();
    expect(roomsApi.getRoomState).toHaveBeenCalledTimes(1);
  });

  // ── transient errors ───────────────────────────────────────────────

  it('a transient 500 resync failure does not tear down the live game', async () => {
    roomsApi.getRoomState.mockRejectedValueOnce(errWithStatus(500, 'boom'));

    render(<Blackjack roomId="r-1" playerId="p-1" playerName="Pat" />);
    await waitFor(() => expect(screen.getByText('Waiting for players')).toBeInTheDocument());

    expect(roomsApi.getRoomState).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();

    // The STOMP socket is independent of the failed resync GET; a subsequent
    // live ROOM_STATE event still starts the game.
    act(() => {
      roomSocketMock.emitRoomState({ roomPhase: 'PLAYING', players: [] });
    });
    expect(screen.queryByText('Waiting for players')).not.toBeInTheDocument();
    expect(screen.getByText('BETTING')).toBeInTheDocument();
  });

  it('auth loss surfaces an invalid-token message', async () => {
    render(<Blackjack roomId="r-1" playerId="p-1" playerName="Pat" />);
    await waitFor(() => expect(screen.getByText('BETTING')).toBeInTheDocument());

    act(() => {
      roomSocketMock.emitAuthLost();
    });

    expect(screen.getByRole('alert')).toHaveTextContent(/invalid or missing player token/i);
  });

  // ── live STOMP updates replace polling ─────────────────────────────

  it('Minesweeper applies live ROOM_STATE events without polling', async () => {
    roomsApi.getRoomState.mockResolvedValue({
      roomPhase: 'LOBBY', timeRemaining: 0, players: [],
    });

    render(<Minesweeper roomId="r-live" playerId="p-1" playerName="Pat" />);
    await waitFor(() => expect(screen.getByText('Waiting for players')).toBeInTheDocument());

    act(() => {
      roomSocketMock.emitRoomState({
        roomPhase: 'PLAYING',
        timeRemaining: 42,
        players: [
          {
            playerId: 'p-2',
            playerName: 'Opponent',
            metrics: { score: 30, clearedFields: 5, boardsCleared: 1, gameOver: false, won: false, isLocked: false },
          },
        ],
      });
    });

    expect(screen.queryByText('Waiting for players')).not.toBeInTheDocument();
    expect(screen.getByText('0:42')).toBeInTheDocument();
    expect(screen.getByText('Opponent')).toBeInTheDocument();
    expect(screen.getByText('Score: 30')).toBeInTheDocument();
    // No polling endpoints were touched after the single connect resync.
    expect(roomsApi.getRoomState).toHaveBeenCalledTimes(1);
    expect(roomsApi.getRoomProgress).not.toHaveBeenCalled();
  });

  it('shows connection status while the room socket is connecting or reconnecting', async () => {
    render(<Blackjack roomId="r-1" playerId="p-1" playerName="Pat" />);
    await waitFor(() => expect(screen.getByText('BETTING')).toBeInTheDocument());

    act(() => {
      roomSocketMock.setStatus('connecting');
    });
    expect(screen.getByText('Connecting…')).toBeInTheDocument();

    act(() => {
      roomSocketMock.setStatus('disconnected');
    });
    expect(screen.getByText('Reconnecting…')).toBeInTheDocument();

    act(() => {
      roomSocketMock.setStatus('connected');
    });
    expect(screen.queryByText('Reconnecting…')).not.toBeInTheDocument();
  });
});
