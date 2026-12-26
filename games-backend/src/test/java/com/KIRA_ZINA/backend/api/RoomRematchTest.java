package com.KIRA_ZINA.backend.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.KIRA_ZINA.backend.blackjack.domain.DealerDifficulty;
import com.KIRA_ZINA.backend.blackjack.service.BlackjackSessionService;
import com.KIRA_ZINA.backend.common.GameRoom;
import com.KIRA_ZINA.backend.common.GameRoomService;
import java.lang.reflect.Field;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Phase 3.1: multiplayer Blackjack settles on its time limit, and an
 * authenticated player can reset a GAME_OVER room back to the lobby for a
 * rematch (with idempotent replay).
 */
@SpringBootTest(properties = "logging.level.root=WARN")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("Phase 3.1 — Blackjack timer settlement and room rematch")
class RoomRematchTest {

    private static final String TOKEN_HEADER = "X-Player-Token";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private GameRoomService gameRoomService;

    @Autowired
    private BlackjackSessionService blackjackSessionService;

    @AfterEach
    void cleanup() throws Exception {
        TestUtils.resetGameRooms(gameRoomService);
        TestUtils.resetBlackjackSessions(blackjackSessionService);
    }

    @Test
    @DisplayName("1. Multiplayer Blackjack settles on timer expiry on balance with a deterministic winner")
    void multiplayerBlackjackSettlesOnTimer() throws Exception {
        StartedBlackjack started = startBlackjackRoom("settle-owner", "settle-joiner", 60);

        // Multiplayer Blackjack now has a real countdown (the early -1 return is gone)
        mockMvc.perform(get("/api/rooms/{roomId}/state", started.roomId())
                        .header(TOKEN_HEADER, started.ownerToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomPhase").value("PLAYING"))
                .andExpect(jsonPath("$.timeRemaining").value(
                        org.hamcrest.Matchers.greaterThanOrEqualTo(0)));

        GameRoom room = gameRoomService.getRoom(started.roomId()).orElseThrow();
        setLongField(room, "gameStartTime", System.currentTimeMillis() - 120_000);
        gameRoomService.tickRoomPhases();

        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.GAME_OVER);
        assertThat(room.getWinnerId()).isEqualTo(started.ownerId());
        assertThat(room.getWinnerScore()).isEqualTo(120);

        mockMvc.perform(get("/api/rooms/{roomId}/state", started.roomId())
                        .header(TOKEN_HEADER, started.ownerToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomPhase").value("GAME_OVER"))
                .andExpect(jsonPath("$.winnerId").value(started.ownerId()))
                .andExpect(jsonPath("$.winnerScore").value(120));
    }

    @Test
    @DisplayName("2. Solo Blackjack stays clamped to timeLimitSeconds 0 and never settles on the timer")
    void soloBlackjackStaysUntimed() throws Exception {
        JsonNode created = createBlackjackRoom("solo-owner", "Solo", true, 30);
        String roomId = text(created, "roomId");
        String token = text(created, "playerToken");
        assertThat(created.get("timeLimitSeconds").asInt()).isZero();

        GameRoom room = gameRoomService.getRoom(roomId).orElseThrow();
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.PLAYING);
        setLongField(room, "gameStartTime", System.currentTimeMillis() - 120_000);
        gameRoomService.tickRoomPhases();

        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.PLAYING);
        mockMvc.perform(get("/api/rooms/{roomId}/state", roomId)
                        .header(TOKEN_HEADER, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomPhase").value("PLAYING"))
                .andExpect(jsonPath("$.timeRemaining").value(-1));
    }

    @Test
    @DisplayName("3. Rematch resets GAME_OVER to LOBBY, clears sessions/readiness/winner, and allows a replay")
    void rematchResetsRoomToLobby() throws Exception {
        StartedBlackjack started = startBlackjackRoom("rematch-owner", "rematch-joiner", 60);
        settle(started.roomId());
        assertThat(gameRoomService.getRoom(started.roomId()).orElseThrow().getWinnerId())
                .isEqualTo(started.ownerId());

        mockMvc.perform(post("/api/rooms/{roomId}/rematch", started.roomId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, started.ownerToken())
                        .content("{\"playerId\":\"%s\"}".formatted(started.ownerId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomPhase").value("LOBBY"))
                .andExpect(jsonPath("$.state").value("LOBBY"))
                .andExpect(jsonPath("$.winnerId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.winnerScore").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.readyCount").value(0))
                .andExpect(jsonPath("$.allPlayersReady").value(false))
                .andExpect(jsonPath("$.playerCount").value(2))
                .andExpect(jsonPath("$.players").isEmpty())
                .andExpect(jsonPath("$.gameStartTime").value(0))
                .andExpect(jsonPath("$.timeRemaining").value(-1));

        GameRoom room = gameRoomService.getRoom(started.roomId()).orElseThrow();
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.LOBBY);
        assertThat(room.getReadyPlayers()).isEmpty();
        assertThat(room.getWinnerId()).isNull();
        assertThat(room.getGameStartTime()).isZero();
        assertThat(room.getReadyCheckStartTime()).isZero();
        assertThat(room.hasPlayer(started.ownerId())).isTrue();
        assertThat(room.hasPlayer(started.joinerId())).isTrue();

        // Tokens survive the rematch, so the other player can read the reset room.
        mockMvc.perform(get("/api/rooms/{roomId}/state", started.roomId())
                        .header(TOKEN_HEADER, started.joinerToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomPhase").value("LOBBY"));

        // Both players can ready up again and start a new match.
        String ownerToken2 = ready(started.roomId(), started.ownerId(), started.ownerToken());
        String joinerToken2 = ready(started.roomId(), started.joinerId(), started.joinerToken());
        assertThat(ownerToken2).isNotBlank();
        assertThat(joinerToken2).isNotBlank();
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.PLAYING);
        assertThat(gameRoomService.getRoomState(started.roomId()).readyCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("4. Rematch rejects non-GAME_OVER phases, bad/spectator tokens, unknown rooms, blank playerId")
    void rematchRejections() throws Exception {
        JsonNode created = createBlackjackRoom("reject-owner", "Reject Owner", false, 60);
        String roomId = text(created, "roomId");
        String ownerToken = text(created, "playerToken");

        // LOBBY -> 409
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, ownerToken)
                        .content("{\"playerId\":\"reject-owner\"}"))
                .andExpect(status().isConflict());

        String joinerToken = text(join(roomId, "reject-joiner", "Reject Joiner"), "playerToken");
        String spectatorToken = text(spectate(roomId, "reject-spec", "Reject Spec"), "playerToken");
        ownerToken = ready(roomId, "reject-owner", ownerToken);
        ready(roomId, "reject-joiner", joinerToken);

        // PLAYING -> 409
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, ownerToken)
                        .content("{\"playerId\":\"reject-owner\"}"))
                .andExpect(status().isConflict());

        settle(roomId);

        // Missing and wrong tokens -> 403
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":\"reject-owner\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, "wrong-token")
                        .content("{\"playerId\":\"reject-owner\"}"))
                .andExpect(status().isForbidden());

        // Spectator has a valid room token but is not a player -> 403
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, spectatorToken)
                        .content("{\"playerId\":\"reject-spec\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Only players in the room can request a rematch"));

        // Unknown room -> 404
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", "missing-room")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerId\":\"reject-owner\"}"))
                .andExpect(status().isNotFound());

        // Blank playerId -> 400 validation failure
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, ownerToken)
                        .content("{\"playerId\":\"\"}"))
                .andExpect(status().isBadRequest());

        // The owner can still rematch successfully
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, ownerToken)
                        .content("{\"playerId\":\"reject-owner\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomPhase").value("LOBBY"));
    }

    @Test
    @DisplayName("5. Rematch honours Idempotency-Key: replay returns cached 200; a new key on LOBBY gets 409")
    void rematchIdempotency() throws Exception {
        StartedBlackjack started = startBlackjackRoom("idem-owner", "idem-joiner", 60);
        settle(started.roomId());
        String body = "{\"playerId\":\"%s\"}".formatted(started.ownerId());

        MvcResult first = mockMvc.perform(post("/api/rooms/{roomId}/rematch", started.roomId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, started.ownerToken())
                        .header("Idempotency-Key", "rematch-key-1")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomPhase").value("LOBBY"))
                .andReturn();

        // Room is now LOBBY, yet the same key replays the original response.
        MvcResult replay = mockMvc.perform(post("/api/rooms/{roomId}/rematch", started.roomId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, started.ownerToken())
                        .header("Idempotency-Key", "rematch-key-1")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomPhase").value("LOBBY"))
                .andReturn();
        assertThat(replay.getResponse().getContentAsString())
                .isEqualTo(first.getResponse().getContentAsString());

        // A fresh key (or no key) hits the phase guard -> 409
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", started.roomId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, started.ownerToken())
                        .header("Idempotency-Key", "rematch-key-2")
                        .content(body))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/rooms/{roomId}/rematch", started.roomId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, started.ownerToken())
                        .content(body))
                .andExpect(status().isConflict());
    }

    // ---------------------------------------------------------------- helpers

    private record StartedBlackjack(
            String roomId, String ownerId, String joinerId, String ownerToken, String joinerToken) {}

    private StartedBlackjack startBlackjackRoom(String ownerId, String joinerId, int timeLimit) throws Exception {
        JsonNode created = createBlackjackRoom(ownerId, ownerId + " Name", false, timeLimit);
        String roomId = text(created, "roomId");
        String ownerToken = text(created, "playerToken");
        String joinerToken = text(join(roomId, joinerId, joinerId + " Name"), "playerToken");
        String ownerSession = blackjackSessionService
                .createSession(120.0, DealerDifficulty.BASIC).sessionId();
        String joinerSession = blackjackSessionService
                .createSession(80.0, DealerDifficulty.BASIC).sessionId();
        register(roomId, ownerId, ownerToken, ownerSession);
        register(roomId, joinerId, joinerToken, joinerSession);
        ownerToken = ready(roomId, ownerId, ownerToken);
        joinerToken = ready(roomId, joinerId, joinerToken);
        return new StartedBlackjack(roomId, ownerId, joinerId, ownerToken, joinerToken);
    }

    private JsonNode createBlackjackRoom(String ownerId, String ownerName,
                                         boolean singlePlayer, int timeLimit) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/rooms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "roomName":"Rematch Room",
                                    "gameType":"BLACKJACK",
                                    "settings":{
                                        "gameType":"BLACKJACK",
                                        "settings":{"initialBalance":100,"difficulty":"BASIC"},
                                        "allowBots":false,
                                        "maxPlayers":%d,
                                        "timeLimitSeconds":%d,
                                        "isSinglePlayer":%s
                                    },
                                    "ownerId":"%s",
                                    "ownerName":"%s"
                                }""".formatted(
                                singlePlayer ? 1 : 2, timeLimit, singlePlayer,
                                ownerId, ownerName)))
                .andExpect(status().isCreated())
                .andReturn();
        return json(result);
    }

    private JsonNode join(String roomId, String playerId, String playerName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/rooms/{roomId}/join", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"playerId":"%s","playerName":"%s"}"""
                                .formatted(playerId, playerName)))
                .andExpect(status().isOk())
                .andReturn();
        return json(result);
    }

    private JsonNode spectate(String roomId, String spectatorId, String spectatorName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/rooms/{roomId}/spectate", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"spectatorId":"%s","spectatorName":"%s"}"""
                                .formatted(spectatorId, spectatorName)))
                .andExpect(status().isOk())
                .andReturn();
        return json(result);
    }

    private void register(String roomId, String playerId, String token, String sessionId) throws Exception {
        mockMvc.perform(post("/api/rooms/{roomId}/sessions", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, token)
                        .content("""
                                {"playerId":"%s","sessionId":"%s"}"""
                                .formatted(playerId, sessionId)))
                .andExpect(status().isCreated());
    }

    private String ready(String roomId, String playerId, String token) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/rooms/{roomId}/ready", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TOKEN_HEADER, token)
                        .content("{\"playerId\":\"%s\"}".formatted(playerId)))
                .andExpect(status().isOk())
                .andReturn();
        return text(json(result), "playerToken");
    }

    private void settle(String roomId) throws Exception {
        GameRoom room = gameRoomService.getRoom(roomId).orElseThrow();
        setLongField(room, "gameStartTime", System.currentTimeMillis() - 120_000);
        gameRoomService.tickRoomPhases();
        assertThat(room.getPhase()).isEqualTo(GameRoom.RoomPhase.GAME_OVER);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private String text(JsonNode json, String field) {
        JsonNode value = json.get(field);
        return value == null || value.isNull() ? "" : value.asText();
    }

    private static void setLongField(GameRoom room, String name, long value) throws Exception {
        Field field = GameRoom.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setLong(room, value);
    }
}
