package com.observability.alert.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "alerts")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AlertRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(name = "service_id",   nullable = false, length = 36)
    private String serviceId;

    @Column(name = "service_name", nullable = false, length = 255)
    private String serviceName;

    @Column(name = "metric_name",  nullable = false, length = 100)
    private String metricName;

    @Column(nullable = false, length = 20)
    private String severity;

    @Column(name = "anomaly_score", nullable = false)
    private Double anomalyScore;

    @Column(columnDefinition = "TEXT")
    private String message;

    @Column(name = "channels_notified", length = 100)
    private String channelsNotified;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
