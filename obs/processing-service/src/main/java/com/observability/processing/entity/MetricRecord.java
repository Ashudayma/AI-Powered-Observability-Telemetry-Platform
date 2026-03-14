package com.observability.processing.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * MetricRecord — one data point for one metric.
 *
 * Maps to the 'metrics' table which is partitioned by day in PostgreSQL.
 * Hibernate writes to the parent table; PostgreSQL routes to the correct partition.
 *
 * labels is stored as JSONB so we can have arbitrary key-value tags
 * (e.g. {"endpoint":"/api/v1/users"}) without needing a separate table.
 */
@Entity
@Table(name = "metrics", indexes = {
    @Index(name = "idx_metrics_svc_ts",  columnList = "service_id, timestamp DESC"),
    @Index(name = "idx_metrics_name_ts", columnList = "metric_name, timestamp DESC")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MetricRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "service_id", nullable = false, length = 36)
    private String serviceId;

    @Column(name = "metric_name", nullable = false, length = 100)
    private String metricName;

    @Column(nullable = false)
    private Double value;

    @Column(length = 20)
    private String unit;

    @Column(columnDefinition = "text")
    private String labels;   // stored as JSON string

    @Column(nullable = false)
    private Instant timestamp;
}
