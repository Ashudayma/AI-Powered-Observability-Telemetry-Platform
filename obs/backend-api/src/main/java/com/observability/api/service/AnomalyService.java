package com.observability.api.service;

import com.observability.api.entity.AnomalyRecord;
import com.observability.api.repository.AnomalyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AnomalyService {

    private final AnomalyRepository repo;

    public List<Map<String, Object>> listAnomalies(
            String serviceId, String severity, Boolean resolved,
            int hours, int limit, int offset) {

        Instant since = Instant.now().minus(hours, ChronoUnit.HOURS);
        var page = PageRequest.of(Math.max(0, offset / Math.max(1, limit)), limit);
        return repo.findFiltered(serviceId, severity, resolved, since, page)
                   .stream().map(this::toMap).toList();
    }

    public Optional<Map<String, Object>> findById(String id) {
        return repo.findById(id).map(this::toMap);
    }

    @Transactional
    public void resolve(String id) {
        repo.resolve(id, Instant.now());
    }

    /** Called by AnomalyKafkaListener to persist AI-detected events */
    @Transactional
    public AnomalyRecord save(String serviceId, String metricName, double score,
                               String severity, String modelUsed, Double expected,
                               double actual, String description, String rootCause) {
        return repo.save(AnomalyRecord.builder()
                .serviceId(serviceId).metricName(metricName)
                .anomalyScore(score).severity(severity)
                .modelUsed(modelUsed).expectedValue(expected)
                .actualValue(actual).description(description)
                .rootCause(rootCause).resolved(false)
                .detectedAt(Instant.now()).build());
    }

    public Map<String, Object> getStats() {
        return Map.of(
            "total",    repo.count(),
            "active",   repo.countByResolvedFalse(),
            "critical", repo.countBySeverityAndResolvedFalse("critical"),
            "high",     repo.countBySeverityAndResolvedFalse("high")
        );
    }

    private Map<String, Object> toMap(AnomalyRecord a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id",             a.getId());
        m.put("service_id",     a.getServiceId());
        m.put("metric_name",    a.getMetricName());
        m.put("anomaly_score",  a.getAnomalyScore());
        m.put("severity",       a.getSeverity());
        m.put("model_used",     a.getModelUsed());
        m.put("expected_value", a.getExpectedValue());
        m.put("actual_value",   a.getActualValue());
        m.put("description",    a.getDescription());
        m.put("root_cause",     a.getRootCause());
        m.put("resolved",       a.getResolved());
        m.put("detected_at",    a.getDetectedAt());
        m.put("resolved_at",    a.getResolvedAt());
        return m;
    }
}
