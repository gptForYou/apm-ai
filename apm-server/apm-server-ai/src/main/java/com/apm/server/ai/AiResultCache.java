package com.apm.server.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Simple in-memory LRU cache for AI results, keyed by request hash.
 * Evicts oldest entries when max size is reached.
 */
public class AiResultCache {

    private static final Logger log = LoggerFactory.getLogger(AiResultCache.class);

    private final int maxEntries;
    private final long ttlMs;
    private final LinkedHashMap<String, CacheEntry> cache;
    private final AtomicLong hitCount = new AtomicLong();
    private final AtomicLong missCount = new AtomicLong();
    private final AtomicLong putCount = new AtomicLong();
    private final AtomicLong evictionCount = new AtomicLong();

    public AiResultCache(int maxEntries, long ttlMinutes) {
        this.maxEntries = maxEntries;
        this.ttlMs = ttlMinutes * 60 * 1000;
        this.cache = new LinkedHashMap<String, CacheEntry>(maxEntries, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                boolean evict = size() > AiResultCache.this.maxEntries;
                if (evict) {
                    evictionCount.incrementAndGet();
                }
                return evict;
            }
        };
    }

    /**
     * Get cached result if present and not expired.
     */
    public synchronized String get(String key) {
        CacheEntry entry = cache.get(key);
        if (entry == null) {
            missCount.incrementAndGet();
            return null;
        }
        if (System.currentTimeMillis() - entry.timestamp > ttlMs) {
            cache.remove(key);
            missCount.incrementAndGet();
            return null;
        }
        hitCount.incrementAndGet();
        log.debug("[Cache] HIT key={}", key);
        return entry.value;
    }

    /**
     * Put result into cache.
     */
    public synchronized void put(String key, String value) {
        cache.put(key, new CacheEntry(value, System.currentTimeMillis()));
        putCount.incrementAndGet();
        log.debug("[Cache] PUT key={}", key);
    }

    /**
     * Generate cache key from request parameters.
     */
    public static String key(String type, String... parts) {
        StringBuilder sb = new StringBuilder(type);
        for (String p : parts) {
            sb.append(':').append(p == null ? "" : p);
        }
        return sb.toString();
    }

    public synchronized int size() { return cache.size(); }
    public synchronized void clear() { cache.clear(); }

    /**
     * Cache counters for statistics display.
     */
    public Map<String, Object> stats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        synchronized (this) {
            stats.put("entries", cache.size());
        }
        stats.put("hits", hitCount.get());
        stats.put("misses", missCount.get());
        stats.put("puts", putCount.get());
        stats.put("evictions", evictionCount.get());
        long hits = hitCount.get();
        long misses = missCount.get();
        long lookups = hits + misses;
        stats.put("hitRate", lookups > 0 ? Math.round(hits * 10000.0 / lookups) / 10000.0 : 0.0);
        return stats;
    }

    private static class CacheEntry {
        final String value;
        final long timestamp;

        CacheEntry(String value, long timestamp) {
            this.value = value;
            this.timestamp = timestamp;
        }
    }
}
