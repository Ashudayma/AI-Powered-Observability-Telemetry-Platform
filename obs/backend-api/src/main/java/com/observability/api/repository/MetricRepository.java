package com.observability.api.repository;

import com.observability.api.entity.MetricRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface MetricRepository extends JpaRepository<MetricRecord, Long> {

    List<MetricRecord> findByServiceIdAndTimestampBetweenOrderByTimestampDesc(
            String serviceId, Instant from, Instant to);

    List<MetricRecord> findByServiceIdAndMetricNameAndTimestampBetweenOrderByTimestampDesc(
            String serviceId, String metricName, Instant from, Instant to);

    List<MetricRecord> findTop1ByServiceIdAndMetricNameOrderByTimestampDesc(
            String serviceId, String metricName);
}
