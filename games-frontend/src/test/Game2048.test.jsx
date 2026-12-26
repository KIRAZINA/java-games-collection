vi.mock('../hooks/useRoomSocket.js', async () => {
  const mod = await import('./roomSocketMock.js');
  return { useRoomSocket: mod.useRoomSocket };
});

import { render, screen, waitFor, fireEvent, act } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { vi, describe, it, expect, beforeEach, afterEach } from 'vitest';
import { Game2048 } from '../components/Game2048.jsx';

// ─── Mock the API module ──────────────────────────────────────────────────────
vi.mock('../api/api.js', () => ({
  game2048Api: {
    createSession: vi.fn(),
    move: vi.fn(),
    reset: vi.fn(),
    closeSession: vi.fn(),
  },
  roomsApi: {
    getRoomState: vi.fn(),
    getRoomProgress: vi.fn(),
    registerSession: vi.fn(),
    rematch: vi.fn(),
  },
}));

import { game2048Api, roomsApi } from '../api/api.js';

// ─── Shared test state fixtures ───────────────────────────────────────────────
const initialState = {
  sessionId: 'sess-2048',
  board: [
    [0, 0, 0, 0],
    [0, 2, 0, 0],
    [0, 0, 0, 4],
    [0, 0, 0, 0]
  ],
  tiles: [
    { row: 1, col: 1, value: 2 },
    { row: 2, col: 3, value: 4 }
  ],
  score: 10,
  moved: false,
  gameOver: false
};

const gameOverState = {
  ...initialState,
  gameOver: true
};

describe('Game2048 Component', () => {
  const user = userEvent.setup();

  beforeEach(() => {
    vi.clearAllMocks();
    game2048Api.createSession.mockResolvedValue(initialState);
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  // ── Rendering ──────────────────────────────────────────────────────────────

  it('renders loading state initially', () => {
    game2048Api.createSession.mockReturnValue(new Promise(() => {}));
    render(<Game2048 />);
    expect(screen.getByText('Loading')).toBeInTheDocument();
  });

  it('renders 16 grid cells and state details after creation', async () => {
    render(<Game2048 />);
    await waitFor(() => expect(screen.getByText('Score: 10')).toBeInTheDocument());

    // Check cells: there should be 16 tiles
    for (let i = 0; i < 16; i++) {
      expect(document.getElementById(`g2048-tile-${i}`)).toBeInTheDocument();
    }

    // Verify cell contents based on tiles
    // index 5 (row 1, col 1) should be 2
    expect(document.getElementById('g2048-tile-5')).toHaveTextContent('2');
    // index 11 (row 2, col 3) should be 4
    expect(document.getElementById('g2048-tile-11')).toHaveTextContent('4');
    // index 0 should be empty
    expect(document.getElementById('g2048-tile-0')).toHaveTextContent('');
  });

  // ── Score updates from state ───────────────────────────────────────────────

  it('score updates from state', async () => {
    render(<Game2048 />);
    await waitFor(() => expect(screen.getByText('Score: 10')).toBeInTheDocument());
  });

  // ── Keyboard Moves ─────────────────────────────────────────────────────────

  it('arrow key UP triggers move UP', async () => {
    game2048Api.move.mockResolvedValue({
      ...initialState,
      score: 14,
      moved: true,
      tiles: [
        { row: 0, col: 1, value: 2 },
        { row: 0, col: 3, value: 4 }
      ]
    });

    render(<Game2048 />);
    await waitFor(() => expect(screen.getByText('Score: 10')).toBeInTheDocument());

    fireEvent.keyDown(window, { key: 'ArrowUp' });

    await waitFor(() => {
      expect(game2048Api.move).toHaveBeenCalledWith('sess-2048', 'UP');
      expect(screen.getByText('Score: 14')).toBeInTheDocument();
    });
  });

  it('arrow key DOWN triggers move DOWN', async () => {
    game2048Api.move.mockResolvedValue(initialState);
    render(<Game2048 />);
    await waitFor(() => expect(screen.getByText('Score: 10')).toBeInTheDocument());

    fireEvent.keyDown(window, { key: 'ArrowDown' });

    await waitFor(() => {
      expect(game2048Api.move).toHaveBeenCalledWith('sess-2048', 'DOWN');
    });
  });

  it('arrow key LEFT triggers move LEFT', async () => {
    game2048Api.move.mockResolvedValue(initialState);
    render(<Game2048 />);
    await waitFor(() => expect(screen.getByText('Score: 10')).toBeInTheDocument());

    fireEvent.keyDown(window, { key: 'ArrowLeft' });

    await waitFor(() => {
      expect(game2048Api.move).toHaveBeenCalledWith('sess-2048', 'LEFT');
    });
  });

  it('arrow key RIGHT triggers move RIGHT', async () => {
    game2048Api.move.mockResolvedValue(initialState);
    render(<Game2048 />);
    await waitFor(() => expect(screen.getByText('Score: 10')).toBeInTheDocument());

    fireEvent.keyDown(window, { key: 'ArrowRight' });

    await waitFor(() => {
      expect(game2048Api.move).toHaveBeenCalledWith('sess-2048', 'RIGHT');
    });
  });

  // ── Button Moves ───────────────────────────────────────────────────────────

  it('clicking move-pad buttons triggers move API calls', async () => {
    game2048Api.move.mockResolvedValue(initialState);
    render(<Game2048 />);
    await waitFor(() => expect(screen.getByText('Score: 10')).toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: '↑' }));
    expect(game2048Api.move).toHaveBeenLastCalledWith('sess-2048', 'UP');

    await user.click(screen.getByRole('button', { name: '←' }));
    expect(game2048Api.move).toHaveBeenLastCalledWith('sess-2048', 'LEFT');

    await user.click(screen.getByRole('button', { name: '→' }));
    expect(game2048Api.move).toHaveBeenLastCalledWith('sess-2048', 'RIGHT');

    await user.click(screen.getByRole('button', { name: '↓' }));
    expect(game2048Api.move).toHaveBeenLastCalledWith('sess-2048', 'DOWN');
  });

  // ── Reset ──────────────────────────────────────────────────────────────────

  it('clicking reset button triggers reset API', async () => {
    game2048Api.reset.mockResolvedValue({
      ...initialState,
      score: 0
    });

    render(<Game2048 />);
    await waitFor(() => expect(screen.getByText('Score: 10')).toBeInTheDocument());

    const resetButton = screen.getByRole('button', { name: /Reset/i });
    await user.click(resetButton);

    await waitFor(() => {
      expect(game2048Api.reset).toHaveBeenCalledWith('sess-2048');
      expect(screen.getByText('Score: 0')).toBeInTheDocument();
    });
  });

  // ── Game Over state ────────────────────────────────────────────────────────

  it('shows game over text and disables move actions when gameOver=true', async () => {
    game2048Api.createSession.mockResolvedValue(gameOverState);
    render(<Game2048 />);

    await waitFor(() => {
      expect(screen.getByText('No moves left')).toBeInTheDocument();
    });

    // Make sure typing arrow keys doesn't invoke move when gameOver is true
    fireEvent.keyDown(window, { key: 'ArrowUp' });
    expect(game2048Api.move).not.toHaveBeenCalled();
  });

  // ── Error handling ─────────────────────────────────────────────────────────

  it('shows error message when API throws', async () => {
    game2048Api.createSession.mockRejectedValue(new Error('Failed to create session'));
    render(<Game2048 />);

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('Failed to create session');
    });
  });
});

// ── Settled room winner (Step 6b.3) ─────────────────────────────────────────
describe('Game2048 settled room winner', () => {
  const settledRoomState = {
    roomId: 'r-win',
    gameType: 'TWENTY_FORTY_EIGHT',
    state: 'PLAYING',
    playerCount: 1,
    players: [{ playerId: 'p-1', playerName: 'Alice', metrics: { score: 4242 } }],
    roomPhase: 'GAME_OVER',
    timeRemaining: 0,
    gameStartTime: 0,
    allPlayersReady: true,
    readyCount: 1,
    totalPlayers: 1,
    winnerId: 'p-1',
    winnerScore: 4242,
  };

  beforeEach(() => {
    vi.clearAllMocks();
    game2048Api.createSession.mockResolvedValue(initialState);
    // registerSession(...).catch(...) runs on mount for any roomId
    roomsApi.registerSession.mockResolvedValue(undefined);
    roomsApi.getRoomProgress.mockResolvedValue({
      roomPhase: 'GAME_OVER',
      timeRemaining: 0,
      players: [],
    });
  });

  it('shows the winner reported by GET /state once the room settles', async () => {
    roomsApi.getRoomState.mockResolvedValue(settledRoomState);
    render(<Game2048 roomId="r-win" playerId="p-1" playerName="Alice" />);

    // The room settles on the scheduler: first state tick lands ~1s after mount
    expect(await screen.findByText("Time's Up!", {}, { timeout: 4000 })).toBeInTheDocument();
    expect(await screen.findByRole('status', {}, { timeout: 4000 })).toHaveTextContent(
      'Winner: Alice (4242)'
    );
  });

  it('shows no winner line when the room settles without an extractable winner', async () => {
    roomsApi.getRoomState.mockResolvedValue({
      ...settledRoomState,
      winnerId: null,
      winnerScore: null,
    });
    render(<Game2048 roomId="r-win" playerId="p-1" playerName="Alice" />);

    expect(await screen.findByText("Time's Up!", {}, { timeout: 4000 })).toBeInTheDocument();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });

  it('calls roomsApi.rematch on click and shows visible error on 409/403', async () => {
    const user = userEvent.setup();
    roomsApi.getRoomState.mockResolvedValue(settledRoomState);
    const conflict = new Error('Room is not in GAME_OVER phase');
    conflict.status = 409;
    const forbidden = new Error('Invalid or missing player token');
    forbidden.status = 403;
    roomsApi.rematch.mockRejectedValueOnce(conflict).mockRejectedValueOnce(forbidden);

    render(<Game2048 roomId="r-win" playerId="p-1" playerName="Alice" />);

    const rematchBtn = await screen.findByRole('button', { name: /Play Again \/ Rematch/i });
    await user.click(rematchBtn);
    expect(roomsApi.rematch).toHaveBeenCalledWith('r-win', 'p-1');
    expect(await screen.findByRole('alert')).toHaveTextContent('Room is not in GAME_OVER phase');

    await user.click(rematchBtn);
    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid or missing player token');
  });

  it('transitions back to lobby when ROOM_STATE returns LOBBY after GAME_OVER', async () => {
    const { roomSocketMock } = await import('./roomSocketMock.js');
    const onRematchToLobby = vi.fn();
    roomsApi.getRoomState.mockResolvedValue(settledRoomState);

    render(
      <Game2048
        roomId="r-win"
        playerId="p-1"
        playerName="Alice"
        onRematchToLobby={onRematchToLobby}
      />
    );

    expect(await screen.findByText("Time's Up!", {}, { timeout: 4000 })).toBeInTheDocument();
    await act(async () => {
      roomSocketMock.emitRoomState({ ...settledRoomState, roomPhase: 'LOBBY', winnerId: null, winnerScore: null });
    });
    await waitFor(() => expect(onRematchToLobby).toHaveBeenCalledWith('r-win', '2048'));
  });
});
