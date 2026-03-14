package com.observability.collector.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

import java.util.HashMap;
import java.util.Map;

@Configuration
public class CollectorConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    /**
     * Kafka producer config optimized for high-throughput metric ingestion.
     *
     * acks=all              → wait for ISR replication, no data loss
     * enable.idempotence    → exactly-once delivery per partition
     * linger.ms=5           → accumulate 5ms of messages → bigger batches
     * batch.size=65536      → 64 KB batch before flush
     * compression.type=snappy → ~60% size reduction at low CPU cost
     */
    @Bean
    public ProducerFactory<String, String> producerFactory() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,              bootstrapServers);
        cfg.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,           StringSerializer.class);
        cfg.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,         StringSerializer.class);
        cfg.put(ProducerConfig.ACKS_CONFIG,                           "all");
        cfg.put(ProducerConfig.RETRIES_CONFIG,                        5);
        cfg.put(ProducerConfig.RETRY_BACKOFF_MS_CONFIG,               200);
        cfg.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,             true);
        cfg.put(ProducerConfig.LINGER_MS_CONFIG,                      5);
        cfg.put(ProducerConfig.BATCH_SIZE_CONFIG,                     65536);
        cfg.put(ProducerConfig.COMPRESSION_TYPE_CONFIG,               "snappy");
        cfg.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5);
        return new DefaultKafkaProducerFactory<>(cfg);
    }

    @Bean
    public KafkaTemplate<String, String> kafkaTemplate() {
        return new KafkaTemplate<>(producerFactory());
    }

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }
}
