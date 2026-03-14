package com.observability.api.repository;

import com.observability.api.entity.AnomalyRecord;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Repository
public interface AnomalyRepository extends JpaRepository<AnomalyRecord, String> {

    @Query("""
        SELECT a FROM AnomalyRecord a
        WHERE (:serviceId IS NULL OR a.serviceId = :serviceId)
          AND (:severity  IS NULL OR a.severity  = :severity)
          AND (:resolved  IS NULL OR a.resolved  = :resolved)
          AND a.detectedAt >= :since
        ORDER BY a.detectedAt DESC
        """)
    List<AnomalyRecord> findFiltered(
        @Param("serviceId") String serviceId,
        @Param("severity")  String severity,
        @Param("resolved")  Boolean resolved,
        @Param("since")     Instant since,
        Pageable pageable
    );

    @Modifying
    @Transactional
    @Query("UPDATE AnomalyRecord a SET a.resolved=true, a.resolvedAt=:ts WHERE a.id=:id")
    void resolve(@Param("id") String id, @Param("ts") Instant ts);

    long countByResolvedFalse();
    long countBySeverityAndResolvedFalse(String severity);
}
