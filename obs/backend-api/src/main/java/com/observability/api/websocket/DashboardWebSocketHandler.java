package com.observability.api.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.api.service.AnomalyService;
import com.observability.api.service.MetricService;
import com.observability.api.service.ServiceQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DashboardWebSocketHandler — pushes live snapshots to the React dashboard.
 *
 * How it works:
 *  1. Browser connects to ws://localhost:8000/ws/dashboard
 *  2. afterConnectionEstablished() adds the session to a ConcurrentHashMap
 *  3. @Scheduled(fixedRate=1000) fires every second, builds a snapshot,
 *     serializes to JSON, and broadcasts to all open sessions
 *  4. Dead sessions (browser closed) are removed after each broadcast
 *
 * This is more efficient than the dashboard polling REST every second:
 * one server push replaces many client-initiated requests.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DashboardWebSocketHandler extends TextWebSocketHandler {

    private final ServiceQueryService serviceService;
    private final AnomalyService      anomalyService;
    private final MetricService       metricService;
    private final ObjectMapper        om;

    // Thread-safe set of all live connections
    private final ConcurrentHashMap<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.put(session.getId(), session);
        log.info("WS connected: {} | total: {}", session.getId(), sessions.size());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
        log.info("WS closed: {} | total: {}", session.getId(), sessions.size());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable ex) {
        sessions.remove(session.getId());
    }

    @Scheduled(fixedRate = 1000)
    public void broadcast() {
        if (sessions.isEmpty()) return;
        try {
            String json = om.writeValueAsString(buildSnapshot());
            TextMessage msg = new TextMessage(json);

            Set<String> dead = new HashSet<>();
            sessions.forEach((id, sess) -> {
                try {
                    if (sess.isOpen()) sess.sendMessage(msg);
                    else dead.add(id);
                } catch (Exception e) {
                    dead.add(id);
                }
            });
            dead.forEach(sessions::remove);
        } catch (Exception e) {
            log.error("Broadcast error: {}", e.getMessage());
        }
    }

    private Map<String, Object> buildSnapshot() {
        return Map.of(
            "type",             "snapshot",
            "timestamp",        Instant.now().toString(),
            "services",         serviceService.getAllServices(),
            "active_anomalies", anomalyService.listAnomalies(null, null, false, 24, 20, 0),
            "stats",            serviceService.getPlatformStats()
        );
    }

    public int getConnectedCount() { return sessions.size(); }
}
