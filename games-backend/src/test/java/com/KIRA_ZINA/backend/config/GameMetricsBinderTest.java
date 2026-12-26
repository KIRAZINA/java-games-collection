package com.KIRA_ZINA.backend.config;

import com.KIRA_ZINA.backend.common.store.GameRoomStore;
import com.KIRA_ZINA.backend.common.store.InMemoryGameRoomStore;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GameMetricsBinder")
class GameMetricsBinderTest {

    @Test
    @DisplayName("registers room/player gauges and room counters, and counters increment")
    void registersMetersAndCountersIncrement() {
        MeterRegistry registry = new SimpleMeterRegistry();
        GameRoomStore store = new InMemoryGameRoomStore();
        GameMetricsBinder binder = new GameMetricsBinder(registry, store);

        assertThat(registry.get("games.rooms.active").gauge().value()).isZero();
        assertThat(registry.get("games.players.active").gauge().value()).isZero();
        assertThat(registry.get("games.rooms.created").counter().count()).isZero();
        assertThat(registry.get("games.rooms.rematches").counter().count()).isZero();

        binder.roomCreated();
        binder.roomCreated();
        binder.rematchRequested();

        assertThat(registry.get("games.rooms.created").counter().count()).isEqualTo(2.0);
        assertThat(registry.get("games.rooms.rematches").counter().count()).isEqualTo(1.0);
    }
}
