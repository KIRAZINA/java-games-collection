package com.KIRA_ZINA.backend.common.idempotency;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

@Component
public class IdempotencyService {

    public static final long TTL_MS = 10 * 60 * 1000L;
    private static final int MAX_ENTRIES = 50_000;
    private static final long PENDING_TIMEOUT_MS = 5000L;
    private static final long REDIS_POLL_INTERVAL_MS = 50L;

    private final IdempotencyStore store;

    public IdempotencyService() {
        this(new InMemoryIdempotencyStore());
    }

    @Autowired
    public IdempotencyService(IdempotencyStore store) {
        this.store = store != null ? store : new InMemoryIdempotencyStore();
    }

    public static class Reservation {
        @JsonProperty("state")
        final String state; // "PENDING" or "COMPLETED"
        @JsonProperty("status")
        final int status;
        @JsonProperty("body")
        final String body;
        @JsonProperty("createdAt")
        final long createdAt;
        @JsonIgnore
        final transient CountDownLatch latch;

        Reservation(String state) {
            this.state = state;
            this.status = -1;
            this.body = null;
            this.createdAt = System.currentTimeMillis();
            this.latch = new CountDownLatch(1);
        }

        Reservation(String state, int status, String body) {
            this.state = state;
            this.status = status;
            this.body = body;
            this.createdAt = System.currentTimeMillis();
            this.latch = new CountDownLatch(1);
            this.latch.countDown();
        }

        @JsonCreator
        public Reservation(
                @JsonProperty("state") String state,
                @JsonProperty("status") int status,
                @JsonProperty("body") String body,
                @JsonProperty("createdAt") long createdAt) {
            this.state = state;
            this.status = status;
            this.body = body;
            this.createdAt = createdAt;
            // Deserialized cross-JVM reservations have no in-process latch;
            // awaitCompletion() falls back to short polling against the store.
            this.latch = null;
        }

        public String getState() { return state; }
        public int getStatus() { return status; }
        public String getBody() { return body; }
        public long getCreatedAt() { return createdAt; }
    }

    public String makeKey(String scope, String resourceId, String idempotencyKey) {
        return scope + ":" + (resourceId != null ? resourceId : "global") + ":" + idempotencyKey;
    }

    public <T> T execute(String scope, String resourceId, String idempotencyKey,
                         SupplierWithException<T> action,
                         Function<T, CachedResponseSnapshot> snapshotter) throws Exception {
        String fullKey = makeKey(scope, resourceId, idempotencyKey);
        Reservation res = store.get(fullKey);

        if (res != null && "COMPLETED".equals(res.state)) {
            if ((System.currentTimeMillis() - res.createdAt) > TTL_MS) {
                store.remove(fullKey);
                return executeScope(action, snapshotter, scope, resourceId, idempotencyKey, fullKey);
            }
            // Replay completed 2xx response
            throw new IdempotencyReplayException(res.status, res.body);
        }

        if (res != null && "PENDING".equals(res.state)) {
            awaitCompletion(fullKey, res);
            Reservation current = store.get(fullKey);
            if (current != null && "COMPLETED".equals(current.state)) {
                if ((System.currentTimeMillis() - current.createdAt) > TTL_MS) {
                    store.remove(fullKey);
                    return executeScope(action, snapshotter, scope, resourceId, idempotencyKey, fullKey);
                }
                throw new IdempotencyReplayException(current.status, current.body);
            }
            // Still pending (or reservation was released after a failed attempt) after timeout
            throw new IdempotencyInProgressException();
        }

        return executeScope(action, snapshotter, scope, resourceId, idempotencyKey, fullKey);
    }

    private <T> T executeScope(SupplierWithException<T> action,
                               Function<T, CachedResponseSnapshot> snapshotter,
                               String scope, String resourceId, String idempotencyKey, String fullKey) throws Exception {
        Reservation pending = new Reservation("PENDING");
        Reservation existing = store.putIfAbsent(fullKey, pending);
        if (existing != null) {
            if ("PENDING".equals(existing.state)) {
                awaitCompletion(fullKey, existing);
                Reservation after = store.get(fullKey);
                if (after != null && "COMPLETED".equals(after.state)) {
                    if ((System.currentTimeMillis() - after.createdAt) > TTL_MS) {
                        store.remove(fullKey);
                        return executeScope(action, snapshotter, scope, resourceId, idempotencyKey, fullKey);
                    }
                    throw new IdempotencyReplayException(after.status, after.body);
                }
                throw new IdempotencyInProgressException();
            }
            if ("COMPLETED".equals(existing.state)) {
                if ((System.currentTimeMillis() - existing.createdAt) > TTL_MS) {
                    store.remove(fullKey);
                    return executeScope(action, snapshotter, scope, resourceId, idempotencyKey, fullKey);
                }
                throw new IdempotencyReplayException(existing.status, existing.body);
            }
        }

        try {
            T result = action.get();
            CachedResponseSnapshot snapshot = snapshotter != null ? snapshotter.apply(result) : null;
            if (snapshot != null && snapshot.status >= 200 && snapshot.status < 300) {
                store.put(fullKey, new Reservation("COMPLETED", snapshot.status, snapshot.body));
            } else {
                store.remove(fullKey);
            }
            pending.latch.countDown();
            return result;
        } catch (Exception e) {
            store.remove(fullKey);
            pending.latch.countDown();
            throw e;
        }
    }

    private void awaitCompletion(String fullKey, Reservation pending) throws InterruptedException {
        if (pending.latch != null) {
            pending.latch.await(PENDING_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return;
        }
        long deadline = System.currentTimeMillis() + PENDING_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            Reservation current = store.get(fullKey);
            if (current == null || !"PENDING".equals(current.state)) {
                return;
            }
            Thread.sleep(REDIS_POLL_INTERVAL_MS);
        }
    }

    public ResponseEntity<Object> replayResponse(String scope, String resourceId, String idempotencyKey) throws IdempotencyReplayException {
        String fullKey = makeKey(scope, resourceId, idempotencyKey);
        Reservation res = store.get(fullKey);
        if (res == null || !"COMPLETED".equals(res.state)) {
            throw new IdempotencyReplayException(-1, null);
        }
        if ((System.currentTimeMillis() - res.createdAt) > TTL_MS) {
            store.remove(fullKey);
            throw new IdempotencyReplayException(-1, null);
        }
        throw new IdempotencyReplayException(res.status, res.body);
    }

    public CachedResponseSnapshot replayCachedResponse(String scope, String resourceId, String idempotencyKey) {
        String fullKey = makeKey(scope, resourceId, idempotencyKey);
        Reservation res = store.get(fullKey);
        if (res == null || !"COMPLETED".equals(res.state)) return null;
        if ((System.currentTimeMillis() - res.createdAt) > TTL_MS) {
            store.remove(fullKey);
            return null;
        }
        return new CachedResponseSnapshot(res.status, res.body);
    }

    @Scheduled(fixedDelayString = "${games.idempotency.cleanup-delay-ms:600000}")
    public void cleanupExpired() {
        store.cleanupExpired(System.currentTimeMillis(), TTL_MS, MAX_ENTRIES);
    }

    @FunctionalInterface
    public interface SupplierWithException<T> {
        T get() throws Exception;
    }

    public static class CachedResponseSnapshot {
        public final int status;
        public final String body;
        public CachedResponseSnapshot(int status, String body) {
            this.status = status; this.body = body;
        }
    }

    public static class IdempotencyReplayException extends RuntimeException {
        public final int status;
        public final String body;
        public IdempotencyReplayException(int status, String body) {
            super("Idempotency replay: status=" + status);
            this.status = status;
            this.body = body;
        }
    }

    public static class IdempotencyInProgressException extends IllegalStateException {
        public IdempotencyInProgressException() {
            super("Duplicate request in progress");
        }
    }
}
