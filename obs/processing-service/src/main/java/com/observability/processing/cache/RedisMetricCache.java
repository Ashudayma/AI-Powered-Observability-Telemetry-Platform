package com.observability.processing.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * RedisMetricCache — two data structures:
 *
 * 1. HASH  metrics:{serviceId}:latest
 *    Field = metric_name, Value = JSON {value, ts}
 *    TTL 60s — dashboard "current value" reads
 *
 * 2. LIST  metrics:{serviceId}:{metricName}:window
 *    Right-appended, LTRIM to last 60 values = sliding window
 *    TTL 300s — AI model reads this for anomaly scoring
 *
 * 3. STRING  alerts:dedup:{serviceId}:{metricName}
 *    SET NX + TTL — deduplication key for alert suppression
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class RedisMetricCache {

    private final StringRedisTemplate redis;
    private final ObjectMapper        om;

    private static final Duration LATEST_TTL = Duration.ofSeconds(60);
    private static final Duration WINDOW_TTL = Duration.ofSeconds(300);
    private static final Duration DEDUP_TTL  = Duration.ofSeconds(300);

    // ── Latest values ─────────────────────────────────────────
    public void updateLatest(String serviceId, String metricName,
                              double value, Instant ts) {
        try {
            String key  = "metrics:" + serviceId + ":latest";
            String data = om.writeValueAsString(Map.of("value", value, "ts", ts.toString()));
            redis.opsForHash().put(key, metricName, data);
            redis.expire(key, LATEST_TTL);
        } catch (Exception e) {
            log.error("Redis updateLatest: {}", e.getMessage());
        }
    }

    public Map<Object, Object> getLatest(String serviceId) {
        return redis.opsForHash().entries("metrics:" + serviceId + ":latest");
    }

    // ── Sliding window ────────────────────────────────────────
    /**
     * Append one value to the sliding window, trim to maxSize,
     * return the current window as a List<Double>.
     */
    public List<Double> appendWindow(String serviceId, String metricName,
                                      double value, int maxSize) {
        String key = "metrics:" + serviceId + ":" + metricName + ":window";
        try {
            redis.opsForList().rightPush(key, String.valueOf(value));
            redis.opsForList().trim(key, -maxSize, -1);
            redis.expire(key, WINDOW_TTL);
            List<String> raw = redis.opsForList().range(key, 0, -1);
            if (raw == null) return List.of();
            return raw.stream().map(Double::parseDouble).toList();
        } catch (Exception e) {
            log.error("Redis appendWindow: {}", e.getMessage());
            return List.of();
        }
    }

    // ── Alert deduplication ───────────────────────────────────
    /**
     * Returns true when the alert key already existed (duplicate).
     * Uses SET NX (only set if Not eXists) as an atomic check-and-set.
     */
    public boolean isAlertDuplicate(String serviceId, String metricName) {
        String key = "alerts:dedup:" + serviceId + ":" + metricName;
        Boolean isNew = redis.opsForValue().setIfAbsent(key, "1", DEDUP_TTL);
        return Boolean.FALSE.equals(isNew); // false = key existed = duplicate
    }
}
