package com.example.demo.services;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.example.demo.model.EmergencyAlerts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PreDestroy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;

/**
 * Dispatches mobile push notifications via the Expo Push API
 * (https://exp.host/--/api/v2/push/send) to registered resident & staff devices
 * using existing expo_push_token values stored in Supabase.
 */
@Service
public class ExpoPushService {

    private static final String EXPO_PUSH_ENDPOINT = "https://exp.host/--/api/v2/push/send";
    private static final int MAX_BATCH_SIZE = 100;
    private static final int MAX_RETRIES = 3;
    private static final long INITIAL_BACKOFF_MS = 1000L;
    private static final long MAX_BACKOFF_MS = 15_000L;
    private static final int MAX_RETAINED_TICKETS = 2000;

    @Autowired(required = false)
    private EntityManagerFactory entityManagerFactory;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient;
    private final ScheduledExecutorService dispatchExecutor;
    private final long baseBackoffMs;

    /** Successful Expo push ticket IDs retained (ticketId -> token) for delivery-receipt checks. */
    private final ConcurrentHashMap<String, String> pendingReceiptTickets = new ConcurrentHashMap<>();
    /** Tokens reported as DeviceNotRegistered so they are skipped if encountered again. */
    private final Set<String> unregisteredTokens = ConcurrentHashMap.newKeySet();

    public ExpoPushService() {
        this(
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build(),
            Executors.newScheduledThreadPool(2, r -> {
                Thread t = new Thread(r, "expo-push-worker");
                t.setDaemon(true);
                return t;
            }),
            INITIAL_BACKOFF_MS
        );
    }

    ExpoPushService(HttpClient httpClient, ScheduledExecutorService dispatchExecutor, long baseBackoffMs) {
        this.httpClient = httpClient;
        this.dispatchExecutor = dispatchExecutor;
        this.baseBackoffMs = Math.max(0L, baseBackoffMs);
    }

    @PreDestroy
    void shutdownExecutor() {
        dispatchExecutor.shutdownNow();
    }

    /** Immutable alert snapshot captured on the request thread before async dispatch. */
    record AlertPushSnapshot(String title, String body, String channelId, Map<String, Object> data) {}

    /**
     * Snapshots the alert fields immediately and dispatches token lookup + Expo Push
     * delivery asynchronously on a background worker with its own persistence context.
     */
    public void sendEmergencyAlertPush(EmergencyAlerts alert) {
        if (alert == null) return;

        AlertPushSnapshot snapshot = buildSnapshot(alert);
        CompletableFuture.runAsync(() -> dispatchSnapshotInBackground(snapshot), dispatchExecutor);
    }

    AlertPushSnapshot buildSnapshot(EmergencyAlerts alert) {
        String typeStr = alert.getType() != null ? alert.getType().trim() : "";
        String priorityStr = alert.getPriority() != null ? alert.getPriority().trim() : "";
        boolean isEvac = typeStr.toLowerCase().contains("evac")
                || "EVACUATION".equalsIgnoreCase(priorityStr)
                || "LEVEL 4".equalsIgnoreCase(priorityStr)
                || "CRITICAL".equalsIgnoreCase(priorityStr);

        String prefix = isEvac ? "EVACUATION ALERT"
                : (!priorityStr.isEmpty() ? priorityStr.toUpperCase() + " ALERT" : "EMERGENCY ALERT");
        String title = prefix + ": " + (alert.getTitle() != null && !alert.getTitle().isBlank()
                ? alert.getTitle().trim() : "Barangay Advisory");
        String locPart = (alert.getLocation() != null && !alert.getLocation().isBlank())
                ? " (" + alert.getLocation().trim() + ")" : "";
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

        return new AlertPushSnapshot(title, body, "emergency-alerts", Collections.unmodifiableMap(data));
    }

    private void dispatchSnapshotInBackground(AlertPushSnapshot snapshot) {
        List<String> tokens = fetchAllRegisteredExpoTokensInOwnContext();
        if (tokens.isEmpty()) {
            return;
        }
        sendBatches(tokens, snapshot.title(), snapshot.body(), snapshot.channelId(), snapshot.data());
    }

    List<String> fetchAllRegisteredExpoTokensInOwnContext() {
        if (entityManagerFactory == null) {
            return List.of();
        }
        EntityManager em = entityManagerFactory.createEntityManager();
        try {
            Set<String> tokens = new LinkedHashSet<>();
            collectTokensFromTable(em, tokens,
                    "SELECT DISTINCT expo_push_token FROM residents WHERE expo_push_token IS NOT NULL AND TRIM(expo_push_token) <> ''");
            collectTokensFromTable(em, tokens,
                    "SELECT DISTINCT expo_push_token FROM admin_users WHERE expo_push_token IS NOT NULL AND TRIM(expo_push_token) <> '' AND LOWER(COALESCE(employee_acc_stats, '')) <> 'archived'");
            return new ArrayList<>(tokens);
        } finally {
            em.close();
        }
    }

    @SuppressWarnings("unchecked")
    private void collectTokensFromTable(EntityManager em, Set<String> dest, String sql) {
        try {
            List<Object> rows = em.createNativeQuery(sql).getResultList();
            for (Object row : rows) {
                if (row == null) continue;
                String token = row.toString().trim();
                if ((token.startsWith("ExponentPushToken[") || token.startsWith("ExpoPushToken["))
                        && !unregisteredTokens.contains(token)) {
                    dest.add(token);
                }
            }
        } catch (Exception e) {
            System.err.println("ExpoPushService token lookup skipped: " + e.getMessage());
        }
    }

    void sendBatches(List<String> tokens, String title, String body, String channelId, Map<String, Object> data) {
        for (int i = 0; i < tokens.size(); i += MAX_BATCH_SIZE) {
            List<String> slice = List.copyOf(tokens.subList(i, Math.min(i + MAX_BATCH_SIZE, tokens.size())));
            String json;
            try {
                json = buildBatchJson(slice, title, body, channelId, data);
            } catch (Exception e) {
                System.err.println("ExpoPushService failed to serialize batch: " + e.getMessage());
                continue;
            }
            sendSingleBatchWithRetry(slice, json, 0);
        }
    }

    private String buildBatchJson(List<String> slice, String title, String body, String channelId, Map<String, Object> data)
            throws Exception {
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
        return objectMapper.writeValueAsString(payload);
    }

    private void sendSingleBatchWithRetry(List<String> slice, String json, int attempt) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(EXPO_PUSH_ENDPOINT))
                    .timeout(Duration.ofSeconds(12))
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            int status = resp.statusCode();

            if (isRetryableStatus(status)) {
                if (attempt < MAX_RETRIES) {
                    long delayMs = computeBackoffMs(attempt, resp.headers().firstValue("Retry-After").orElse(null));
                    scheduleBatchRetry(slice, json, attempt + 1, delayMs, "HTTP " + status);
                } else {
                    System.err.println("ExpoPushService batch exhausted retries after HTTP " + status + ": " + resp.body());
                }
                return;
            }

            if (status >= 400) {
                System.err.println("ExpoPushService non-retryable HTTP " + status + ": " + resp.body());
                return;
            }

            processTicketResponse(slice, resp.body());
        } catch (IOException e) {
            if (attempt < MAX_RETRIES) {
                long delayMs = computeBackoffMs(attempt, null);
                scheduleBatchRetry(slice, json, attempt + 1, delayMs, e.getClass().getSimpleName());
            } else {
                System.err.println("ExpoPushService batch failed after retries: " + e.getMessage());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("ExpoPushService batch interrupted: " + e.getMessage());
        } catch (Exception e) {
            System.err.println("ExpoPushService batch send failed: " + e.getMessage());
        }
    }

    private boolean isRetryableStatus(int status) {
        return status == 429 || (status >= 500 && status <= 599);
    }

    private long computeBackoffMs(int attempt, String retryAfterHeader) {
        if (retryAfterHeader != null && !retryAfterHeader.isBlank()) {
            try {
                long seconds = Long.parseLong(retryAfterHeader.trim());
                if (seconds > 0) {
                    return Math.min(seconds * 1000L, MAX_BACKOFF_MS);
                }
            } catch (NumberFormatException ignored) {}
        }
        if (baseBackoffMs == 0L) return 0L;
        long exp = baseBackoffMs * (1L << Math.min(attempt, 4));
        return Math.min(exp, MAX_BACKOFF_MS);
    }

    private void scheduleBatchRetry(List<String> slice, String json, int nextAttempt, long delayMs, String reason) {
        System.err.println("ExpoPushService retrying failed batch (" + slice.size() + " token(s), attempt "
                + nextAttempt + "/" + MAX_RETRIES + " in " + delayMs + "ms) due to " + reason);
        dispatchExecutor.schedule(
                () -> sendSingleBatchWithRetry(slice, json, nextAttempt),
                delayMs,
                TimeUnit.MILLISECONDS
        );
    }

    private void processTicketResponse(List<String> slice, String responseBody) {
        if (responseBody == null || responseBody.isBlank()) return;
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode dataNode = root.path("data");
            if (!dataNode.isArray()) return;

            List<String> newlyUnregistered = new ArrayList<>();
            int count = Math.min(dataNode.size(), slice.size());
            for (int i = 0; i < count; i++) {
                JsonNode ticket = dataNode.get(i);
                String token = slice.get(i);
                String status = ticket.path("status").asText("");

                if ("ok".equalsIgnoreCase(status)) {
                    String ticketId = ticket.path("id").asText("");
                    if (!ticketId.isBlank()) {
                        retainReceiptTicket(ticketId, token);
                    }
                } else if ("error".equalsIgnoreCase(status)) {
                    String errorCode = ticket.path("details").path("error").asText("");
                    String errorMsg = ticket.path("message").asText("Unknown Expo push error");
                    System.err.println("ExpoPushService ticket error for token " + maskToken(token)
                            + " [" + errorCode + "]: " + errorMsg);
                    if ("DeviceNotRegistered".equalsIgnoreCase(errorCode)) {
                        unregisteredTokens.add(token);
                        newlyUnregistered.add(token);
                    }
                }
            }

            if (!newlyUnregistered.isEmpty()) {
                deactivateUnregisteredTokens(newlyUnregistered);
            }
        } catch (Exception e) {
            System.err.println("ExpoPushService could not parse ticket response: " + e.getMessage());
        }
    }

    private void retainReceiptTicket(String ticketId, String token) {
        if (pendingReceiptTickets.size() >= MAX_RETAINED_TICKETS) {
            String oldest = pendingReceiptTickets.keys().nextElement();
            if (oldest != null) {
                pendingReceiptTickets.remove(oldest);
            }
        }
        pendingReceiptTickets.put(ticketId, token);
    }

    void deactivateUnregisteredTokens(List<String> tokensToClear) {
        if (entityManagerFactory == null || tokensToClear == null || tokensToClear.isEmpty()) {
            return;
        }
        EntityManager em = entityManagerFactory.createEntityManager();
        EntityTransaction tx = em.getTransaction();
        try {
            tx.begin();
            for (String token : tokensToClear) {
                em.createNativeQuery("UPDATE residents SET expo_push_token = NULL WHERE expo_push_token = :token")
                        .setParameter("token", token)
                        .executeUpdate();
                em.createNativeQuery("UPDATE admin_users SET expo_push_token = NULL WHERE expo_push_token = :token")
                        .setParameter("token", token)
                        .executeUpdate();
            }
            tx.commit();
        } catch (Exception e) {
            if (tx.isActive()) tx.rollback();
            System.err.println("ExpoPushService failed to clear unregistered tokens: " + e.getMessage());
        } finally {
            em.close();
        }
    }

    public Map<String, String> getPendingReceiptTickets() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(pendingReceiptTickets));
    }

    public Set<String> getUnregisteredTokens() {
        return Collections.unmodifiableSet(unregisteredTokens);
    }

    private String maskToken(String token) {
        if (token == null || token.length() <= 16) return "***";
        return token.substring(0, 12) + "..." + token.substring(token.length() - 4);
    }
}
