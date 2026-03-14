package com.observability.alert.repository;

import com.observability.alert.entity.AlertRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface AlertRepository extends JpaRepository<AlertRecord, String> {
    List<AlertRecord> findByServiceIdAndCreatedAtAfterOrderByCreatedAtDesc(
            String serviceId, Instant after);
    long countByCreatedAtAfter(Instant after);
}
