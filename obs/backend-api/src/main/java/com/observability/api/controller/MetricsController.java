package com.observability.api.controller;

import com.observability.api.service.MetricService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * MetricsController — REST API for time-series metric data.
 * All endpoints are read-only; the processing-service writes metrics.
 */
@RestController
@RequestMapping("/api/v1/metrics")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class MetricsController {

    private final MetricService metricService;

    /** Time-series data for a service. Optional filter by metric name. */
    @GetMapping("/{serviceId}")
    public ResponseEntity<Map<String, Object>> getTimeSeries(
            @PathVariable String serviceId,
            @RequestParam(required = false) String metricName,
            @RequestParam(defaultValue = "1") int hours) {

        var data = metricService.getTimeSeries(serviceId, metricName, hours);
        return ResponseEntity.ok(Map.of(
                "service_id", serviceId, "data", data, "count", data.size()));
    }

    /** Latest cached values from Redis (fast, no DB hit) */
    @GetMapping("/{serviceId}/latest")
    public ResponseEntity<Map<String, Object>> getLatest(@PathVariable String serviceId) {
        return ResponseEntity.ok(Map.of(
                "service_id", serviceId,
                "latest",     metricService.getLatest(serviceId)));
    }
}
