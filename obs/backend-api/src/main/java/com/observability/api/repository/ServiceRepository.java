package com.observability.api.repository;

import com.observability.api.entity.ServiceRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ServiceRepository extends JpaRepository<ServiceRecord, String> {
    List<ServiceRecord> findAllByOrderByLastSeenDesc();
}
