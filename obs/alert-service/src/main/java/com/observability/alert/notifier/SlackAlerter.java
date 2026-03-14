package com.observability.alert.notifier;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.List;
import java.util.Map;

/**
 * SlackAlerter — sends formatted messages to a Slack Incoming Webhook.
 * Uses the 'attachments' API for colored side-bar (per severity).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class SlackAlerter {

    private final WebClient.Builder webClientBuilder;
    private final ObjectMapper      om;

    @Value("${slack.webhook-url:}")
    private String webhookUrl;

    @Value("${slack.channel:#alerts}")
    private String channel;

    private static final Map<String, String> COLORS = Map.of(
            "critical", "#FF0000",
            "high",     "#FF6600",
            "medium",   "#FFCC00",
            "low",      "#36A64F"
    );

    public void send(String text, String severity) {
        if (webhookUrl == null || webhookUrl.isBlank()) {
            log.debug("Slack webhook not configured, skipping");
            return;
        }
        try {
            Map<String, Object> payload = Map.of(
                    "channel",   channel,
                    "username",  "ObservabilityBot",
                    "icon_emoji", ":rotating_light:",
                    "attachments", List.of(Map.of(
                            "color",      COLORS.getOrDefault(severity, "#808080"),
                            "text",       text,
                            "mrkdwn_in",  List.of("text"),
                            "footer",     "AI Observability Platform"
                    ))
            );
            webClientBuilder.build()
                    .post().uri(webhookUrl)
                    .header("Content-Type", "application/json")
                    .bodyValue(om.writeValueAsString(payload))
                    .retrieve()
                    .bodyToMono(String.class)
                    .subscribe(
                        r   -> log.info("Slack alert sent [{}]", severity),
                        err -> log.error("Slack send failed: {}", err.getMessage())
                    );
        } catch (Exception e) {
            log.error("SlackAlerter error: {}", e.getMessage());
        }
    }
}
