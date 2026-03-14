package com.observability.processing.repository;

import com.observability.processing.entity.MetricRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface MetricRepository extends JpaRepository<MetricRecord, Long> {

    List<MetricRecord> findByServiceIdAndTimestampBetweenOrderByTimestampDesc(
            String serviceId, Instant from, Instant to);

    List<MetricRecord> findTop60ByServiceIdAndMetricNameOrderByTimestampDesc(
            String serviceId, String metricName);

    @Query(value = """
        SELECT metric_name,
               AVG(value)   AS mean_val,
               MIN(value)   AS min_val,
               MAX(value)   AS max_val,
               COUNT(*)     AS sample_count
        FROM metrics
        WHERE service_id = :sid
          AND metric_name = :metric
          AND timestamp   >= NOW() - MAKE_INTERVAL(hours => :hours)
        GROUP BY metric_name
        """, nativeQuery = true)
    List<Object[]> getSummary(@Param("sid") String serviceId,
                              @Param("metric") String metricName,
                              @Param("hours") int hours);
}
