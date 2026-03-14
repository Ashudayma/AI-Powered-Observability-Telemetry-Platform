package com.observability.alert.dedup;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * AlertDeduplicator — prevents alert storms.
 *
 * If service-A CPU is at 95% for 10 minutes, we'd send 600 identical alerts.
 * This uses Redis SET NX (set if Not eXists) as an atomic lock.
 * The key expires after ttlSeconds → alerts resume after the incident ends.
 */
@Component
@RequiredArgsConstructor
public class AlertDeduplicator {

    private final StringRedisTemplate redis;

    @Value("${alerts.dedup-ttl-seconds:300}")
    private int ttlSeconds;

    /**
     * Returns true if this alert is a DUPLICATE (already sent recently).
     * Side-effect: marks the alert as sent if it's new.
     */
    public boolean isDuplicate(String serviceId, String metricName) {
        String key = "alerts:dedup:" + serviceId + ":" + metricName;
        Boolean isNew = redis.opsForValue().setIfAbsent(key, "1", Duration.ofSeconds(ttlSeconds));
        return Boolean.FALSE.equals(isNew); // false = key existed = duplicate
    }
}
