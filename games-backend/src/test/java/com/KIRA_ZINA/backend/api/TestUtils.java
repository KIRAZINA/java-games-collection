package com.KIRA_ZINA.backend.api;

import com.KIRA_ZINA.backend.blackjack.service.BlackjackSessionService;
import com.KIRA_ZINA.backend.common.GameRoomService;
import org.awaitility.Awaitility;

import java.time.Duration;

public final class TestUtils {
    private TestUtils() {}

    public static void sleepMs(long ms) throws InterruptedException {
        Thread.sleep(ms);
    }

    public static void resetGameRooms(GameRoomService service) throws Exception {
        java.lang.reflect.Field roomStoreField = GameRoomService.class.getDeclaredField("roomStore");
        roomStoreField.setAccessible(true);
        Object roomStore = roomStoreField.get(service);
        if (roomStore instanceof com.KIRA_ZINA.backend.common.store.InMemoryGameRoomStore inMem) {
            inMem.clear();
        }

        java.lang.reflect.Field tokensField = GameRoomService.class.getDeclaredField("playerTokenStore");
        tokensField.setAccessible(true);
        Object tokenStore = tokensField.get(service);
        if (tokenStore instanceof com.KIRA_ZINA.backend.common.store.InMemoryPlayerTokenStore inMem) {
            inMem.clear();
        }
    }

    public static void resetBlackjackSessions(BlackjackSessionService service) throws Exception {
        java.lang.reflect.Field f = BlackjackSessionService.class.getDeclaredField("sessionStore");
        f.setAccessible(true);
        Object store = f.get(service);
        if (store instanceof com.KIRA_ZINA.backend.blackjack.service.InMemoryBlackjackSessionStore inMem) {
            inMem.clear();
        }
    }
}
