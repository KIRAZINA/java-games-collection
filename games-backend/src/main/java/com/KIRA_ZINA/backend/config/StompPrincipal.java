package com.KIRA_ZINA.backend.config;

import java.security.Principal;

/**
 * Lightweight STOMP connection principal. A WebSocket connection is bound to
 * exactly one (roomId, playerId) pair at CONNECT time.
 */
public record StompPrincipal(String playerId) implements Principal {
    @Override
    public String getName() {
        return playerId;
    }
}
