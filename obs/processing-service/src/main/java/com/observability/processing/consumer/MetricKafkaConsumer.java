package com.observability.processing.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.processing.dto.MetricBatchPayload;
import com.observability.processing.processor.MetricProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * MetricKafkaConsumer — reads MetricBatch messages from Kafka.
 *
 * concurrency=3: 3 threads each assigned to different partitions → parallel processing.
 *
 * ack-mode=MANUAL_IMMEDIATE: we only commit the Kafka offset AFTER the batch
 * has been successfully persisted to DB and Redis. If processing throws an
 * exception, we don't acknowledge → Kafka re-delivers on next restart.
 * This guarantees at-least-once delivery (no data loss).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class MetricKafkaConsumer {

    private final MetricProcessor processor;
    private final ObjectMapper    om;

    private final AtomicLong processed = new AtomicLong(0);
    private final AtomicLong errors    = new AtomicLong(0);

    @KafkaListener(
        topics           = "${kafka.topic.metrics:telemetry.metrics}",
        groupId          = "${spring.kafka.consumer.group-id:processing-group}",
        concurrency      = "3",
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void consume(ConsumerRecord<String, String> record, Acknowledgment ack) {
        log.debug("Consumed: key={} partition={} offset={}",
                record.key(), record.partition(), record.offset());
        try {
            MetricBatchPayload batch = om.readValue(record.value(), MetricBatchPayload.class);
            processor.process(batch);
            processed.incrementAndGet();
            ack.acknowledge(); // commit offset only after success
        } catch (Exception e) {
            errors.incrementAndGet();
            log.error("Processing failed key={}: {}", record.key(), e.getMessage(), e);
            ack.nack(Duration.ofMillis(1000)); // retry after 1s
        }
    }
}
