package com.observability.api.controller;

import com.observability.api.service.AnomalyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/anomalies")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class AnomaliesController {

    private final AnomalyService anomalyService;

    /** List anomalies with optional filters */
    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false) String  serviceId,
            @RequestParam(required = false) String  severity,
            @RequestParam(required = false) Boolean resolved,
            @RequestParam(defaultValue = "24")  int hours,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0")   int offset) {

        var anomalies = anomalyService.listAnomalies(serviceId, severity, resolved, hours, limit, offset);
        return ResponseEntity.ok(Map.of("anomalies", anomalies, "count", anomalies.size()));
    }

    /** Get one anomaly by ID */
    @GetMapping("/{id}")
    public ResponseEntity<?> getById(@PathVariable String id) {
        return anomalyService.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Mark anomaly resolved (from dashboard "Resolve" button) */
    @PatchMapping("/{id}/resolve")
    public ResponseEntity<Map<String, Object>> resolve(@PathVariable String id) {
        anomalyService.resolve(id);
        return ResponseEntity.ok(Map.of("status", "resolved", "id", id));
    }

    /** Platform-wide stats (header cards on dashboard) */
    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> stats() {
        return ResponseEntity.ok(anomalyService.getStats());
    }
}
