package com.KIRA_ZINA.backend.common.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/**
 * Shared wrapper around {@link IdempotencyService} for controllers: handles the
 * optional Idempotency-Key check, response snapshotting with Spring's shared
 * ObjectMapper, replay deserialization, and the in-progress 409 mapping.
 */
@Component
public class IdempotentRequestExecutor {

    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;

    public IdempotentRequestExecutor(IdempotencyService idempotencyService, ObjectMapper objectMapper) {
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
    }

    public <T> T execute(String scope, String resourceId, String idempotencyKey,
                         Class<T> responseType,
                         IdempotencyService.SupplierWithException<T> action) throws Exception {
        if (idempotencyKey == null || idempotencyKey.isEmpty()) {
            return action.get();
        }
        try {
            return idempotencyService.execute(scope, resourceId, idempotencyKey,
                    action, this::snapshot200);
        } catch (IdempotencyService.IdempotencyReplayException replay) {
            return objectMapper.readValue(replay.body, responseType);
        } catch (IdempotencyService.IdempotencyInProgressException inProgress) {
            throw new IllegalStateException("Duplicate request in progress");
        }
    }

    public void executeNoContent(String scope, String resourceId, String idempotencyKey,
                                 Runnable action) throws Exception {
        if (idempotencyKey == null || idempotencyKey.isEmpty()) {
            action.run();
            return;
        }
        try {
            idempotencyService.execute(scope, resourceId, idempotencyKey,
                    () -> {
                        action.run();
                        return null;
                    },
                    r -> new IdempotencyService.CachedResponseSnapshot(204, ""));
        } catch (IdempotencyService.IdempotencyReplayException replay) {
            // replay no-op for 204
        } catch (IdempotencyService.IdempotencyInProgressException inProgress) {
            throw new IllegalStateException("Duplicate request in progress");
        }
    }

    private IdempotencyService.CachedResponseSnapshot snapshot200(Object value) {
        try {
            return new IdempotencyService.CachedResponseSnapshot(200,
                    objectMapper.writeValueAsString(value));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize idempotent response", e);
        }
    }
}
