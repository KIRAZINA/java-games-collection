package com.KIRA_ZINA.backend.common.store;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackSession;
import com.KIRA_ZINA.backend.blackjack.domain.BlackjackState;
import com.KIRA_ZINA.backend.blackjack.domain.DealerDifficulty;
import com.KIRA_ZINA.backend.blackjack.domain.RoundPhase;
import com.KIRA_ZINA.backend.blackjack.service.RedisBlackjackSessionStore;
import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperCellView;
import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperSession;
import com.KIRA_ZINA.backend.minesweeper.domain.MinesweeperState;
import com.KIRA_ZINA.backend.minesweeper.service.RedisMinesweeperSessionStore;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048Session;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.Game2048State;
import com.KIRA_ZINA.backend.twentyfortyeight.domain.MoveDirection;
import com.KIRA_ZINA.backend.twentyfortyeight.service.RedisGame2048SessionStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.lang.reflect.Field;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@DisplayName("Redis game session stores & persistence snapshot round-trips")
class RedisSessionStoresTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        objectMapper = new ObjectMapper().findAndRegisterModules();
    }

    @Test
    @DisplayName("Blackjack round-trip preserves balance, cards, deck cursor, and keeps hole card masked")
    void blackjackRoundTrip() {
        RedisBlackjackSessionStore store = new RedisBlackjackSessionStore(redisTemplate, objectMapper);
        BlackjackSession session = new BlackjackSession("bj-1", 150.0, DealerDifficulty.AGGRESSIVE);
        session.startRound();
        BlackjackState dealt = session.placeBet(25.0);

        store.save(session);
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq("games:session:blackjack:bj-1"), jsonCaptor.capture(), eq(Duration.ofMinutes(30)));

        when(valueOps.get("games:session:blackjack:bj-1")).thenReturn(jsonCaptor.getValue());
        BlackjackSession restored = store.get("bj-1");

        assertThat(restored).isNotNull();
        BlackjackState restoredState = restored.state();
        assertThat(restoredState.sessionId()).isEqualTo("bj-1");
        assertThat(restoredState.balance()).isEqualTo(dealt.balance());
        assertThat(restoredState.difficulty()).isEqualTo(DealerDifficulty.AGGRESSIVE);
        assertThat(restoredState.phase()).isEqualTo(dealt.phase());
        assertThat(restoredState.cardsRemaining()).isEqualTo(dealt.cardsRemaining());
        assertThat(restoredState.playerCards()).isEqualTo(dealt.playerCards());
        if (dealt.phase() == RoundPhase.PLAYER_TURN) {
            assertThat(restoredState.dealerCards()).hasSize(1);
            assertThat(restoredState.dealerValue()).isNull();
        }
    }

    @Test
    @DisplayName("Minesweeper round-trip preserves board dimensions, flags, opened cells, and mines")
    void minesweeperRoundTrip() {
        RedisMinesweeperSessionStore store = new RedisMinesweeperSessionStore(redisTemplate, objectMapper);
        MinesweeperSession session = new MinesweeperSession("ms-1", 8, 8, 10);
        session.open(0, 0);
        session.toggleFlag(7, 7);
        MinesweeperState before = session.state();

        store.save(session);
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq("games:session:minesweeper:ms-1"), jsonCaptor.capture(), eq(Duration.ofMinutes(30)));

        when(valueOps.get("games:session:minesweeper:ms-1")).thenReturn(jsonCaptor.getValue());
        MinesweeperSession restored = store.get("ms-1");

        assertThat(restored).isNotNull();
        MinesweeperState after = restored.state();
        assertThat(after.sessionId()).isEqualTo("ms-1");
        assertThat(after.rows()).isEqualTo(8);
        assertThat(after.cols()).isEqualTo(8);
        assertThat(after.totalMines()).isEqualTo(10);
        assertThat(after.flagsPlaced()).isEqualTo(before.flagsPlaced());
        assertThat(after.score()).isEqualTo(before.score());
        assertThat(after.firstClickDone()).isEqualTo(before.firstClickDone());
        MinesweeperCellView flagged = after.cells().stream()
                .filter(c -> c.row() == 7 && c.col() == 7).findFirst().orElseThrow();
        assertThat(flagged.state().name()).isEqualTo("FLAGGED");
    }

    @Test
    @DisplayName("Game2048 round-trip preserves cells, score, moves, and ice blocks")
    void game2048RoundTrip() throws Exception {
        RedisGame2048SessionStore store = new RedisGame2048SessionStore(redisTemplate, objectMapper);
        Game2048Session session = new Game2048Session("g-1");
        session.move(MoveDirection.LEFT);
        Field cellsField = Game2048Session.class.getDeclaredField("cells");
        cellsField.setAccessible(true);
        int[] cells = (int[]) cellsField.get(session);
        cells[15] = -1;
        Field iceField = Game2048Session.class.getDeclaredField("iceBlockCount");
        iceField.setAccessible(true);
        iceField.setInt(session, 1);
        Game2048State before = session.state();

        store.save(session);
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq("games:session:2048:g-1"), jsonCaptor.capture(), eq(Duration.ofMinutes(30)));

        when(valueOps.get("games:session:2048:g-1")).thenReturn(jsonCaptor.getValue());
        Game2048Session restored = store.get("g-1");

        assertThat(restored).isNotNull();
        Game2048State after = restored.state();
        assertThat(after.sessionId()).isEqualTo("g-1");
        assertThat(after.score()).isEqualTo(before.score());
        assertThat(after.movesMade()).isEqualTo(before.movesMade());
        assertThat(after.iceBlockCount()).isEqualTo(1);
        assertThat(after.tiles()).isEqualTo(before.tiles());
    }
}
