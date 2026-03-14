package com.observability.api.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "metrics")
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class MetricRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "service_id",  nullable = false, length = 36)  private String  serviceId;
    @Column(name = "metric_name", nullable = false, length = 100) private String  metricName;
    @Column(nullable = false)                                       private Double  value;
    @Column(length = 20)                                            private String  unit;
    @Column(columnDefinition = "text")                              private String  labels;
    @Column(nullable = false)                                       private Instant timestamp;
}
