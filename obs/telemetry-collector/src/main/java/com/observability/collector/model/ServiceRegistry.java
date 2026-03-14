package com.observability.collector.model;

import com.observability.collector.proto.AlertEvent;
import com.observability.collector.proto.ServiceInfo;
import io.grpc.stub.StreamObserver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ServiceRegistry — thread-safe in-memory store for registered services
 * and alert subscribers.
 *
 * Services are auto-registered on first metric batch (touch) or explicit
 * RegisterService RPC. Health status is derived from last-seen timestamp.
 */
@Component
@Slf4j
public class ServiceRegistry {

    private final ConcurrentHashMap<String, ServiceEntry> services     = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<StreamObserver<AlertEvent>>> subscribers
                                                                        = new ConcurrentHashMap<>();

    // ── Registration ──────────────────────────────────────────
    public String register(ServiceInfo info) {
        String id = info.getServiceId().isBlank()
                ? UUID.randomUUID().toString()
                : info.getServiceId();
        services.put(id, new ServiceEntry(id, info.getServiceName(),
                info.getHost(), info.getEnvironment(), Instant.now()));
        log.info("Service registered: id={} name={}", id, info.getServiceName());
        return id;
    }

    /** Called on every incoming MetricBatch to keep last-seen fresh */
    public void touch(String serviceId, String name, String host) {
        services.compute(serviceId, (id, existing) -> {
            if (existing == null) {
                return new ServiceEntry(id, name, host, "production", Instant.now());
            }
            return new ServiceEntry(existing.id(), existing.name(), existing.host(),
                    existing.environment(), Instant.now());
        });
    }

    // ── Health query ──────────────────────────────────────────
    public Optional<ServiceHealth> getHealth(String serviceId) {
        ServiceEntry e = services.get(serviceId);
        if (e == null) return Optional.empty();
        long ms = Instant.now().toEpochMilli() - e.lastSeen().toEpochMilli();
        String status = ms > 120_000 ? "unknown" : ms > 30_000 ? "degraded" : "healthy";
        double score  = ms > 120_000 ? 0.0       : ms > 30_000 ? 0.5       : 1.0;
        return Optional.of(new ServiceHealth(e.name(), status, score, e.lastSeen().toEpochMilli()));
    }

    public Collection<ServiceEntry> getAll() {
        return Collections.unmodifiableCollection(services.values());
    }

    // ── Alert subscription ─────────────────────────────────────
    public void addAlertSubscriber(String serviceId, StreamObserver<AlertEvent> obs) {
        subscribers.computeIfAbsent(serviceId,
                k -> Collections.synchronizedList(new ArrayList<>())).add(obs);
    }

    /** Push an alert to all matching subscribers (specific + wildcard "" = all) */
    public void broadcastAlert(AlertEvent event) {
        pushTo(event.getServiceId(), event);
        pushTo("", event); // wildcard
    }

    private void pushTo(String key, AlertEvent event) {
        List<StreamObserver<AlertEvent>> list = subscribers.get(key);
        if (list == null) return;
        list.removeIf(obs -> {
            try { obs.onNext(event); return false; }
            catch (Exception e) { return true; } // client disconnected → remove
        });
    }

    // ── Records ───────────────────────────────────────────────
    public record ServiceEntry(String id, String name, String host,
                                String environment, Instant lastSeen) {}

    public record ServiceHealth(String name, String status,
                                 double score, long lastSeenMs) {}
}
