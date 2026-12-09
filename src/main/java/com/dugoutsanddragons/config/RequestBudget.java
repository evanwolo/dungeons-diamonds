package com.dugoutsanddragons.config;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Fixed, bounded, per-instance budgets. Edge limits are still needed across replicas. */
@Component
public class RequestBudget {
    private static final int MAX_KEYS = 10_000;
    private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);
    private final Map<String, Integer> counts =
            new LinkedHashMap<>(1024, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                    return size() > MAX_KEYS;
                }
            };
    private long windowStart = System.nanoTime();

    public synchronized boolean allow(String key, int limit) {
        resetExpiredWindow();
        int used = counts.getOrDefault(key, 0);
        if (used >= limit) return false;
        counts.put(key, used + 1);
        return true;
    }

    public synchronized boolean allowRequest(
            String scope, int sharedLimit, String client, int clientLimit) {
        resetExpiredWindow();
        int sharedUsed = counts.getOrDefault(scope, 0);
        int clientUsed = counts.getOrDefault(client, 0);
        if (sharedUsed >= sharedLimit || clientUsed >= clientLimit) {
            return false;
        }
        counts.put(scope, sharedUsed + 1);
        counts.put(client, clientUsed + 1);
        return true;
    }

    private void resetExpiredWindow() {
        long now = System.nanoTime();
        if (now - windowStart >= MINUTE) {
            counts.clear();
            windowStart = now;
        }
    }
}
