package com.observability.api.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "anomalies", indexes = {
    @Index(name = "idx_anomalies_svc",     columnList = "service_id, detected_at DESC"),
    @Index(name = "idx_anomalies_open",    columnList = "resolved, detected_at DESC")
})
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class AnomalyRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(name = "service_id",    nullable = false, length = 36)  private String  serviceId;
    @Column(name = "metric_name",   nullable = false, length = 100) private String  metricName;
    @Column(name = "anomaly_score", nullable = false)                private Double  anomalyScore;
    @Column(nullable = false, length = 20)                           private String  severity;
    @Column(name = "model_used",    nullable = false, length = 100) private String  modelUsed;
    @Column(name = "expected_value")                                  private Double  expectedValue;
    @Column(name = "actual_value",  nullable = false)                private Double  actualValue;
    @Column(columnDefinition = "TEXT")                               private String  description;
    @Column(name = "root_cause",    columnDefinition = "TEXT")       private String  rootCause;
    @Column(nullable = false)                                         private Boolean resolved;
    @Column(name = "detected_at",   nullable = false)                private Instant detectedAt;
    @Column(name = "resolved_at")                                     private Instant resolvedAt;

    @PrePersist
    public void prePersist() {
        if (detectedAt == null) detectedAt = Instant.now();
        if (resolved   == null) resolved   = false;
    }
}
