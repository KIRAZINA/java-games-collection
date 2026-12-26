package com.KIRA_ZINA.backend.config;

import com.KIRA_ZINA.backend.common.GameRoomService;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Authenticates STOMP CONNECT frames with the same per-room player token used
 * by the REST API and blocks cross-room subscriptions.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    public static final String ATTR_ROOM_ID = "ws.auth.roomId";
    public static final String ATTR_PLAYER_ID = "ws.auth.playerId";
    public static final String HEADER_ROOM_ID = "roomId";
    public static final String HEADER_PLAYER_ID = "playerId";
    public static final String HEADER_PLAYER_TOKEN = "X-Player-Token";

    private static final Pattern ROOM_TOPIC = Pattern.compile("^/topic/rooms/([^/]+)(?:/.*)?$");

    private final GameRoomService roomService;

    public StompAuthChannelInterceptor(GameRoomService roomService) {
        this.roomService = roomService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        if (StompCommand.CONNECT.equals(accessor.getCommand())
                || StompCommand.STOMP.equals(accessor.getCommand())) {
            authenticateConnect(accessor);
        } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            authorizeSubscribe(accessor);
        }
        return message;
    }

    private void authenticateConnect(StompHeaderAccessor accessor) {
        String roomId = nativeHeader(accessor, HEADER_ROOM_ID);
        String playerId = nativeHeader(accessor, HEADER_PLAYER_ID);
        String playerToken = nativeHeader(accessor, HEADER_PLAYER_TOKEN);

        if (roomId == null || roomId.isBlank() || playerId == null || playerId.isBlank()) {
            throw new SecurityException("Missing STOMP CONNECT credentials (roomId, playerId, X-Player-Token)");
        }
        try {
            roomService.verifyPlayerToken(roomId, playerId, playerToken);
        } catch (SecurityException e) {
            throw e;
        } catch (RuntimeException e) {
            // Unknown room / malformed credentials are authentication failures
            // at the STOMP boundary too; refuse the connection cleanly.
            throw new SecurityException("Invalid STOMP CONNECT credentials", e);
        }

        Map<String, Object> attributes = accessor.getSessionAttributes();
        if (attributes == null) {
            attributes = new HashMap<>();
            accessor.setSessionAttributes(attributes);
        }
        attributes.put(ATTR_ROOM_ID, roomId);
        attributes.put(ATTR_PLAYER_ID, playerId);
        Principal principal = new StompPrincipal(playerId);
        accessor.setUser(principal);
    }

    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        String destination = accessor.getDestination();
        if (destination == null) {
            return;
        }
        Matcher matcher = ROOM_TOPIC.matcher(destination);
        if (!matcher.matches()) {
            return;
        }
        String subscribedRoomId = matcher.group(1);
        Map<String, Object> attributes = accessor.getSessionAttributes();
        Object authenticatedRoomId = attributes != null ? attributes.get(ATTR_ROOM_ID) : null;
        if (!(authenticatedRoomId instanceof String roomId) || !roomId.equals(subscribedRoomId)) {
            throw new SecurityException(
                    "Cross-room subscription denied for destination " + destination);
        }
    }

    private static String nativeHeader(StompHeaderAccessor accessor, String name) {
        String value = accessor.getFirstNativeHeader(name);
        if (value == null) {
            value = accessor.getFirstNativeHeader(name.toLowerCase(Locale.ROOT));
        }
        return value;
    }
}
