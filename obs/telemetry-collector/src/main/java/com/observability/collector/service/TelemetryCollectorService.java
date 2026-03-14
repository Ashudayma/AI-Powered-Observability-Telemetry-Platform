package com.observability.collector.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.collector.kafka.KafkaMetricPublisher;
import com.observability.collector.model.ServiceRegistry;
import com.observability.collector.proto.*;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * TelemetryCollectorService — gRPC service implementation.
 *
 * @GrpcService  registers this bean with the embedded gRPC server.
 * Extends the generated base class from the .proto file.
 *
 * Four RPCs:
 *  1. streamMetrics  — bidirectional stream, hot path for all metrics
 *  2. registerService — one-shot on service startup
 *  3. getServiceHealth — query current health
 *  4. subscribeAlerts  — server-push for anomaly events
 */
@GrpcService
@Slf4j
@RequiredArgsConstructor
public class TelemetryCollectorService extends TelemetryServiceGrpc.TelemetryServiceImplBase {

    private final KafkaMetricPublisher kafkaPublisher;
    private final ServiceRegistry      serviceRegistry;
    private final ObjectMapper         objectMapper;

    // Thread-safe stats counters
    private final AtomicLong batchesReceived = new AtomicLong(0);
    private final AtomicLong metricsReceived = new AtomicLong(0);
    private final AtomicLong metricsDropped  = new AtomicLong(0);
    private final AtomicLong kafkaErrors     = new AtomicLong(0);
    private final AtomicLong activeStreams   = new AtomicLong(0);

    // ─────────────────────────────────────────────────────────
    //  1. StreamMetrics — bidirectional streaming
    //     Client sends MetricBatch objects continuously
    //     Server sends Ack after each batch
    // ─────────────────────────────────────────────────────────
    @Override
    public StreamObserver<MetricBatch> streamMetrics(StreamObserver<Ack> responseObserver) {
        activeStreams.incrementAndGet();
        log.info("New gRPC stream opened. Active streams: {}", activeStreams.get());

        return new StreamObserver<>() {

            @Override
            public void onNext(MetricBatch batch) {
                batchesReceived.incrementAndGet();
                metricsReceived.addAndGet(batch.getMetricsCount());

                // Validate minimal fields
                if (batch.getServiceId().isBlank() || batch.getMetricsCount() == 0) {
                    metricsDropped.addAndGet(batch.getMetricsCount());
                    responseObserver.onNext(buildAck(false, "validation failed: empty serviceId or no metrics", 0));
                    return;
                }

                // Update registry — keeps last-seen timestamp per service
                serviceRegistry.touch(batch.getServiceId(), batch.getServiceName(), batch.getHost());

                // Serialize and publish to Kafka
                try {
                    String json = objectMapper.writeValueAsString(batchToMap(batch));
                    kafkaPublisher.publish(batch.getServiceId(), json);
                    log.debug("Published {} metrics from {} to Kafka",
                            batch.getMetricsCount(), batch.getServiceName());
                    responseObserver.onNext(buildAck(true, "ok", batch.getMetricsCount()));

                } catch (Exception e) {
                    kafkaErrors.incrementAndGet();
                    log.error("Kafka publish failed for {}: {}", batch.getServiceName(), e.getMessage());
                    responseObserver.onNext(buildAck(false, "kafka error: " + e.getMessage(), 0));
                }
            }

            @Override
            public void onCompleted() {
                activeStreams.decrementAndGet();
                log.info("Stream closed cleanly. Active: {}", activeStreams.get());
                responseObserver.onCompleted();
            }

            @Override
            public void onError(Throwable t) {
                activeStreams.decrementAndGet();
                log.warn("Stream error (client disconnect?): {} | Active: {}", t.getMessage(), activeStreams.get());
            }
        };
    }

    // ─────────────────────────────────────────────────────────
    //  2. RegisterService — unary
    // ─────────────────────────────────────────────────────────
    @Override
    public void registerService(ServiceInfo request,
                                StreamObserver<RegistrationResponse> responseObserver) {
        log.info("RegisterService: name={} host={} env={}",
                request.getServiceName(), request.getHost(), request.getEnvironment());

        String assignedId = serviceRegistry.register(request);

        responseObserver.onNext(RegistrationResponse.newBuilder()
                .setSuccess(true)
                .setMessage("Service registered successfully")
                .setServiceId(assignedId)
                .build());
        responseObserver.onCompleted();
    }

    // ─────────────────────────────────────────────────────────
    //  3. GetServiceHealth — unary
    // ─────────────────────────────────────────────────────────
    @Override
    public void getServiceHealth(ServiceQuery request,
                                 StreamObserver<HealthResponse> responseObserver) {
        Optional<ServiceRegistry.ServiceHealth> health =
                serviceRegistry.getHealth(request.getServiceId());

        if (health.isEmpty()) {
            responseObserver.onError(Status.NOT_FOUND
                    .withDescription("Service not found: " + request.getServiceId())
                    .asRuntimeException());
            return;
        }

        ServiceRegistry.ServiceHealth h = health.get();
        responseObserver.onNext(HealthResponse.newBuilder()
                .setServiceId(request.getServiceId())
                .setServiceName(h.name())
                .setStatus(h.status())
                .setHealthScore(h.score())
                .setLastSeenMs(h.lastSeenMs())
                .build());
        responseObserver.onCompleted();
    }

    // ─────────────────────────────────────────────────────────
    //  4. SubscribeAlerts — server-streaming
    //     The stream stays open; alerts are pushed by broadcastAlert()
    // ─────────────────────────────────────────────────────────
    @Override
    public void subscribeAlerts(AlertSubscription request,
                                StreamObserver<AlertEvent> responseObserver) {
        log.info("Alert subscription: service={} minSeverity={}",
                request.getServiceId().isBlank() ? "ALL" : request.getServiceId(),
                request.getMinSeverity());
        serviceRegistry.addAlertSubscriber(request.getServiceId(), responseObserver);
    }

    // ─────────────────────────────────────────────────────────
    //  Periodic stats logging
    // ─────────────────────────────────────────────────────────
    @Scheduled(fixedRate = 30_000)
    public void logStats() {
        log.info("Collector stats — batches={} metrics={} dropped={} kafkaErrors={} streams={}",
                batchesReceived.get(), metricsReceived.get(),
                metricsDropped.get(), kafkaErrors.get(), activeStreams.get());
    }

    // ─────────────────────────────────────────────────────────
    //  Helpers
    // ─────────────────────────────────────────────────────────
    private Ack buildAck(boolean ok, String msg, int stored) {
        return Ack.newBuilder()
                .setSuccess(ok)
                .setMessage(msg)
                .setTimestampMs(Instant.now().toEpochMilli())
                .setMetricsStored(stored)
                .build();
    }

    /** Convert protobuf MetricBatch → plain Java Map for JSON serialization */
    private Map<String, Object> batchToMap(MetricBatch b) {
        List<Map<String, Object>> metrics = new ArrayList<>();
        b.getMetricsList().forEach(m -> metrics.add(new LinkedHashMap<>(Map.of(
                "name",   m.getMetricName(),
                "value",  m.getValue(),
                "unit",   m.getUnit(),
                "labels", m.getLabelsMap()
        ))));
        return new LinkedHashMap<>(Map.of(
                "service_id",   b.getServiceId(),
                "service_name", b.getServiceName(),
                "host",         b.getHost(),
                "environment",  b.getEnvironment().isBlank() ? "production" : b.getEnvironment(),
                "timestamp_ms", b.getTimestampMs() > 0 ? b.getTimestampMs() : Instant.now().toEpochMilli(),
                "metrics",      metrics
        ));
    }
}
