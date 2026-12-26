package com.KIRA_ZINA.backend.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.KIRA_ZINA.backend.blackjack.domain.BlackjackSession;
import com.KIRA_ZINA.backend.blackjack.service.BlackjackSessionService;
import com.KIRA_ZINA.backend.minesweeper.service.MinesweeperSessionService;
import com.KIRA_ZINA.backend.twentyfortyeight.service.Game2048SessionService;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Room polling does not drain blackjack notifications")
class RoomPollNotificationTest {

    @Test
    @DisplayName("getRoomState()/getRoomProgress() preserve notifications pending for the player")
    void roomPollingDoesNotDrainNotifications() throws Exception {
        BlackjackSessionService blackjackSessions = new BlackjackSessionService();
        GameRoomService roomService = new GameRoomService(
                blackjackSessions,
                new MinesweeperSessionService(),
                new Game2048SessionService());
        GameSettings singlePlayerBlackjack = new GameSettings(
                GameType.BLACKJACK,
                Map.of("initialBalance", 100.0, "difficulty", "BASIC"),
                false, null, false, 1, 0, true);
        GameRoom.RoomSummary created =
                roomService.createRoom("Poll Room", singlePlayerBlackjack, "poll-owner", "Owner");

        BlackjackSession session = onlySession(blackjackSessions);
        queueNotification(session, "Blackjack! You win 3:2!");

        roomService.getRoomState(created.roomId());
        roomService.getRoomProgress(created.roomId());

        assertThat(session.state().notifications())
                .as("room state/progress polling must not consume the player's pending notification")
                .containsExactly("Blackjack! You win 3:2!");
    }

    @SuppressWarnings("unchecked")
    private static BlackjackSession onlySession(BlackjackSessionService service) throws Exception {
        Field storeField = BlackjackSessionService.class.getDeclaredField("sessionStore");
        storeField.setAccessible(true);
        Object store = storeField.get(service);
        Field sessionsField = store.getClass().getDeclaredField("sessions");
        sessionsField.setAccessible(true);
        Map<String, BlackjackSession> sessions = (Map<String, BlackjackSession>) sessionsField.get(store);
        return sessions.values().iterator().next();
    }

    @SuppressWarnings("unchecked")
    private static void queueNotification(BlackjackSession session, String message) throws Exception {
        Field notificationsField = BlackjackSession.class.getDeclaredField("notifications");
        notificationsField.setAccessible(true);
        ((List<String>) notificationsField.get(session)).add(message);
    }
}
