package com.observability.processing.processor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.processing.cache.RedisMetricCache;
import com.observability.processing.dto.MetricBatchPayload;
import com.observability.processing.entity.MetricRecord;
import com.observability.processing.entity.ServiceRecord;
import com.observability.processing.repository.MetricRepository;
import com.observability.processing.repository.ServiceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Instant;
import java.util.*;

/**
 * MetricProcessor — the core pipeline per MetricBatch:
 *
 *  1. Upsert service record in DB (create on first sight)
 *  2. Validate each metric against METRIC_SCHEMA (clamp range, drop unknowns)
 *  3. Bulk-insert all metrics → one DB round-trip for the whole batch
 *  4. Update Redis: latest value + sliding window (60 values)
 *  5. Fire-and-forget async HTTP call to AI anomaly detection service
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MetricProcessor {

    private final ServiceRepository serviceRepo;
    private final MetricRepository  metricRepo;
    private final RedisMetricCache  cache;
    private final WebClient.Builder webClientBuilder;
    private final ObjectMapper      om;

    @Value("${anomaly.service.url:http://localhost:8001}")
    private String anomalyServiceUrl;

    private static final int WINDOW_SIZE = 60;

    /** Allowed metric names with valid [min, max] range */
    private static final Map<String, double[]> METRIC_SCHEMA = Map.ofEntries(
        Map.entry("cpu_usage",      new double[]{0.0,   100.0}),
        Map.entry("memory_usage",   new double[]{0.0,   100.0}),
        Map.entry("memory_bytes",   new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("latency_ms",     new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("latency_p50",    new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("latency_p95",    new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("latency_p99",    new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("request_rate",   new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("error_rate",     new double[]{0.0,   100.0}),
        Map.entry("disk_usage",     new double[]{0.0,   100.0}),
        Map.entry("network_in",     new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("network_out",    new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("gc_pause_ms",    new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("active_threads", new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("queue_depth",    new double[]{0.0,   Double.MAX_VALUE}),
        Map.entry("db_connections", new double[]{0.0,   Double.MAX_VALUE})
    );

    @Transactional
    public void process(MetricBatchPayload batch) {
        if (batch.getServiceId() == null || batch.getMetrics() == null) {
            log.warn("Dropping invalid batch: null serviceId or metrics");
            return;
        }

        // Step 1: Upsert service
        ServiceRecord service = upsertService(batch);

        Instant ts = batch.getTimestampMs() > 0
                ? Instant.ofEpochMilli(batch.getTimestampMs())
                : Instant.now();

        // Step 2+3: Validate → build DB records
        List<MetricRecord> dbRecords = new ArrayList<>();
        Map<String, List<Double>> windows = new HashMap<>();

        for (MetricBatchPayload.MetricEntry m : batch.getMetrics()) {
            if (m.getName() == null || !METRIC_SCHEMA.containsKey(m.getName())) {
                log.trace("Unknown metric '{}', dropping", m.getName());
                continue;
            }

            double[] range   = METRIC_SCHEMA.get(m.getName());
            double   clamped = Math.max(range[0],
                    range[1] == Double.MAX_VALUE ? m.getValue() : Math.min(range[1], m.getValue()));

            String labelsJson = serializeLabels(m.getLabels());

            dbRecords.add(MetricRecord.builder()
                    .serviceId(service.getId())
                    .metricName(m.getName())
                    .value(clamped)
                    .unit(m.getUnit() != null ? m.getUnit() : "")
                    .labels(labelsJson)
                    .timestamp(ts)
                    .build());
        }

        if (!dbRecords.isEmpty()) {
            // Bulk insert — one DB round-trip for all metrics in the batch
            metricRepo.saveAll(dbRecords);
            log.debug("Inserted {} metrics for service={}", dbRecords.size(), batch.getServiceName());
        }

        // Step 4: Redis cache
        for (MetricRecord r : dbRecords) {
            cache.updateLatest(batch.getServiceId(), r.getMetricName(), r.getValue(), ts);
            List<Double> window = cache.appendWindow(
                    batch.getServiceId(), r.getMetricName(), r.getValue(), WINDOW_SIZE);
            windows.put(r.getMetricName(), window);
        }

        // Step 5: Async AI call (fire-and-forget; doesn't block Kafka consumer)
        if (!windows.isEmpty()) {
            callAnomalyDetector(batch.getServiceId(), batch.getServiceName(),
                    Optional.ofNullable(batch.getEnvironment()).orElse("production"), windows);
        }
    }

    // ── Service upsert ────────────────────────────────────────
    private ServiceRecord upsertService(MetricBatchPayload batch) {
        return serviceRepo.findByName(batch.getServiceName())
                .map(existing -> {
                    existing.setLastSeen(Instant.now());
                    return serviceRepo.save(existing);
                })
                .orElseGet(() -> serviceRepo.save(ServiceRecord.builder()
                        .id(batch.getServiceId() != null
                                ? batch.getServiceId()
                                : UUID.randomUUID().toString())
                        .name(batch.getServiceName())
                        .host(Optional.ofNullable(batch.getHost()).orElse("unknown"))
                        .environment(Optional.ofNullable(batch.getEnvironment()).orElse("production"))
                        .lastSeen(Instant.now())
                        .build()));
    }

    // ── AI call (async, non-blocking) ─────────────────────────
    @Async
    public void callAnomalyDetector(String serviceId, String serviceName,
                                     String env, Map<String, List<Double>> windows) {
        Map<String, Object> payload = Map.of(
                "service_id",     serviceId,
                "service_name",   serviceName,
                "environment",    env,
                "metric_windows", windows
        );
        try {
            webClientBuilder.build()
                    .post()
                    .uri(anomalyServiceUrl + "/detect")
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(Map.class)
                    .subscribe(
                        resp -> {
                            @SuppressWarnings("unchecked")
                            List<?> anomalies = (List<?>) resp.getOrDefault("anomalies", List.of());
                            if (!anomalies.isEmpty()) {
                                log.warn("AI detected {} anomalies for service={}", anomalies.size(), serviceName);
                            }
                        },
                        err -> log.error("AI service error for service={}: {}", serviceName, err.getMessage())
                    );
        } catch (Exception e) {
            log.error("Failed to call AI service: {}", e.getMessage());
        }
    }

    private String serializeLabels(Map<String, String> labels) {
        if (labels == null || labels.isEmpty()) return "{}";
        try { return om.writeValueAsString(labels); }
        catch (Exception e) { return "{}"; }
    }
}
