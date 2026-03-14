package com.observability.api.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.api.service.AnomalyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * AnomalyKafkaListener — persists anomaly events from the AI service.
 *
 * The AI Python service publishes to anomalies.detected.
 * This listener persists them to the DB so the REST API and dashboard
 * can query them. It also feeds DashboardWebSocketHandler for live push.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class AnomalyKafkaListener {

    private final AnomalyService anomalyService;
    private final ObjectMapper   om;

    @KafkaListener(
        topics           = "${kafka.topic.anomalies:anomalies.detected}",
        groupId          = "backend-api-group",
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void onAnomaly(ConsumerRecord<String, String> record, Acknowledgment ack) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = om.readValue(record.value(), Map.class);

            String serviceId   = str(payload, "service_id");
            String serviceName = str(payload, "service_name");

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> anomalies =
                    (List<Map<String, Object>>) payload.getOrDefault("anomalies", List.of());

            for (Map<String, Object> a : anomalies) {
                anomalyService.save(
                    serviceId,
                    str(a, "metric_name"),
                    dbl(a, "anomaly_score"),
                    str(a, "severity"),
                    str(a, "model_used"),
                    dbl(a, "expected_value"),
                    dbl(a, "actual_value"),
                    str(a, "description"),
                    str(a, "root_cause")
                );
            }
            ack.acknowledge();
        } catch (Exception e) {
            log.error("AnomalyKafkaListener error: {}", e.getMessage());
            ack.nack(Duration.ofMillis(2000));
        }
    }

    private String str(Map<String, Object> m, String k) {
        Object v = m.get(k); return v != null ? v.toString() : "";
    }

    private double dbl(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) { try { return Double.parseDouble(s); } catch (Exception i) {} }
        return 0.0;
    }
}
