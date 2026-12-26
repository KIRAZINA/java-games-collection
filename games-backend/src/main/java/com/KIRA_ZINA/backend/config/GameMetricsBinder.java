package com.KIRA_ZINA.backend.config;

import com.KIRA_ZINA.backend.common.store.GameRoomStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Registers the Phase 5 game-level meters on Boot's {@link MeterRegistry}.
 *
 * <p>Gauges read through to the active store on scrape: the numbers are the
 * same ones the store already owns, so there is no second source of truth and
 * no hot-path locking. Counters are incremented by the services that own the
 * event ({@code games.ws.events.published} is incremented by
 * {@code RoomEventPublisher}).
 *
 * <p>Prometheus names: {@code games_rooms_active}, {@code games_players_active},
 * {@code games_rooms_created}, {@code games_rooms_rematches},
 * {@code games_ws_sessions_active} and {@code games_ws_events_published_total}.
 */
@Component
public class GameMetricsBinder {

    public static final String ROOMS_ACTIVE = "games.rooms.active";
    public static final String PLAYERS_ACTIVE = "games.players.active";
    public static final String ROOMS_CREATED = "games.rooms.created";
    public static final String ROOMS_REMATCHES = "games.rooms.rematches";
    public static final String WS_SESSIONS_ACTIVE = "games.ws.sessions.active";

    private final MeterRegistry meterRegistry;
    private final Counter roomsCreated;
    private final Counter roomsRematches;

    public GameMetricsBinder(MeterRegistry meterRegistry,
                             GameRoomStore roomStore) {
        this.meterRegistry = meterRegistry;

        Gauge.builder(ROOMS_ACTIVE, roomStore, GameRoomStore::countRooms)
                .description("Rooms currently held in the active room store")
                .register(meterRegistry);
        Gauge.builder(PLAYERS_ACTIVE, roomStore, GameRoomStore::countPlayers)
                .description("Player-to-room memberships currently held in the active room store")
                .register(meterRegistry);

        this.roomsCreated = Counter.builder(ROOMS_CREATED)
                .description("Rooms created since process start")
                .register(meterRegistry);
        this.roomsRematches = Counter.builder(ROOMS_REMATCHES)
                .description("Rematch transitions since process start")
                .register(meterRegistry);
    }

    public void roomCreated() {
        roomsCreated.increment();
    }

    public void rematchRequested() {
        roomsRematches.increment();
    }
}
