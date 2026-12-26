package com.KIRA_ZINA.backend.common.ws;

import com.KIRA_ZINA.backend.common.GameRoomService;
import com.KIRA_ZINA.backend.config.StompAuthChannelInterceptor;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * Tracks active STOMP WebSocket sessions per (roomId, playerId) and applies a
 * configurable disconnect grace window before removing a player from a room.
 *
 * A player may hold multiple WebSocket sessions (for example two browser tabs
 * in the same tab session); the player only becomes offline when the last
 * session disconnects. All scheduling goes through an injected
 * {@link TaskScheduler} so unit tests stay deterministic and never rely on
 * wall-clock grace timers.
 */
@Service
public class RoomPresenceService {

    private static final Logger log = LoggerFactory.getLogger(RoomPresenceService.class);

    public record SessionInfo(String roomId, String playerId) {
    }

    private static final class PendingDisconnect {
        volatile ScheduledFuture<?> future;
    }

    private final ConcurrentHashMap<String, SessionInfo> sessionsBySessionId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PendingDisconnect> pendingDisconnects = new ConcurrentHashMap<>();

    private final GameRoomService roomService;
    private final RoomEventPublisher roomEventPublisher;
    private final TaskScheduler taskScheduler;
    private final long disconnectGraceMs;

    public RoomPresenceService(
            GameRoomService roomService,
            RoomEventPublisher roomEventPublisher,
            @Qualifier("taskScheduler") TaskScheduler taskScheduler,
            @Value("${games.ws.disconnect-grace-ms:20000}") long disconnectGraceMs) {
        this.roomService = roomService;
        this.roomEventPublisher = roomEventPublisher;
        this.taskScheduler = taskScheduler;
        this.disconnectGraceMs = Math.max(0, disconnectGraceMs);
    }

    /**
     * Optional MeterRegistry: registered as a setter (not constructor param) so the
     * existing 4-arg test constructor stays unchanged and no dependency cycle is
     * added to the GameRoomService -> RoomPresenceService edge.
     */
    private MeterRegistry meterRegistry;

    @Autowired(required = false)
    public void setMeterRegistry(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        if (meterRegistry != null) {
            Gauge.builder("games.ws.sessions.active", this, RoomPresenceService::activeSessionCount)
                    .description("Active STOMP WebSocket sessions tracked on this instance")
                    .register(meterRegistry);
        }
    }

    @EventListener
    public void onSessionConnected(SessionConnectedEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = accessor.getSessionId();
        Map<String, Object> attributes = accessor.getSessionAttributes();
        if (sessionId == null || attributes == null) {
            return;
        }
        Object roomId = attributes.get(StompAuthChannelInterceptor.ATTR_ROOM_ID);
        Object playerId = attributes.get(StompAuthChannelInterceptor.ATTR_PLAYER_ID);
        if (roomId instanceof String r && playerId instanceof String p) {
            handleSessionConnected(sessionId, r, p);
        }
    }

    @EventListener
    public void onSessionDisconnected(SessionDisconnectEvent event) {
        String sessionId = event.getSessionId();
        if (sessionId == null) {
            StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
            sessionId = accessor.getSessionId();
        }
        if (sessionId != null) {
            handleSessionDisconnected(sessionId);
        }
    }

    public void handleSessionConnected(String sessionId, String roomId, String playerId) {
        if (sessionId == null || roomId == null || playerId == null) {
            log.debug("Ignoring incomplete presence connect (session={}, room={}, player={})",
                    sessionId, roomId, playerId);
            return;
        }
        sessionsBySessionId.put(sessionId, new SessionInfo(roomId, playerId));

        PendingDisconnect pending = pendingDisconnects.remove(presenceKey(roomId, playerId));
        if (pending != null && pending.future != null) {
            pending.future.cancel(false);
        }

        roomEventPublisher.publish(roomId, RoomEvent.PRESENCE,
                new PresencePayload(playerId, true, null));
    }

    public void handleSessionDisconnected(String sessionId) {
        if (sessionId == null) {
            return;
        }
        SessionInfo info = sessionsBySessionId.remove(sessionId);
        if (info == null) {
            return;
        }
        if (hasActiveSession(info.roomId(), info.playerId())) {
            return;
        }

        String key = presenceKey(info.roomId(), info.playerId());
        PendingDisconnect previous = pendingDisconnects.remove(key);
        if (previous != null && previous.future != null) {
            previous.future.cancel(false);
        }

        int graceSeconds = (int) Math.ceil(disconnectGraceMs / 1000.0);
        roomEventPublisher.publish(info.roomId(), RoomEvent.PRESENCE,
                new PresencePayload(info.playerId(), false, graceSeconds));

        PendingDisconnect token = new PendingDisconnect();
        pendingDisconnects.put(key, token);
        try {
            ScheduledFuture<?> future = taskScheduler.schedule(
                    () -> expireDisconnect(key, token, info),
                    Instant.now().plusMillis(disconnectGraceMs));
            token.future = future;
            if (future == null) {
                pendingDisconnects.remove(key, token);
            }
        } catch (Exception e) {
            pendingDisconnects.remove(key, token);
            log.warn("Failed to schedule disconnect grace check for player {} in room {}",
                    info.playerId(), info.roomId(), e);
        }
    }

    private void expireDisconnect(String key, PendingDisconnect token, SessionInfo info) {
        if (!pendingDisconnects.remove(key, token)) {
            return;
        }
        if (hasActiveSession(info.roomId(), info.playerId())) {
            return;
        }
        try {
            if (roomService.getRoom(info.roomId()).isEmpty()) {
                log.debug("Presence grace expired for player {} in already-deleted room {}",
                        info.playerId(), info.roomId());
                return;
            }
            if (!info.roomId().equals(roomService.getRoomForPlayer(info.playerId()))) {
                log.debug("Presence grace expired for player {} who already left room {} via REST",
                        info.playerId(), info.roomId());
                return;
            }
            log.info("WebSocket disconnect grace expired; removing player {} from room {}",
                    info.playerId(), info.roomId());
            roomService.leaveRoom(info.playerId());
            if (roomService.getRoom(info.roomId()).isPresent()) {
                roomEventPublisher.publish(info.roomId(), RoomEvent.PRESENCE,
                        new PresencePayload(info.playerId(), false, 0));
            }
        } catch (Exception e) {
            // Room may already be gone or the player may have left concurrently.
            log.warn("Presence grace cleanup for player {} in room {} could not complete cleanly",
                    info.playerId(), info.roomId(), e);
        }
    }

    private boolean hasActiveSession(String roomId, String playerId) {
        return sessionsBySessionId.values().stream()
                .anyMatch(info -> info.roomId().equals(roomId) && info.playerId().equals(playerId));
    }

    private static String presenceKey(String roomId, String playerId) {
        return roomId + ":" + playerId;
    }

    public int activeSessionCount() {
        return sessionsBySessionId.size();
    }

    public boolean hasPendingGraceTask(String roomId, String playerId) {
        return pendingDisconnects.containsKey(presenceKey(roomId, playerId));
    }
}
