import { useEffect, useState } from 'react';
import { Welcome } from './components/Welcome.jsx';
import { RoomLobby } from './components/RoomLobby.jsx';
import { Blackjack } from './components/Blackjack.jsx';
import { Minesweeper } from './components/Minesweeper.jsx';
import { Game2048 } from './components/Game2048.jsx';
import { ConfirmNavigationModal } from './components/ConfirmNavigationModal.jsx';
import { SiteFooter } from './components/SiteFooter.jsx';
import { roomsApi, setRoomToken, clearRoomToken, rehydrateRoomTokens } from './api/api.js';

const GAME_TYPE_MAP = {
  blackjack: 'BLACKJACK',
  minesweeper: 'MINESWEEPER',
  '2048': 'TWENTY_FORTY_EIGHT',
};

const DEFAULT_SETTINGS = {
  blackjack: { settings: { initialBalance: 100, difficulty: 'BASIC' }, maxPlayers: 4 },
  minesweeper: { settings: { rows: 9, cols: 9, mines: 10 }, maxPlayers: 2 },
  '2048': { settings: {}, maxPlayers: 2 },
};

const PLAYER_ID_STORAGE_KEY = 'playerId';

function generatePlayerId() {
  return `player-${
    globalThis.crypto?.randomUUID?.() ??
    `${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
  }`;
}

function resolvePlayerId() {
  const generated = generatePlayerId();
  try {
    const existing = sessionStorage.getItem(PLAYER_ID_STORAGE_KEY);
    if (existing) return existing;
    sessionStorage.setItem(PLAYER_ID_STORAGE_KEY, generated);
    return generated;
  } catch {
    return generated;
  }
}

function App() {
  const [page, setPage] = useState('welcome');
  const [activeGame, setActiveGame] = useState(null);
  const [currentRoom, setCurrentRoom] = useState(null);
  const [resumeRoomId, setResumeRoomId] = useState(null);
  const [pendingNavigationTarget, setPendingNavigationTarget] = useState(null);
  // F1: this used to be `useMemo(() => \`player-...\`, [])` with bracket
  // destructuring, which takes the FIRST CHARACTER of the generator's string -
  // every tab, page and context therefore shared playerId === "p", so a second
  // join/create evicted the first player and deleted their room. The lazy
  // useState initializer is StrictMode-safe; randomUUID() is [SecureContext]-
  // only, so plain-HTTP deployments (nginx listens on :80) keep the fallback.
  // Step 1.3: persist per-tab identity in sessionStorage so an F5 refresh
  // reuses the same membership; fall back to an in-memory ID if storage is
  // unavailable/restricted.
  const [playerId] = useState(resolvePlayerId);
  const [playerName, setPlayerName] = useState('');
  const [lobbyNotice, setLobbyNotice] = useState('');
  // Step 6g E: quick-play in-flight flag. Owned here (not in RoomLobby) because
  // the create call runs here, and it is what disables the Quick Play buttons
  // on both the Welcome page and the lobby while a room is being created.
  const [quickPlayInFlight, setQuickPlayInFlight] = useState(false);

  useEffect(() => {
    rehydrateRoomTokens();
  }, []);

  function handleSelectGame(game) {
    setActiveGame(game);
    if (!playerName) {
      const name = prompt('Enter your display name:', 'Player');
      setPlayerName(name || `Player-${playerId.slice(-4)}`);
    }
    setPage('lobby');
  }

  function handleSidebarClick(targetGame) {
    if (!playerName) {
      const name = prompt('Enter your display name:', 'Player');
      setPlayerName(name || `Player-${playerId.slice(-4)}`);
    }

    if (!currentRoom) {
      setResumeRoomId(null);
      setActiveGame(targetGame);
      setPage('lobby');
      return;
    }

    if (currentRoom.gameType === targetGame) {
      setActiveGame(targetGame);
      setPage('game');
      return;
    }

    setActiveGame(targetGame);
    setPendingNavigationTarget(targetGame);
  }

  async function handleConfirmNavigation() {
    const targetGame = pendingNavigationTarget;
    if (!targetGame) return;

    const room = currentRoom;
    setCurrentRoom(null);
    setResumeRoomId(null);
    setPendingNavigationTarget(null);

    if (room) {
      try {
        await roomsApi.leaveRoom(room.roomId, room.playerId);
      } catch {
        // Room may already be gone — proceed
      }
      clearRoomToken(room.roomId);
    }

    setPage('lobby');
  }

  function handleCancelNavigation() {
    setPendingNavigationTarget(null);
    if (currentRoom) {
      setActiveGame(currentRoom.gameType);
      setPage('game');
    } else {
      setPage('lobby');
    }
  }

  function handleAuthLost(message) {
    if (currentRoom) {
      clearRoomToken(currentRoom.roomId);
      setCurrentRoom(null);
    }
    setResumeRoomId(null);
    setLobbyNotice(message);
    setPage('lobby');
  }

  function handleEnterGame(enteredRoomId, gameType, options = {}) {
    setCurrentRoom({
      roomId: enteredRoomId,
      gameType,
      playerId,
      isSinglePlayer: Boolean(options.isSinglePlayer),
    });
    setResumeRoomId(null);
    setActiveGame(gameType);
    setLobbyNotice('');
    setPage('game');
  }

  function handleRematchToLobby(roomId, gameType) {
    setCurrentRoom(null);
    setActiveGame(gameType);
    setResumeRoomId(roomId);
    setLobbyNotice('');
    setPage('lobby');
  }

  async function handleQuickPlay(gameKey) {
    // Step 6g E: "click Quick Play -> nothing happens" must not be possible.
    // The flag is set before the first await so a second click cannot start a
    // second create while the first is still in flight.
    if (quickPlayInFlight) return;

    // F2: resolve the display name into a local first. setPlayerName does not
    // commit before the createRoom call below, so reading the state variable
    // here sent ownerName: "" and Part A's @NotBlank returned 400.
    const displayName =
      playerName || prompt('Enter your display name:', 'Player') || `Player-${playerId.slice(-4)}`;
    if (!playerName) setPlayerName(displayName);

    setQuickPlayInFlight(true);

    if (currentRoom) {
      try {
        await roomsApi.leaveRoom(currentRoom.roomId, currentRoom.playerId);
      } catch {}
      clearRoomToken(currentRoom.roomId);
      setCurrentRoom(null);
    }

    setActiveGame(gameKey);
    setResumeRoomId(null);
    setLobbyNotice('');
    setPage('lobby');

    const defaults = DEFAULT_SETTINGS[gameKey];
    const gameType = GAME_TYPE_MAP[gameKey];
    const gameSettings = {
      gameType,
      settings: defaults.settings,
      passwordProtected: false,
      passwordHash: '',
      allowBots: false,
      maxPlayers: 1,
      timeLimitSeconds: gameKey === 'blackjack' ? 0 : 60,
      isSinglePlayer: true,
    };
    const roomName = `${displayName}'s Practice`;

    try {
      // Step 6g E (curator-approved correction): one automatic retry instead
      // of list-routing. A 5xx loses the playerToken - it only ever existed in
      // the failed response body - and Part C keeps solo rooms out of
      // GET /api/rooms, so a ghost room can be neither found nor authenticated
      // into. Retrying the create is the path that actually heals: createRoom
      // leaves the owner's previous room first (GameRoomService.createRoom:61),
      // so the ghost is removed rather than stacked, and only a successful
      // response carries the token the game needs.
      const createOnce = () => roomsApi.createRoom(roomName, gameType, gameSettings, playerId, displayName);
      let summary = null;
      let failure = null;
      try {
        summary = await createOnce();
      } catch (err) {
        if (err?.status >= 500) {
          try {
            summary = await createOnce();
          } catch (retryErr) {
            failure = retryErr;
          }
        } else {
          failure = err;
        }
      }

      if (summary) {
        setRoomToken(summary.roomId, summary.playerToken);
        handleEnterGame(summary.roomId, gameKey, { isSinglePlayer: true });
        return;
      }
      // Both attempts failed. A 5xx may still have left a room behind, so
      // refresh the list once for visibility, then surface the message - the
      // swallowed error that made "click Quick Play, nothing happens" possible.
      if (failure?.status >= 500) {
        try {
          await roomsApi.listRooms(gameType);
        } catch {}
      }
      setLobbyNotice(failure?.message || 'Something went wrong');
      setPage('lobby');
    } finally {
      setQuickPlayInFlight(false);
    }
  }

  async function handleExitRoom() {
    if (!currentRoom) return;
    try {
      await roomsApi.leaveRoom(currentRoom.roomId, currentRoom.playerId);
    } catch {
      // Room may already be gone — proceed
    }
    clearRoomToken(currentRoom.roomId);
    setCurrentRoom(null);
    setResumeRoomId(null);
    setLobbyNotice('');
    setPage('lobby');
  }

  function handleGoHome() {
    setPage('welcome');
    setActiveGame(null);
    setCurrentRoom(null);
    setResumeRoomId(null);
    setLobbyNotice('');
    if (currentRoom) {
      roomsApi.leaveRoom(currentRoom.roomId, currentRoom.playerId).catch(() => {});
      clearRoomToken(currentRoom.roomId);
    }
  }

  const navGame = pendingNavigationTarget || activeGame;

  return (
    <main className="app-shell">
      <aside className="game-nav" aria-label="Game selection">
        <div>
          <p className="eyebrow">Games Hub</p>
          <h1>Play Desk</h1>
        </div>
        {page !== 'welcome' && (
          <button onClick={handleGoHome} style={{ marginBottom: 8 }}>
            ← Home
          </button>
        )}
        <div className="nav-buttons" role="tablist" aria-label="Available games">
          <button
            id="nav-blackjack"
            className={activeGame === 'blackjack' ? 'active' : ''}
            onClick={() => handleSidebarClick('blackjack')}
            role="tab"
            aria-selected={activeGame === 'blackjack'}
          >
            🃏 Blackjack
          </button>
          <button
            id="nav-minesweeper"
            className={activeGame === 'minesweeper' ? 'active' : ''}
            onClick={() => handleSidebarClick('minesweeper')}
            role="tab"
            aria-selected={activeGame === 'minesweeper'}
          >
            💣 Minesweeper
          </button>
          <button
            id="nav-2048"
            className={activeGame === '2048' ? 'active' : ''}
            onClick={() => handleSidebarClick('2048')}
            role="tab"
            aria-selected={activeGame === '2048'}
          >
            🔢 2048
          </button>
        </div>
        {playerName && (
          <p style={{ margin: 0, fontSize: '0.78rem', color: 'var(--text-muted)' }}>
            Playing as <strong>{playerName}</strong>
          </p>
        )}
        <SiteFooter />
      </aside>

      <section className="game-stage">
        {page === 'welcome' && (
          <Welcome onStart={handleSelectGame} onQuickPlay={handleQuickPlay} creating={quickPlayInFlight} />
        )}
        {page === 'lobby' && activeGame && (
          <RoomLobby
            gameKey={activeGame}
            playerId={playerId}
            playerName={playerName}
            onEnterGame={handleEnterGame}
            onQuickPlay={handleQuickPlay}
            onAuthLost={handleAuthLost}
            notice={lobbyNotice}
            creating={quickPlayInFlight}
            resumeRoomId={resumeRoomId}
          />
        )}
        {page === 'game' && activeGame === 'blackjack' && (
          <Blackjack
            roomId={currentRoom?.roomId}
            playerId={playerId}
            playerName={playerName}
            onExit={handleExitRoom}
            isSinglePlayer={Boolean(currentRoom?.isSinglePlayer)}
            onRematchToLobby={handleRematchToLobby}
          />
        )}
        {page === 'game' && activeGame === 'minesweeper' && (
          <Minesweeper
            roomId={currentRoom?.roomId}
            playerId={playerId}
            playerName={playerName}
            onExit={handleExitRoom}
            isSinglePlayer={Boolean(currentRoom?.isSinglePlayer)}
            onRematchToLobby={handleRematchToLobby}
          />
        )}
        {page === 'game' && activeGame === '2048' && (
          <Game2048
            roomId={currentRoom?.roomId}
            playerId={playerId}
            playerName={playerName}
            onExit={handleExitRoom}
            isSinglePlayer={Boolean(currentRoom?.isSinglePlayer)}
            onRematchToLobby={handleRematchToLobby}
          />
        )}
      </section>

      {pendingNavigationTarget && currentRoom && (
        <ConfirmNavigationModal
          currentGame={currentRoom.gameType}
          targetGame={pendingNavigationTarget}
          onConfirm={handleConfirmNavigation}
          onCancel={handleCancelNavigation}
        />
      )}
    </main>
  );
}

export default App;
