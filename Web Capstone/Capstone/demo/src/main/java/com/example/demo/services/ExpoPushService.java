package com.example.demo.services;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.springframework.stereotype.Service;

import com.example.demo.model.EmergencyAlerts;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Dispatches mobile push notifications via the Expo Push API
 * (https://exp.host/--/api/v2/push/send) to registered resident & staff devices
 * using existing expo_push_token values stored in Supabase.
 */
@Service
public class ExpoPushService {

    private static final String EXPO_PUSH_ENDPOINT = "https://exp.host/--/api/v2/push/send";
    private static final int MAX_BATCH_SIZE = 100;

    @PersistenceContext
    private EntityManager entityManager;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();

    /**
     * Collects all valid Expo push tokens across residents and active admin_users
     * and dispatches the alert asynchronously so web alert publishing is never blocked.
     */
    public void sendEmergencyAlertPush(EmergencyAlerts alert) {
        if (alert == null) return;

        List<String> tokens = fetchAllRegisteredExpoTokens();
        if (tokens.isEmpty()) {
            return;
        }

        String typeStr = alert.getType() != null ? alert.getType().trim() : "";
        String priorityStr = alert.getPriority() != null ? alert.getPriority().trim() : "";
        boolean isEvac = typeStr.toLowerCase().contains("evac")
                || "EVACUATION".equalsIgnoreCase(priorityStr)
                || "LEVEL 4".equalsIgnoreCase(priorityStr)
                || "CRITICAL".equalsIgnoreCase(priorityStr);

        String prefix = isEvac ? "EVACUATION ALERT" : (!priorityStr.isEmpty() ? priorityStr.toUpperCase() + " ALERT" : "EMERGENCY ALERT");
        String title = prefix + ": " + (alert.getTitle() != null && !alert.getTitle().isBlank() ? alert.getTitle().trim() : "Barangay Advisory");
        String locPart = (alert.getLocation() != null && !alert.getLocation().isBlank()) ? " (" + alert.getLocation().trim() + ")" : "";
        String body = (alert.getMessage() != null && !alert.getMessage().isBlank()
                ? alert.getMessage().trim()
                : "Open CivilAccess to view emergency instructions and evacuation map.") + locPart;
        if (body.length() > 240) {
            body = body.substring(0, 237) + "...";
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", isEvac ? "evacuation" : "emergency");
        data.put("alertId", alert.getId() != null ? alert.getId().toString() : "");
        data.put("priority", priorityStr);
        data.put("location", alert.getLocation() != null ? alert.getLocation() : "");

        final String finalTitle = title;
        final String finalBody = body;

        CompletableFuture.runAsync(() -> sendBatches(tokens, finalTitle, finalBody, "emergency-alerts", data));
    }

    private List<String> fetchAllRegisteredExpoTokens() {
        Set<String> tokens = new LinkedHashSet<>();
        collectTokensFromTable(tokens, "SELECT DISTINCT expo_push_token FROM residents WHERE expo_push_token IS NOT NULL AND TRIM(expo_push_token) <> ''");
        collectTokensFromTable(tokens, "SELECT DISTINCT expo_push_token FROM admin_users WHERE expo_push_token IS NOT NULL AND TRIM(expo_push_token) <> '' AND LOWER(COALESCE(employee_acc_stats, '')) <> 'archived'");
        return new ArrayList<>(tokens);
    }

    @SuppressWarnings("unchecked")
    private void collectTokensFromTable(Set<String> dest, String sql) {
        try {
            List<Object> rows = entityManager.createNativeQuery(sql).getResultList();
            for (Object row : rows) {
                if (row == null) continue;
                String token = row.toString().trim();
                if (token.startsWith("ExponentPushToken[") || token.startsWith("ExpoPushToken[")) {
                    dest.add(token);
                }
            }
        } catch (Exception e) {
            System.err.println("ExpoPushService token lookup skipped: " + e.getMessage());
        }
    }

    private void sendBatches(List<String> tokens, String title, String body, String channelId, Map<String, Object> data) {
        for (int i = 0; i < tokens.size(); i += MAX_BATCH_SIZE) {
            List<String> slice = tokens.subList(i, Math.min(i + MAX_BATCH_SIZE, tokens.size()));
            List<Map<String, Object>> payload = new ArrayList<>(slice.size());
            for (String token : slice) {
                Map<String, Object> msg = new LinkedHashMap<>();
                msg.put("to", token);
                msg.put("sound", "default");
                msg.put("priority", "high");
                msg.put("channelId", channelId);
                msg.put("title", title);
                msg.put("body", body);
                msg.put("data", data);
                payload.add(msg);
            }
            try {
                String json = objectMapper.writeValueAsString(payload);
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(EXPO_PUSH_ENDPOINT))
                        .timeout(Duration.ofSeconds(12))
                        .header("Accept", "application/json")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json))
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() >= 400) {
                    System.err.println("ExpoPushService HTTP " + resp.statusCode() + ": " + resp.body());
                }
            } catch (Exception e) {
                System.err.println("ExpoPushService batch send failed: " + e.getMessage());
            }
        }
    }
}
