package com.KIRA_ZINA.backend.common.idempotency;

/**
 * Storage abstraction for idempotency reservations. Default implementation is
 * in-memory; Redis implementation activates when {@code games.storage=redis}.
 */
public interface IdempotencyStore {

    IdempotencyService.Reservation get(String fullKey);

    /**
     * Atomically stores {@code reservation} only if no entry currently exists
     * for {@code fullKey}. Returns {@code null} when inserted, or the existing
     * reservation otherwise (matching {@code Map.putIfAbsent}).
     */
    IdempotencyService.Reservation putIfAbsent(String fullKey, IdempotencyService.Reservation reservation);

    void put(String fullKey, IdempotencyService.Reservation reservation);

    void remove(String fullKey);

    /**
     * Optional housekeeping hook for in-memory stores. Redis expires entries
     * via key TTL.
     */
    default void cleanupExpired(long nowMs, long ttlMs, int maxEntries) {}
}
