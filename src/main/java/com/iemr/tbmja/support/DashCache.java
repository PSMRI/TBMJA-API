package com.iemr.tbmja.support;

import com.iemr.tbmja.config.AppProperties;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Short-lived Redis cache for dashboard tiles (replaces the in-memory Map in cache.js).
 * Concurrent callers for the same key in this JVM share one computation. If Redis is down the
 * value is computed directly and the page still works.
 *
 * <p>Values always come back as a JSON round trip (Map / List / Number / String), whether they were
 * computed now or read from Redis, so callers see the same shapes either way.</p>
 */
@Component
public class DashCache {

    public static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };

    /**
     * How long a dashboard answer is kept: one hour. Answers come from db_reporting, which changes only at the
     * nightly run, and that run empties the cache when it finishes.
     */
    static final long DASH_TTL_MS = 3_600_000L;

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final String prefix;
    private final long dashTtlMs;
    private final long geoLabelTtlMs;
    private final Map<String, CompletableFuture<String>> inflight = new ConcurrentHashMap<>();
    private volatile long redisWarnAt = 0;

    public DashCache(StringRedisTemplate redis, ObjectMapper json, AppProperties props) {
        this.redis = redis;
        this.json = json;
        this.prefix = props.getCache().getPrefix();
        this.dashTtlMs = DASH_TTL_MS;
        this.geoLabelTtlMs = props.getCache().getGeoLabelTtlMs();
    }

    public long dashTtlMs() { return dashTtlMs; }

    /**
     * Deletes every cached answer (all keys under the prefix), so the next request reads the newly swapped
     * db_reporting. Called after each successful nightly run. Returns how many keys went; -1 if Redis failed.
     */
    public long evictAll() {
        try {
            Long n = redis.execute((RedisCallback<Long>) conn -> {
                long deleted = 0;
                java.util.List<byte[]> batch = new java.util.ArrayList<>();
                ScanOptions opts = ScanOptions.scanOptions().match(prefix + "*").count(1000).build();
                try (Cursor<byte[]> c = conn.keyCommands().scan(opts)) {
                    while (c.hasNext()) {
                        batch.add(c.next());
                        if (batch.size() == 1000) {
                            Long d = conn.keyCommands().del(batch.toArray(new byte[0][]));
                            deleted += d == null ? 0 : d;
                            batch.clear();
                        }
                    }
                }
                if (!batch.isEmpty()) {
                    Long d = conn.keyCommands().del(batch.toArray(new byte[0][]));
                    deleted += d == null ? 0 : d;
                }
                return deleted;
            });
            return n == null ? 0 : n;
        } catch (RuntimeException e) {
            redisWarn(e);
            return -1;
        }
    }
    public long geoLabelTtlMs() { return geoLabelTtlMs; }

    /** cachedFilter(name, F, DASH_TTL_MS, fn) for a Map result. */
    public Map<String, Object> filterMap(String name, com.iemr.tbmja.dto.Filters f, Supplier<?> fn) {
        return once(f.cacheKey(name), dashTtlMs, MAP, fn);
    }

    /** cachedFilter for any result type. */
    public <T> T filter(String name, com.iemr.tbmja.dto.Filters f, TypeReference<T> type, Supplier<?> fn) {
        return once(f.cacheKey(name), dashTtlMs, type, fn);
    }

    public <T> T once(String key, long ttlMs, TypeReference<T> type, Supplier<?> fn) {
        String text = onceText(key, ttlMs, fn);
        try {
            return json.readValue(text, type);
        } catch (Exception e) {
            throw new IllegalStateException("cache decode " + key, e);
        }
    }

    private String onceText(String key, long ttlMs, Supplier<?> fn) {
        String full = prefix + key;
        String hit = redisGet(full);
        if (hit != null) return hit;
        CompletableFuture<String> mine = new CompletableFuture<>();
        CompletableFuture<String> running = inflight.putIfAbsent(full, mine);
        if (running != null) return Par.join(running);
        try {
            String text = json.writeValueAsString(fn.get());
            redisSet(full, text, ttlMs);
            mine.complete(text);
            return text;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } catch (Exception e) {
            IllegalStateException wrapped = new IllegalStateException("cache encode " + key, e);
            mine.completeExceptionally(wrapped);
            throw wrapped;
        } finally {
            inflight.remove(full, mine);
        }
    }

    private String redisGet(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (RuntimeException e) {
            redisWarn(e);
            return null;
        }
    }

    private void redisSet(String key, String value, long ttlMs) {
        try {
            redis.opsForValue().set(key, value, Duration.ofMillis(Math.max(1, ttlMs)));
        } catch (RuntimeException e) {
            redisWarn(e);
        }
    }

    private void redisWarn(RuntimeException e) {
        long now = System.currentTimeMillis();
        if (now - redisWarnAt > 60_000) {
            redisWarnAt = now;
            Log.warn("redis.cache_unavailable", Log.err(e));
        }
    }
}
