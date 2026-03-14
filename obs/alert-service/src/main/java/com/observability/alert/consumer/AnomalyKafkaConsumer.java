package com.observability.alert.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.alert.router.AlertRouter;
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
 * AnomalyKafkaConsumer — reads from anomalies.detected topic.
 *
 * The Python AI service publishes anomaly events here. This consumer
 * parses each event and dispatches to AlertRouter for delivery.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class AnomalyKafkaConsumer {

    private final AlertRouter  alertRouter;
    private final ObjectMapper om;

    @KafkaListener(
        topics           = "${kafka.topic.anomalies:anomalies.detected}",
        groupId          = "alert-service-group",
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void consume(ConsumerRecord<String, String> record, Acknowledgment ack) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = om.readValue(record.value(), Map.class);

            String serviceId   = (String) payload.getOrDefault("service_id",   "unknown");
            String serviceName = (String) payload.getOrDefault("service_name", "unknown");
            String detectedAt  = (String) payload.getOrDefault("detected_at",  "");

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> anomalies =
                    (List<Map<String, Object>>) payload.getOrDefault("anomalies", List.of());

            for (Map<String, Object> anomaly : anomalies) {
                alertRouter.route(serviceId, serviceName, detectedAt, anomaly);
            }

            ack.acknowledge();
        } catch (Exception e) {
            log.error("Failed to process anomaly event: {}", e.getMessage(), e);
            ack.nack(Duration.ofMillis(2000));
        }
    }
}
