package com.KIRA_ZINA.backend.config;

import com.KIRA_ZINA.backend.blackjack.service.BlackjackSessionService;
import com.KIRA_ZINA.backend.common.GameRoomService;
import com.KIRA_ZINA.backend.common.GameSettings;
import com.KIRA_ZINA.backend.common.GameType;
import com.KIRA_ZINA.backend.minesweeper.service.MinesweeperSessionService;
import com.KIRA_ZINA.backend.twentyfortyeight.service.Game2048SessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import java.security.Principal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("STOMP CONNECT authentication and SUBSCRIBE authorization")
class StompAuthChannelInterceptorTest {

    private StompAuthChannelInterceptor interceptor;
    private String roomId;
    private String token;
    private final MessageChannel channel = mock(MessageChannel.class);

    @BeforeEach
    void setUp() {
        BlackjackSessionService bj = mock(BlackjackSessionService.class);
        MinesweeperSessionService ms = mock(MinesweeperSessionService.class);
        Game2048SessionService tf = mock(Game2048SessionService.class);
        when(bj.state(any())).thenThrow(new IllegalArgumentException("not found"));
        when(ms.state(any())).thenThrow(new IllegalArgumentException("not found"));
        when(tf.state(any())).thenThrow(new IllegalArgumentException("not found"));
        GameRoomService roomService = new GameRoomService(bj, ms, tf);
        roomId = roomService.createRoom(
                "WS Room", GameSettings.defaultFor(GameType.BLACKJACK), "owner-1", "Owner").roomId();
        token = roomService.issuePlayerToken(roomId, "owner-1");
        interceptor = new StompAuthChannelInterceptor(roomService);
    }

    @Test
    @DisplayName("valid CONNECT credentials authenticate the session and set a principal")
    void validConnectAuthenticates() {
        Frame frame = connect("sess-1", roomId, "owner-1", token);

        Message<?> result = interceptor.preSend(frame.message, channel);

        assertThat(result).isNotNull();
        assertThat(frame.attributes)
                .containsEntry(StompAuthChannelInterceptor.ATTR_ROOM_ID, roomId)
                .containsEntry(StompAuthChannelInterceptor.ATTR_PLAYER_ID, "owner-1");
        Principal principal = frame.accessor.getUser();
        assertThat(principal).isInstanceOf(StompPrincipal.class);
        assertThat(principal.getName()).isEqualTo("owner-1");
        assertThat(StompHeaderAccessor.wrap(result).getUser()).isEqualTo(principal);
    }

    @Test
    @DisplayName("CONNECT with missing token is rejected")
    void connectWithoutTokenRejected() {
        Frame frame = connect("sess-2", roomId, "owner-1", null);

        assertThatThrownBy(() -> interceptor.preSend(frame.message, channel))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("CONNECT with wrong token is rejected")
    void connectWithWrongTokenRejected() {
        Frame frame = connect("sess-3", roomId, "owner-1", "wrong-token");

        assertThatThrownBy(() -> interceptor.preSend(frame.message, channel))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("CONNECT with missing roomId/playerId is rejected")
    void connectWithoutIdentityRejected() {
        Frame frame = connect("sess-4", null, "owner-1", token);

        assertThatThrownBy(() -> interceptor.preSend(frame.message, channel))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("CONNECT for an unknown room is rejected as a security failure")
    void connectForUnknownRoomRejected() {
        Frame frame = connect("sess-5", "no-such-room", "owner-1", token);

        assertThatThrownBy(() -> interceptor.preSend(frame.message, channel))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("SUBSCRIBE to the authenticated room's topic and sub-topics is allowed")
    void sameRoomSubscribeAllowed() {
        Map<String, Object> attrs = Map.of(StompAuthChannelInterceptor.ATTR_ROOM_ID, roomId);
        Message<byte[]> main = subscribe("sess-6", attrs, "/topic/rooms/" + roomId);
        Message<byte[]> sub = subscribe("sess-6", attrs, "/topic/rooms/" + roomId + "/presence");

        assertThat(interceptor.preSend(main, channel)).isSameAs(main);
        assertThat(interceptor.preSend(sub, channel)).isSameAs(sub);
    }

    @Test
    @DisplayName("SUBSCRIBE to another room's topic and sub-topics is rejected")
    void crossRoomSubscribeRejected() {
        Map<String, Object> attrs = Map.of(StompAuthChannelInterceptor.ATTR_ROOM_ID, roomId);
        Message<byte[]> otherRoom = subscribe("sess-7", attrs, "/topic/rooms/another-room");
        Message<byte[]> otherRoomSub = subscribe("sess-7", attrs, "/topic/rooms/another-room/presence");

        assertThatThrownBy(() -> interceptor.preSend(otherRoom, channel))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> interceptor.preSend(otherRoomSub, channel))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("SUBSCRIBE to a room topic without authenticated session attributes is rejected")
    void subscribeWithoutAuthenticatedSessionRejected() {
        Message<byte[]> frame = subscribe("sess-8", Map.of(), "/topic/rooms/" + roomId);

        assertThatThrownBy(() -> interceptor.preSend(frame, channel))
                .isInstanceOf(SecurityException.class);
    }

    private static Frame connect(String sessionId, String roomId, String playerId, String token) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setSessionId(sessionId);
        accessor.setLeaveMutable(true);
        Map<String, Object> attributes = new HashMap<>();
        accessor.setSessionAttributes(attributes);
        if (roomId != null) {
            accessor.setNativeHeader(StompAuthChannelInterceptor.HEADER_ROOM_ID, roomId);
        }
        if (playerId != null) {
            accessor.setNativeHeader(StompAuthChannelInterceptor.HEADER_PLAYER_ID, playerId);
        }
        if (token != null) {
            accessor.setNativeHeader(StompAuthChannelInterceptor.HEADER_PLAYER_TOKEN, token);
        }
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        return new Frame(accessor, attributes, message);
    }

    private static Message<byte[]> subscribe(
            String sessionId, Map<String, Object> attributes, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        accessor.setSessionAttributes(new HashMap<>(attributes));
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static final class Frame {
        final StompHeaderAccessor accessor;
        final Map<String, Object> attributes;
        final Message<byte[]> message;

        Frame(StompHeaderAccessor accessor, Map<String, Object> attributes, Message<byte[]> message) {
            this.accessor = accessor;
            this.attributes = attributes;
            this.message = message;
        }
    }
}
