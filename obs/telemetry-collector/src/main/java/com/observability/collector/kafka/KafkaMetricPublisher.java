package com.observability.collector.kafka;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * KafkaMetricPublisher — thin wrapper around KafkaTemplate.
 *
 * service_id is used as the Kafka message KEY so all metrics from the
 * same service always land on the same partition → ordered processing.
 *
 * send() is async (non-blocking). A whenComplete callback handles errors.
 */
@Component
@Slf4j
public class KafkaMetricPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;

    @Value("${kafka.topic.metrics:telemetry.metrics}")
    private String topic;

    private final AtomicLong sent   = new AtomicLong(0);
    private final AtomicLong errors = new AtomicLong(0);

    public KafkaMetricPublisher(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publish(String serviceId, String json) {
        kafkaTemplate.send(topic, serviceId, json)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        errors.incrementAndGet();
                        log.error("Kafka publish failed key={}: {}", serviceId, ex.getMessage());
                    } else {
                        sent.incrementAndGet();
                        log.trace("Published topic={} partition={} offset={}",
                                result.getRecordMetadata().topic(),
                                result.getRecordMetadata().partition(),
                                result.getRecordMetadata().offset());
                    }
                });
    }

    public long getSent()   { return sent.get(); }
    public long getErrors() { return errors.get(); }
}
