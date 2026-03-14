package com.observability.api.service;

import com.observability.api.entity.ServiceRecord;
import com.observability.api.repository.ServiceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ServiceQueryService {

    private final ServiceRepository serviceRepo;
    private final AnomalyService    anomalyService;

    public List<Map<String, Object>> getAllServices() {
        return serviceRepo.findAllByOrderByLastSeenDesc()
                .stream().map(this::toMap).toList();
    }

    public Optional<Map<String, Object>> getById(String id) {
        return serviceRepo.findById(id).map(this::toMap);
    }

    private Map<String, Object> toMap(ServiceRecord s) {
        long msSince = Instant.now().toEpochMilli() - s.getLastSeen().toEpochMilli();
        String status = msSince > 120_000 ? "unknown" : msSince > 30_000 ? "degraded" : "healthy";
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id",          s.getId());
        m.put("name",        s.getName());
        m.put("host",        s.getHost());
        m.put("environment", s.getEnvironment());
        m.put("status",      status);
        m.put("last_seen",   s.getLastSeen().toString());
        return m;
    }

    public Map<String, Object> getPlatformStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total_services",   serviceRepo.count());
        stats.putAll(anomalyService.getStats());
        stats.put("timestamp",        Instant.now().toString());
        return stats;
    }
}
