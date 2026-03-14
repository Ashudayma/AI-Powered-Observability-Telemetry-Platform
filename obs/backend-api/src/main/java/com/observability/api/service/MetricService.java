package com.observability.api.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.api.entity.MetricRecord;
import com.observability.api.repository.MetricRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class MetricService {

    private final MetricRepository      metricRepo;
    private final StringRedisTemplate   redis;
    private final ObjectMapper          om;

    /** Time-series query: all metrics for a service in a time window */
    public List<Map<String, Object>> getTimeSeries(String serviceId,
                                                    String metricName, int hours) {
        Instant from = Instant.now().minus(hours, ChronoUnit.HOURS);
        Instant to   = Instant.now();
        List<MetricRecord> records = metricName != null && !metricName.isBlank()
            ? metricRepo.findByServiceIdAndMetricNameAndTimestampBetweenOrderByTimestampDesc(
                    serviceId, metricName, from, to)
            : metricRepo.findByServiceIdAndTimestampBetweenOrderByTimestampDesc(
                    serviceId, from, to);

        return records.stream().map(r -> Map.<String, Object>of(
                "metric_name", r.getMetricName(),
                "value",       r.getValue(),
                "unit",        r.getUnit() != null ? r.getUnit() : "",
                "timestamp",   r.getTimestamp().toString()
        )).toList();
    }

    /** Latest values from Redis cache (fast, no DB hit) */
    public Map<String, Object> getLatest(String serviceId) {
        Map<Object, Object> raw = redis.opsForHash().entries("metrics:" + serviceId + ":latest");
        Map<String, Object> result = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            try {
                result.put(k.toString(), om.readValue(v.toString(), Map.class));
            } catch (Exception e) {
                result.put(k.toString(), v.toString());
            }
        });
        return result;
    }
}
