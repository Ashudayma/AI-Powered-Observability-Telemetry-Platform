package com.observability.alert.notifier;

import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * EmailAlerter — sends HTML-formatted alert emails via SMTP.
 * Uses Spring's JavaMailSender (configured via spring.mail.* in application.yml).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class EmailAlerter {

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String from;

    @Value("${alerts.email.recipients:}")
    private String recipientsConfig;

    public void send(String subject, String body) {
        if (from.isBlank() || recipientsConfig.isBlank()) {
            log.debug("Email not configured, skipping");
            return;
        }
        List<String> recipients = Arrays.stream(recipientsConfig.split(","))
                .map(String::trim).filter(s -> !s.isBlank()).toList();
        if (recipients.isEmpty()) return;

        try {
            MimeMessage mime   = mailSender.createMimeMessage();
            MimeMessageHelper h = new MimeMessageHelper(mime, true, "UTF-8");
            h.setFrom(from);
            h.setTo(recipients.toArray(String[]::new));
            h.setSubject(subject);
            h.setText(body, toHtml(body));
            mailSender.send(mime);
            log.info("Email alert sent to {} recipients: {}", recipients.size(), subject);
        } catch (Exception e) {
            log.error("Email send failed: {}", e.getMessage());
        }
    }

    private String toHtml(String plain) {
        String escaped = plain
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("*", "").replace("\n", "<br>");
        return """
            <!DOCTYPE html><html>
            <body style="font-family:monospace;background:#1a1a2e;color:#eee;padding:24px">
              <div style="max-width:640px;background:#16213e;border-radius:8px;
                          padding:24px;border-left:5px solid #e94560">
                <h2 style="color:#e94560;margin-top:0">&#128680; Anomaly Alert</h2>
                <pre style="font-size:13px;line-height:1.7;color:#a8dadc">%s</pre>
                <hr style="border-color:#0f3460;margin:16px 0">
                <p style="font-size:12px;color:#555">AI Observability Platform</p>
              </div>
            </body></html>""".formatted(escaped);
    }
}
