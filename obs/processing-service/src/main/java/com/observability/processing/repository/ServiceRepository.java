package com.observability.processing.repository;

import com.observability.processing.entity.ServiceRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ServiceRepository extends JpaRepository<ServiceRecord, String> {
    Optional<ServiceRecord> findByName(String name);
}
