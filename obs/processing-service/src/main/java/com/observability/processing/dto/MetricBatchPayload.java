package com.observability.processing.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * MetricBatchPayload — mirrors the JSON published by the Telemetry Collector.
 * @JsonIgnoreProperties(ignoreUnknown=true) is defensive: if the collector
 * adds new fields, this service won't crash.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class MetricBatchPayload {

    @JsonProperty("service_id")
    private String serviceId;

    @JsonProperty("service_name")
    private String serviceName;

    private String host;
    private String environment;

    @JsonProperty("timestamp_ms")
    private long timestampMs;

    private List<MetricEntry> metrics;

    @Data
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class MetricEntry {
        private String name;
        private double value;
        private String unit;
        private Map<String, String> labels;
    }
}
