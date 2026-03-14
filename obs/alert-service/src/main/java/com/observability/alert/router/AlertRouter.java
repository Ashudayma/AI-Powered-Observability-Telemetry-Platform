package com.observability.alert.router;

import com.observability.alert.dedup.AlertDeduplicator;
import com.observability.alert.entity.AlertRecord;
import com.observability.alert.notifier.EmailAlerter;
import com.observability.alert.notifier.SlackAlerter;
import com.observability.alert.repository.AlertRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * AlertRouter — the decision engine for each incoming anomaly event.
 *
 * Pipeline:
 *  1. Severity threshold check  — drop if below configured minimum
 *  2. Deduplication             — suppress if sent recently (Redis TTL)
 *  3. Format human-readable message
 *  4. Persist to DB             — audit trail of all alerts
 *  5. Send to Slack + Email in parallel (both async within this async method)
 *
 * @Async means this runs in a dedicated thread pool, not the Kafka consumer thread.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AlertRouter {

    private final SlackAlerter     slack;
    private final EmailAlerter     email;
    private final AlertDeduplicator dedup;
    private final AlertRepository  alertRepo;

    @Value("${alerts.min-severity:medium}")
    private String minSeverity;

    private static final List<String> SEVERITY_ORDER =
            List.of("low", "medium", "high", "critical");

    private static final Map<String, String> EMOJI = Map.of(
            "critical", "🔴", "high", "🟠", "medium", "🟡", "low", "🟢"
    );

    @Async
    public void route(String serviceId, String serviceName,
                      String detectedAt, Map<String, Object> anomaly) {
        String metric      = str(anomaly, "metric_name", "unknown");
        String severity    = str(anomaly, "severity",    "low");
        double score       = dbl(anomaly, "anomaly_score");
        double actual      = dbl(anomaly, "actual_value");
        double expected    = dbl(anomaly, "expected_value");
        String description = str(anomaly, "description",  "");
        String rootCause   = str(anomaly, "root_cause",   "");

        // 1. Severity filter
        if (!meetsThreshold(severity)) {
            log.debug("Dropping alert: severity={} below min={}", severity, minSeverity);
            return;
        }

        // 2. Deduplication
        if (dedup.isDuplicate(serviceId, metric)) {
            log.debug("Duplicate suppressed: service={} metric={}", serviceName, metric);
            return;
        }

        String emo = EMOJI.getOrDefault(severity, "⚪");
        log.warn("{} ALERT [{}] service={} metric={} score={:.3f}",
                emo, severity.toUpperCase(), serviceName, metric, score);

        // 3. Format message
        String msg = formatMessage(emo, serviceName, metric, severity,
                score, actual, expected, description, rootCause, detectedAt);

        // 4. Persist to DB
        alertRepo.save(AlertRecord.builder()
                .serviceId(serviceId).serviceName(serviceName)
                .metricName(metric).severity(severity)
                .anomalyScore(score).message(msg)
                .channelsNotified(buildChannelList(severity))
                .build());

        // 5. Notify channels
        slack.send(msg, severity);
        if (List.of("high", "critical").contains(severity)) {
            email.send(String.format("%s [%s] %s — %s anomaly", emo, severity.toUpperCase(), serviceName, metric), msg);
        }
    }

    // ── Helpers ───────────────────────────────────────────────
    private boolean meetsThreshold(String severity) {
        int si = SEVERITY_ORDER.indexOf(severity);
        int ti = SEVERITY_ORDER.indexOf(minSeverity);
        return si >= 0 && ti >= 0 && si >= ti;
    }

    private String buildChannelList(String severity) {
        return List.of("high", "critical").contains(severity) ? "slack,email" : "slack";
    }

    private String formatMessage(String emo, String service, String metric, String severity,
                                  double score, double actual, double expected,
                                  String desc, String rca, String ts) {
        StringBuilder sb = new StringBuilder();
        sb.append(emo).append(" *ANOMALY DETECTED* — ").append(severity.toUpperCase()).append("\n\n");
        sb.append("*Service:*   ").append(service).append("\n");
        sb.append("*Metric:*    ").append(metric).append("\n");
        sb.append(String.format("*Score:*     %.3f%n", score));
        sb.append(String.format("*Value:*     %.2f  (expected ≈ %.2f)%n", actual, expected));
        sb.append("*Detected:*  ").append(ts).append("\n\n");
        sb.append("*Details:*\n").append(desc);
        if (rca != null && !rca.isBlank()) {
            sb.append("\n\n*Root Cause Analysis:*\n").append(rca);
        }
        return sb.toString();
    }

    private String str(Map<String, Object> m, String k, String def) {
        Object v = m.get(k);
        return v instanceof String s ? s : def;
    }

    private double dbl(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) { try { return Double.parseDouble(s); } catch (Exception ignored) {} }
        return 0.0;
    }
}
