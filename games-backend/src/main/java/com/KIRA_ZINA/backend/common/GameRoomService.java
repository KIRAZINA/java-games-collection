package com.KIRA_ZINA.backend.common;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackState;
import com.KIRA_ZINA.backend.blackjack.domain.DealerDifficulty;
import com.KIRA_ZINA.backend.blackjack.domain.RoundPhase;
import com.KIRA_ZINA.backend.blackjack.service.BlackjackSessionService;
import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperState;
import com.KIRA_ZINA.backend.minesweeper.service.MinesweeperSessionService;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048Session;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048State;
import com.KIRA_ZINA.backend.twentyfortyeight.service.Game2048SessionService;
import com.KIRA_ZINA.backend.common.store.GameRoomStore;
import com.KIRA_ZINA.backend.common.store.InMemoryGameRoomStore;
import com.KIRA_ZINA.backend.common.store.InMemoryPlayerTokenStore;
import com.KIRA_ZINA.backend.common.store.PlayerTokenStore;
import com.KIRA_ZINA.backend.common.ws.RoomEvent;
import com.KIRA_ZINA.backend.common.ws.RoomEventPublisher;
import com.KIRA_ZINA.backend.config.GameMetricsBinder;

import static com.KIRA_ZINA.backend.common.RoomProgressResponse.PlayerProgress;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import com.KIRA_ZINA.backend.common.exception.ResourceNotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class GameRoomService {
    private static final Logger log = LoggerFactory.getLogger(GameRoomService.class);
    private static final Duration ROOM_TTL = Duration.ofHours(2);
    private static final Duration EMPTY_ROOM_TTL = Duration.ofMinutes(5);
    // Step 6g D: a solo room whose owner walked away without a clean leave would
    // otherwise sit under ROOM_TTL (2h) as a ghost. Solo rooms expire after 10
    // minutes of inactivity, whether or not they still hold their one player.
    private static final Duration SOLO_ROOM_TTL = Duration.ofMinutes(10);
    private static final long READY_CHECK_DURATION_MS = 3000;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public static final String PLAYER_TOKEN_FAILURE_MESSAGE = "Invalid or missing player token";

    private final GameRoomStore roomStore;
    private final PlayerTokenStore playerTokenStore;

    private final BlackjackSessionService blackjackSessionService;
    private final MinesweeperSessionService minesweeperSessionService;
    private final Game2048SessionService game2048SessionService;
    private final RoomEventPublisher roomEventPublisher;

    public GameRoomService(BlackjackSessionService blackjackSessionService,
                           MinesweeperSessionService minesweeperSessionService,
                           Game2048SessionService game2048SessionService) {
        this(blackjackSessionService, minesweeperSessionService, game2048SessionService,
                RoomEventPublisher.noOp(), new InMemoryPlayerTokenStore(), new InMemoryGameRoomStore());
    }

    public GameRoomService(BlackjackSessionService blackjackSessionService,
                           MinesweeperSessionService minesweeperSessionService,
                           Game2048SessionService game2048SessionService,
                           RoomEventPublisher roomEventPublisher) {
        this(blackjackSessionService, minesweeperSessionService, game2048SessionService,
                roomEventPublisher, new InMemoryPlayerTokenStore(), new InMemoryGameRoomStore());
    }

    public GameRoomService(BlackjackSessionService blackjackSessionService,
                           MinesweeperSessionService minesweeperSessionService,
                           Game2048SessionService game2048SessionService,
                           RoomEventPublisher roomEventPublisher,
                           PlayerTokenStore playerTokenStore) {
        this(blackjackSessionService, minesweeperSessionService, game2048SessionService,
                roomEventPublisher, playerTokenStore, new InMemoryGameRoomStore());
    }

    @Autowired
    public GameRoomService(BlackjackSessionService blackjackSessionService,
                           MinesweeperSessionService minesweeperSessionService,
                           Game2048SessionService game2048SessionService,
                           RoomEventPublisher roomEventPublisher,
                           PlayerTokenStore playerTokenStore,
                           GameRoomStore roomStore) {
        this.blackjackSessionService = blackjackSessionService;
        this.minesweeperSessionService = minesweeperSessionService;
        this.game2048SessionService = game2048SessionService;
        this.roomEventPublisher = roomEventPublisher != null
                ? roomEventPublisher
                : RoomEventPublisher.noOp();
        this.playerTokenStore = playerTokenStore != null
                ? playerTokenStore
                : new InMemoryPlayerTokenStore();
        this.roomStore = roomStore != null
                ? roomStore
                : new InMemoryGameRoomStore();
    }

    /** Metrics hook; null in tests that construct the service by hand. */
    private GameMetricsBinder metrics;

    @Autowired(required = false)
    public void setMetrics(GameMetricsBinder metrics) {
        this.metrics = metrics;
    }

    private void countCreated() {
        if (metrics != null) metrics.roomCreated();
    }

    private void countRematch() {
        if (metrics != null) metrics.rematchRequested();
    }

    private void publishRoomState(String roomId, String type) {
        if (roomId == null || !roomStore.exists(roomId)) {
            return;
        }
        try {
            RoomStateResponse state = getRoomState(roomId);
            roomEventPublisher.publish(roomId, type, state);
        } catch (ResourceNotFoundException e) {
            log.debug("Skipping {} broadcast; room {} no longer exists", type, roomId);
        } catch (Exception e) {
            log.warn("Failed to build {} broadcast payload for room {}", type, roomId, e);
        }
    }

    public GameRoom.RoomSummary createRoom(String roomName, GameSettings settings, String ownerId, String ownerName) {
        if (roomStore.getRoomForPlayer(ownerId) != null) {
            leaveRoom(ownerId);
        }
        String roomId = UUID.randomUUID().toString();
        String passwordHash = null;
        if (settings.passwordProtected() && settings.passwordHash() != null && !settings.passwordHash().isEmpty()) {
            passwordHash = passwordEncoder.encode(settings.passwordHash());
        }
        int maxPlayers = settings.isSinglePlayer() ? 1 : settings.maxPlayers();
        GameSettings securedSettings = new GameSettings(
                settings.gameType(),
                settings.settings(),
                settings.passwordProtected(),
                passwordHash,
                settings.allowBots(),
                maxPlayers,
                settings.isSinglePlayer() ? 0 : settings.timeLimitSeconds(),
                settings.isSinglePlayer()
        );
        GameRoom room = new GameRoom(roomId, roomName, securedSettings, ownerId);
        room.addPlayer(ownerId, ownerName, false);
        roomStore.save(room);
        roomStore.putPlayerToRoom(ownerId, roomId);
        countCreated();

        if (securedSettings.isSinglePlayer()) {
            room.markReady(ownerId);
            room.startGame();
            String sessionId = initSessionForPlayer(room, ownerId, securedSettings);
            if (sessionId != null) {
                roomStore.save(room);
                roomStore.setPlayerSession(roomId, ownerId, sessionId);
            } else {
                // Roll back everything createRoom installed so no zombie room remains
                roomStore.deleteById(roomId);
                roomStore.removePlayerFromRoom(ownerId, roomId);
                playerTokenStore.removeRoom(roomId);
                throw new IllegalStateException("Failed to initialize game session for room " + roomId);
            }
        }

        return GameRoom.RoomSummary.from(room);
    }

    private String initSessionForPlayer(GameRoom room, String playerId, GameSettings settings) {
        try {
            return switch (settings.gameType()) {
                case BLACKJACK -> {
                    double balance = ((Number) settings.settings().getOrDefault("initialBalance", 100.0)).doubleValue();
                    String difficultyStr = (String) settings.settings().getOrDefault("difficulty", "BASIC");
                    DealerDifficulty difficulty = DealerDifficulty.valueOf(difficultyStr);
                    BlackjackState state = blackjackSessionService.createSession(balance, difficulty);
                    yield state.sessionId();
                }
                case MINESWEEPER -> {
                    int rows = ((Number) settings.settings().getOrDefault("rows", 9)).intValue();
                    int cols = ((Number) settings.settings().getOrDefault("cols", 9)).intValue();
                    int mines = ((Number) settings.settings().getOrDefault("mines", 10)).intValue();
                    MinesweeperState state = minesweeperSessionService.createSession(rows, cols, mines);
                    yield state.sessionId();
                }
                case TWENTY_FORTY_EIGHT -> {
                    Game2048State state = game2048SessionService.createSession();
                    yield state.sessionId();
                }
            };
        } catch (Exception e) {
            return null;
        }
    }

    // Step 6g C: solo (practice) rooms are never offered to other players -
    // they stay in the map for their owner (GET /{roomId} and
    // /player/{playerId} keep working) but are excluded from the public list.
    public List<GameRoom.RoomSummary> listRooms(GameType gameType) {
        return roomStore.findAll().stream()
                .filter(room -> !room.getSettings().isSinglePlayer())
                .filter(room -> room.getSettings().gameType() == gameType)
                .map(GameRoom.RoomSummary::from)
                .sorted(Comparator.comparing(GameRoom.RoomSummary::lastActivity).reversed())
                .collect(Collectors.toList());
    }

    public List<GameRoom.RoomSummary> listAllRooms() {
        return roomStore.findAll().stream()
                .filter(room -> !room.getSettings().isSinglePlayer())
                .map(GameRoom.RoomSummary::from)
                .sorted(Comparator.comparing(GameRoom.RoomSummary::lastActivity).reversed())
                .collect(Collectors.toList());
    }

    public Optional<GameRoom> getRoom(String roomId) {
        return roomStore.findById(roomId);
    }

    public GameRoom.RoomSummary joinRoom(String roomId, String playerId, String playerName, String password) {
        if (roomStore.getRoomForPlayer(playerId) != null) {
            leaveRoom(playerId);
        }
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));

        GameRoom.RoomSummary summary;
        synchronized (room) {
            if (!roomStore.exists(roomId)) throw new ResourceNotFoundException("Room not found: " + roomId);

            if (room.getPhase() != GameRoom.RoomPhase.LOBBY && room.getPhase() != GameRoom.RoomPhase.READY_CHECK) {
                throw new IllegalStateException("Room is not accepting players (phase: " + room.getPhase() + ")");
            }
            if (room.isFull()) throw new IllegalStateException("Room is full");

            if (room.getSettings().passwordProtected()) {
                String storedHash = room.getSettings().passwordHash();
                if (storedHash == null || password == null || !passwordEncoder.matches(password, storedHash)) {
                    throw new SecurityException("Invalid password");
                }
            }

            // Atomic cross-room reservation: at most one concurrent joinRoom for this
            // playerId can claim playerToRoom; losers fail before touching the room.
            String claimedBy = roomStore.putPlayerToRoomIfAbsent(playerId, roomId);
            if (claimedBy != null && !claimedBy.equals(roomId)) {
                throw new IllegalStateException("Player already joined another room");
            }

            boolean added = room.addPlayer(playerId, playerName, false);
            if (!added) {
                if (claimedBy == null) {
                    roomStore.removePlayerFromRoom(playerId, roomId);   // roll back our fresh claim only
                }
                throw new IllegalStateException("Failed to join room");
            }
            roomStore.save(room);
            summary = GameRoom.RoomSummary.from(room);
        }
        publishRoomState(roomId, RoomEvent.PLAYER_JOINED);
        return summary;
    }

    public GameRoom.RoomSummary joinAsSpectator(String roomId, String spectatorId, String spectatorName) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));
        room.addSpectator(spectatorId, spectatorName);
        roomStore.save(room);
        GameRoom.RoomSummary summary = GameRoom.RoomSummary.from(room);
        publishRoomState(roomId, RoomEvent.ROOM_STATE);
        return summary;
    }

    public boolean leaveRoom(String playerId) {
        String roomId = roomStore.getRoomForPlayer(playerId);
        if (roomId == null) return false;

        GameRoom room = roomStore.findById(roomId).orElse(null);
        if (room == null) {
            roomStore.removePlayerFromRoom(playerId, roomId);
            return false;
        }

        boolean roomRemoved;
        synchronized (room) {
            // Remove the mapping inside the room lock so a concurrent joinRoom claim
            // on this room cannot be observed mid-flight by another thread.
            roomStore.removePlayerFromRoom(playerId, roomId);
            room.removePlayer(playerId);
            roomStore.removePlayerSession(roomId, playerId);
            playerTokenStore.removePlayer(roomId, playerId);

            if (room.getPlayers().isEmpty()) {
                roomStore.deleteById(roomId);
                playerTokenStore.removeRoom(roomId);
                roomRemoved = true;
            } else {
                roomStore.save(room);
                roomRemoved = false;
            }
        }
        if (!roomRemoved) {
            publishRoomState(roomId, RoomEvent.PLAYER_LEFT);
        }
        return roomRemoved;
    }

    public boolean leaveAsSpectator(String roomId, String spectatorId) {
        GameRoom room = roomStore.findById(roomId).orElse(null);
        if (room == null) return false;
        room.removeSpectator(spectatorId);
        roomStore.save(room);
        playerTokenStore.removePlayer(roomId, spectatorId);
        publishRoomState(roomId, RoomEvent.ROOM_STATE);
        return true;
    }

    public void registerPlayerSession(String roomId, String playerId, String sessionId) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));
        synchronized (room) {
            if (!roomStore.exists(roomId)) throw new ResourceNotFoundException("Room not found: " + roomId);
            if (!room.hasPlayer(playerId)) throw new IllegalArgumentException("Player not in room");
            roomStore.setPlayerSession(roomId, playerId, sessionId);
        }
        publishRoomState(roomId, RoomEvent.ROOM_STATE);
    }

    public void markPlayerReady(String roomId, String playerId) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));
        synchronized (room) {
            if (!roomStore.exists(roomId)) throw new ResourceNotFoundException("Room not found: " + roomId);
            if (room.getPhase() != GameRoom.RoomPhase.LOBBY) {
                throw new IllegalStateException("Room is not in LOBBY phase");
            }
            if (!room.hasPlayer(playerId)) throw new IllegalArgumentException("Player not in room");

            room.markReady(playerId);
            if (room.allPlayersReady()) {
                if (room.getSettings().gameType() == GameType.BLACKJACK) {
                    room.startGame();
                } else {
                    room.startReadyCheck();
                }
            }
            roomStore.save(room);
        }
        publishRoomState(roomId, RoomEvent.PLAYER_READY);
    }

    /**
     * Broadcasts the current room state after a room-linked game action (a
     * blackjack/minesweeper/2048 move) changed one player's session. Called by
     * the game controllers after the session service returns, so the broker is
     * never invoked while a game-session lock is held.
     */
    public void broadcastSessionState(String sessionId) {
        String roomId = roomStore.findRoomBySessionId(sessionId);
        if (roomId != null) {
            publishRoomState(roomId, RoomEvent.ROOM_STATE);
        }
    }

    public RoomStateResponse getRoomState(String roomId) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));

        Map<String, String> sessions = roomStore.getPlayerSessions(roomId);
        List<RoomStateResponse.PlayerState> playerStates = new ArrayList<>();

        for (Map.Entry<String, String> entry : sessions.entrySet()) {
            String pid = entry.getKey();
            String sid = entry.getValue();
            GameRoom.Player player = room.getPlayer(pid);
            String playerName = player != null ? player.name() : pid;
            Map<String, Object> metrics = extractMetrics(sid, room.getSettings().gameType());
            RoomStateResponse.BlackjackView blackjack = extractBlackjackView(sid, room.getSettings().gameType());
            playerStates.add(new RoomStateResponse.PlayerState(pid, playerName, metrics, blackjack));
        }

        long timeRemaining = calculateTimeRemaining(room);

        String winnerId = room.getWinnerId();
        Integer winnerScore = winnerId == null ? null : room.getWinnerScore();

        return new RoomStateResponse(
                roomId,
                room.getSettings().gameType().name(),
                room.getPhase().name(),
                room.getPlayerCount(),
                playerStates,
                room.getPhase().name(),
                timeRemaining,
                room.getGameStartTime(),
                room.allPlayersReady(),
                room.getReadyPlayers().size(),
                room.getPlayerCount(),
                winnerId,
                winnerScore
        );
    }

    public RoomProgressResponse getRoomProgress(String roomId) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));

        Map<String, String> sessions = roomStore.getPlayerSessions(roomId);
        List<PlayerProgress> playerProgresses = new ArrayList<>();

        for (Map.Entry<String, String> entry : sessions.entrySet()) {
            String pid = entry.getKey();
            String sid = entry.getValue();
            GameRoom.Player player = room.getPlayer(pid);
            String playerName = player != null ? player.name() : pid;
            playerProgresses.add(extractPlayerProgress(sid, room.getSettings().gameType(), pid, playerName));
        }

        long timeRemaining = calculateTimeRemaining(room);

        return new RoomProgressResponse(
                roomId,
                room.getSettings().gameType().name(),
                playerProgresses,
                room.getPhase().name(),
                timeRemaining
        );
    }

    /**
     * Drives all room phase transitions (READY_CHECK -> PLAYING, PLAYING -> GAME_OVER)
     * so that neither depends on a client polling GET /state or GET /progress.
     */
    @Scheduled(fixedDelay = 1000)
    public void tickRoomPhases() {
        for (GameRoom room : roomStore.findAll()) {
            boolean phaseChanged;
            synchronized (room) {
                GameRoom.RoomPhase phaseBefore = room.getPhase();
                tickRoomPhase(room);
                phaseChanged = room.getPhase() != phaseBefore;
                if (phaseChanged) {
                    roomStore.save(room);
                }
            }
            if (phaseChanged) {
                // Publish after releasing the room lock so a slow broker/client
                // can never block join/ready/leave mutations on this room.
                publishRoomState(room.getRoomId(), RoomEvent.PHASE_CHANGED);
            }
        }
    }

    private void tickRoomPhase(GameRoom room) {
        long now = System.currentTimeMillis();

        if (room.getPhase() == GameRoom.RoomPhase.READY_CHECK) {
            if (now - room.getReadyCheckStartTime() >= READY_CHECK_DURATION_MS) {
                room.startGame();
            }
        }

        if (room.getPhase() == GameRoom.RoomPhase.PLAYING) {
            int timeLimit = room.getSettings().timeLimitSeconds();
            if (timeLimit > 0) {
                long elapsed = (now - room.getGameStartTime()) / 1000;
                if (elapsed >= timeLimit) {
                    settleGame(room);
                }
            }
        }
    }

    private long calculateTimeRemaining(GameRoom room) {
        if (room.getPhase() == GameRoom.RoomPhase.READY_CHECK) {
            long elapsed = System.currentTimeMillis() - room.getReadyCheckStartTime();
            return Math.max(0, (READY_CHECK_DURATION_MS - elapsed) / 1000);
        }
        if (room.getPhase() == GameRoom.RoomPhase.PLAYING) {
            int timeLimit = room.getSettings().timeLimitSeconds();
            if (timeLimit <= 0) return -1;
            long elapsed = (System.currentTimeMillis() - room.getGameStartTime()) / 1000;
            return Math.max(0, timeLimit - elapsed);
        }
        return -1;
    }

    private void settleGame(GameRoom room) {
        Map<String, String> sessions = roomStore.getPlayerSessions(room.getRoomId());

        String bestPlayerId = null;
        int bestScore = -1;

        for (Map.Entry<String, String> entry : sessions.entrySet()) {
            String pid = entry.getKey();
            String sid = entry.getValue();
            try {
                int score = extractScore(sid, room.getSettings().gameType());
                // Deterministic tie-break: on equal scores the lexicographically
                // smaller playerId wins (documented in CHANGELOG.md).
                if (bestPlayerId == null
                        || score > bestScore
                        || (score == bestScore && pid.compareTo(bestPlayerId) < 0)) {
                    bestScore = score;
                    bestPlayerId = pid;
                }
            } catch (ResourceNotFoundException e) {
                log.debug("Session {} not available for score extraction", sid, e);
            } catch (Exception e) {
                log.warn("Failed to extract score for session {} ({})", sid, e.getClass().getName(), e);
            }
        }

        if (bestPlayerId == null && !sessions.isEmpty()) {
            bestPlayerId = sessions.keySet().stream().min(Comparator.naturalOrder()).orElse(null);
        }

        room.finishGame(bestPlayerId, bestScore);
        roomStore.save(room);
    }

    private int extractScore(String sessionId, GameType gameType) {
        return switch (gameType) {
            case MINESWEEPER -> {
                MinesweeperState state = minesweeperSessionService.state(sessionId);
                yield state.score();
            }
            case TWENTY_FORTY_EIGHT -> {
                Game2048State state = game2048SessionService.state(sessionId);
                yield state.score();
            }
            case BLACKJACK -> {
                BlackjackState state = blackjackSessionService.state(sessionId);
                yield (int) state.balance();
            }
        };
    }

    private Map<String, Object> extractMetrics(String sessionId, GameType gameType) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        switch (gameType) {
            case BLACKJACK -> {
                try {
                    BlackjackState state = blackjackSessionService.state(sessionId);
                    metrics.put("balance", state.balance());
                    metrics.put("phase", state.phase().name());
                    metrics.put("currentBet", state.currentBet());
                    metrics.put("canContinue", state.canContinue());
                } catch (ResourceNotFoundException e) {
                    log.debug("Session {} not available for metrics extraction", sessionId, e);
                    metrics.put("error", "Session not found");
                } catch (Exception e) {
                    log.warn("Failed to extract metrics for session {} ({})", sessionId, e.getClass().getName(), e);
                    metrics.put("error", "Session not found");
                }
            }
            case MINESWEEPER -> {
                try {
                    MinesweeperState state = minesweeperSessionService.state(sessionId);
                    long openedCount = state.cells().stream()
                            .filter(c -> c.state().name().equals("OPENED"))
                            .count();
                    metrics.put("clearedFields", (int) openedCount);
                    metrics.put("gameOver", state.gameOver());
                    metrics.put("won", state.won());
                    metrics.put("flagsPlaced", state.flagsPlaced());
                    metrics.put("boardsCleared", state.boardsCleared());
                    metrics.put("score", state.score());
                    metrics.put("isLocked", state.isLocked());
                } catch (ResourceNotFoundException e) {
                    log.debug("Session {} not available for metrics extraction", sessionId, e);
                    metrics.put("error", "Session not found");
                } catch (Exception e) {
                    log.warn("Failed to extract metrics for session {} ({})", sessionId, e.getClass().getName(), e);
                    metrics.put("error", "Session not found");
                }
            }
            case TWENTY_FORTY_EIGHT -> {
                try {
                    Game2048State state = game2048SessionService.state(sessionId);
                    metrics.put("score", state.score());
                    metrics.put("gameOver", state.gameOver());
                    metrics.put("moved", state.moved());
                    metrics.put("movesMade", state.movesMade());
                    metrics.put("iceBlockCount", state.iceBlockCount());
                } catch (ResourceNotFoundException e) {
                    log.debug("Session {} not available for metrics extraction", sessionId, e);
                    metrics.put("error", "Session not found");
                } catch (Exception e) {
                    log.warn("Failed to extract metrics for session {} ({})", sessionId, e.getClass().getName(), e);
                    metrics.put("error", "Session not found");
                }
            }
        }
        return metrics;
    }

    /**
     * Step 6e (A1): project one blackjack player's live hand onto the room
     * state payload. Pure read-side - it reuses the session's existing
     * {@code state()} snapshot, so the dealer hole-card reveal rule is the
     * one already implemented in {@code BlackjackSession.snapshot}; this
     * method adds no new reveal logic.
     *
     * Returns null (and the field is omitted from the JSON) when: the room is
     * not blackjack, the registered session no longer exists, or the session
     * has not dealt a hand yet (BETTING / closed). Only a live or just-settled
     * hand carries card data.
     */
    private RoomStateResponse.BlackjackView extractBlackjackView(String sessionId, GameType gameType) {
        if (gameType != GameType.BLACKJACK) return null;
        try {
            BlackjackState state = blackjackSessionService.state(sessionId);
            RoundPhase phase = state.phase();
            boolean meaningful =
                    phase == RoundPhase.PLAYER_TURN
                            || phase == RoundPhase.DEALER_TURN
                            || phase == RoundPhase.ROUND_OVER;
            if (!meaningful) return null;
            return new RoomStateResponse.BlackjackView(
                    state.playerCards(),
                    state.playerValue(),
                    state.dealerCards(),
                    state.dealerValue(),
                    state.phase().name()
            );
        } catch (ResourceNotFoundException e) {
            log.debug("Session {} not available for blackjack view extraction", sessionId, e);
            return null;
        } catch (Exception e) {
            log.warn("Failed to extract blackjack view for session {} ({})", sessionId, e.getClass().getName(), e);
            return null;
        }
    }

    private PlayerProgress extractPlayerProgress(String sessionId, GameType gameType, String playerId, String playerName) {
        switch (gameType) {
            case BLACKJACK -> {
                try {
                    BlackjackState state = blackjackSessionService.state(sessionId);
                    return new PlayerProgress(playerId, playerName, 0, 0,
                            !state.canContinue(), false, 0,
                            state.balance(), state.phase().name(), 0, 0, false);
                } catch (ResourceNotFoundException e) {
                    log.debug("Session {} not available for progress extraction", sessionId, e);
                    return new PlayerProgress(playerId, playerName, 0, 0, true, false, 0, 0, "", 0, 0, false);
                } catch (Exception e) {
                    log.warn("Failed to extract progress for session {} ({})", sessionId, e.getClass().getName(), e);
                    return new PlayerProgress(playerId, playerName, 0, 0, true, false, 0, 0, "", 0, 0, false);
                }
            }
            case MINESWEEPER -> {
                try {
                    MinesweeperState state = minesweeperSessionService.state(sessionId);
                    long openedCount = state.cells().stream()
                            .filter(c -> c.state().name().equals("OPENED"))
                            .count();
                    return new PlayerProgress(playerId, playerName, state.score(), state.boardsCleared(),
                            state.gameOver(), state.won(), 0,
                            0, "", (int) openedCount, state.flagsPlaced(), state.isLocked());
                } catch (ResourceNotFoundException e) {
                    log.debug("Session {} not available for progress extraction", sessionId, e);
                    return new PlayerProgress(playerId, playerName, 0, 0, true, false, 0, 0, "", 0, 0, false);
                } catch (Exception e) {
                    log.warn("Failed to extract progress for session {} ({})", sessionId, e.getClass().getName(), e);
                    return new PlayerProgress(playerId, playerName, 0, 0, true, false, 0, 0, "", 0, 0, false);
                }
            }
            case TWENTY_FORTY_EIGHT -> {
                try {
                    Game2048State state = game2048SessionService.state(sessionId);
                    return new PlayerProgress(playerId, playerName, state.score(), 0,
                            state.gameOver(), false, state.movesMade(),
                            0, "", 0, 0, false);
                } catch (ResourceNotFoundException e) {
                    log.debug("Session {} not available for progress extraction", sessionId, e);
                    return new PlayerProgress(playerId, playerName, 0, 0, true, false, 0, 0, "", 0, 0, false);
                } catch (Exception e) {
                    log.warn("Failed to extract progress for session {} ({})", sessionId, e.getClass().getName(), e);
                    return new PlayerProgress(playerId, playerName, 0, 0, true, false, 0, 0, "", 0, 0, false);
                }
            }
        }
        return new PlayerProgress(playerId, playerName, 0, 0, true, false, 0, 0, "", 0, 0, false);
    }

    public String getRoomForPlayer(String playerId) {
        return roomStore.getRoomForPlayer(playerId);
    }

    public List<GameRoom.RoomSummary> getRoomsForPlayer(String playerId) {
        return roomStore.findAll().stream()
                .filter(room -> room.hasPlayer(playerId) || room.getSpectators().stream().anyMatch(p -> p.id().equals(playerId)))
                .map(GameRoom.RoomSummary::from)
                .collect(Collectors.toList());
    }

    public String issuePlayerToken(String roomId, String playerId) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));
        synchronized (room) {
            if (!roomStore.exists(roomId)) throw new ResourceNotFoundException("Room not found: " + roomId);
            boolean member = room.hasPlayer(playerId)
                    || room.getSpectators().stream().anyMatch(p -> p.id().equals(playerId));
            if (!member) throw new IllegalArgumentException("Player not in room");
            return playerTokenStore.putIfAbsent(roomId, playerId, UUID.randomUUID().toString());
        }
    }

    /**
     * Replaces a member's token with a freshly minted one, invalidating the
     * value they just authenticated with (token rotation, Step 6b.3). Called
     * only after the caller has verified the old token and the action it
     * guarded succeeded, so a leaked token dies the moment its holder's
     * standing changes - currently when a player commits to the match via
     * POST /{roomId}/ready. Kept distinct from issuePlayerToken, which must
     * stay idempotent for create/join/spectate replays.
     */
    public String rotatePlayerToken(String roomId, String playerId) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));
        synchronized (room) {
            if (!roomStore.exists(roomId)) throw new ResourceNotFoundException("Room not found: " + roomId);
            boolean member = room.hasPlayer(playerId)
                    || room.getSpectators().stream().anyMatch(p -> p.id().equals(playerId));
            if (!member) throw new IllegalArgumentException("Player not in room");
            String fresh = UUID.randomUUID().toString();
            playerTokenStore.put(roomId, playerId, fresh);
            return fresh;
        }
    }

    /**
     * Resets a settled multiplayer room back to the lobby so the same players
     * can play again. Only players in the room may request a rematch; the
     * caller has already authenticated the requester's token. Broadcasts
     * PHASE_CHANGED after releasing the room lock.
     */
    public RoomStateResponse rematch(String roomId, String playerId) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found: " + roomId));
        synchronized (room) {
            if (!roomStore.exists(roomId)) throw new ResourceNotFoundException("Room not found: " + roomId);
            if (!room.hasPlayer(playerId)) {
                throw new SecurityException("Only players in the room can request a rematch");
            }
            if (room.getPhase() != GameRoom.RoomPhase.GAME_OVER) {
                throw new IllegalStateException("Room is not in GAME_OVER phase");
            }
            room.resetForRematch();
            roomStore.save(room);
            roomStore.clearRoomSessions(roomId);
            countRematch();
        }
        publishRoomState(roomId, RoomEvent.PHASE_CHANGED);
        return getRoomState(roomId);
    }

    public void verifyPlayerToken(String roomId, String playerId, String providedToken) {
        if (!roomStore.exists(roomId)) throw new ResourceNotFoundException("Room not found: " + roomId);
        String expected = playerTokenStore.get(roomId, playerId);
        if (expected == null
                || providedToken == null
                || providedToken.isBlank()
                || !expected.equals(providedToken)) {
            throw new SecurityException(PLAYER_TOKEN_FAILURE_MESSAGE);
        }
    }

    /**
     * Verifies that the caller holds any current member token (player or
     * spectator) for the room, so room-state reads are only visible to
     * authenticated members while spectators remain party to updates.
     */
    public void verifyRoomMemberToken(String roomId, String providedToken) {
        if (!roomStore.exists(roomId)) throw new ResourceNotFoundException("Room not found: " + roomId);
        if (providedToken == null || providedToken.isBlank()) {
            throw new SecurityException(PLAYER_TOKEN_FAILURE_MESSAGE);
        }
        if (playerTokenStore.containsToken(roomId, providedToken)) {
            return;
        }
        throw new SecurityException(PLAYER_TOKEN_FAILURE_MESSAGE);
    }

    public void verifyPlayerTokenForPlayer(String playerId, String providedToken) {
        if (playerTokenStore.containsTokenForPlayer(playerId, providedToken)) {
            return;
        }
        throw new SecurityException(PLAYER_TOKEN_FAILURE_MESSAGE);
    }

    /**
     * Step 6g D: rooms live only in these in-memory maps, so nothing survives a
     * restart and the sweep is a no-op today - it documents the intent and is
     * the place to hook persistence cleanup if rooms ever become durable.
     */
    @PostConstruct
    void sweepRoomsOnStartup() {
        cleanupInactiveRooms();
    }

    /**
     * Step 6g D: solo rooms expire on SOLO_ROOM_TTL regardless of occupancy (a
     * ghost solo room still holds its one player, so the empty/occupied split
     * below would keep it for 2 hours). Multiplayer rooms keep the old rules.
     */
    private boolean isExpired(GameRoom room, Instant now) {
        boolean isEmpty = room.getPlayerCount() == 0 && room.getSpectatorCount() == 0;
        Duration ttl = room.getSettings().isSinglePlayer()
                ? SOLO_ROOM_TTL
                : (isEmpty ? EMPTY_ROOM_TTL : ROOM_TTL);
        return Duration.between(room.getLastActivity(), now).compareTo(ttl) > 0;
    }

    @Scheduled(fixedDelay = 60000)
    public void cleanupInactiveRooms() {
        Instant now = Instant.now();
        List<String> toRemove = new ArrayList<>();

        for (GameRoom room : roomStore.findAll()) {
            synchronized (room) {
                if (isExpired(room, now)) {
                    toRemove.add(room.getRoomId());
                }
            }
        }

        for (String roomId : toRemove) {
            GameRoom room = roomStore.findById(roomId).orElse(null);
            if (room != null) {
                synchronized (room) {
                    if (isExpired(room, now)) {
                        roomStore.deleteById(roomId);
                        playerTokenStore.removeRoom(roomId);
                    }
                }
            }
        }

        if (roomStore instanceof InMemoryGameRoomStore inMem) {
            inMem.retainValidMemberships();
        }
        Set<String> validRoomIds = roomStore.findAll().stream()
                .map(GameRoom::getRoomId)
                .collect(Collectors.toSet());
        playerTokenStore.retainRooms(validRoomIds);
    }

    public void finishRoom(String roomId) {
        roomStore.findById(roomId).ifPresent(this::settleGame);
    }

    public void deleteRoom(String roomId, String requesterId) {
        GameRoom room = roomStore.findById(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found"));
        if (!room.isOwner(requesterId)) throw new SecurityException("Only room owner can delete the room");

        synchronized (room) {
            // Only strip mappings that still point at THIS room — a member may have
            // migrated (or be a player) elsewhere; their live mapping must survive.
            room.getPlayers().forEach(p -> roomStore.removePlayerFromRoom(p.id(), roomId));
            room.getSpectators().forEach(p -> roomStore.removePlayerFromRoom(p.id(), roomId));

            roomStore.deleteById(roomId);
            playerTokenStore.removeRoom(roomId);
        }
    }
}
