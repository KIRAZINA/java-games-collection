package com.KIRA_ZINA.backend.common.idempotency;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "games.storage", havingValue = "in-memory", matchIfMissing = true)
public class InMemoryIdempotencyStore implements IdempotencyStore {

    private final ConcurrentHashMap<String, IdempotencyService.Reservation> store = new ConcurrentHashMap<>();

    @Override
    public IdempotencyService.Reservation get(String fullKey) {
        return store.get(fullKey);
    }

    @Override
    public IdempotencyService.Reservation putIfAbsent(String fullKey, IdempotencyService.Reservation reservation) {
        return store.putIfAbsent(fullKey, reservation);
    }

    @Override
    public void put(String fullKey, IdempotencyService.Reservation reservation) {
        store.put(fullKey, reservation);
    }

    @Override
    public void remove(String fullKey) {
        store.remove(fullKey);
    }

    @Override
    public void cleanupExpired(long nowMs, long ttlMs, int maxEntries) {
        store.entrySet().removeIf(e -> (nowMs - e.getValue().createdAt) > ttlMs);
        while (store.size() > maxEntries) {
            List<String> oldestKeys = store.entrySet().stream()
                    .sorted((a, b) -> Long.compare(a.getValue().createdAt, b.getValue().createdAt))
                    .limit(Math.max(1, maxEntries / 10))
                    .map(Map.Entry::getKey)
                    .collect(Collectors.toList());
            oldestKeys.forEach(store::remove);
        }
    }
}
