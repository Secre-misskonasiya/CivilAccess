package com.example.demo.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.example.demo.model.EmergencyAlerts;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.Query;

class ExpoPushServiceTests {

    private ScheduledExecutorService executor;

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private void injectEmf(ExpoPushService svc, EntityManagerFactory emf) throws Exception {
        Field f = ExpoPushService.class.getDeclaredField("entityManagerFactory");
        f.setAccessible(true);
        f.set(svc, emf);
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> mockHttpResponse(int statusCode, String body) {
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(statusCode);
        when(resp.body()).thenReturn(body);
        when(resp.headers()).thenReturn(HttpHeaders.of(Map.of(), (a, b) -> true));
        return resp;
    }

    @Test
    @SuppressWarnings("unchecked")
    void tokenLookupRunsAsynchronouslyWithOwnEntityManagerAndPreservesAlertSnapshot() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        executor = Executors.newScheduledThreadPool(2);
        ExpoPushService service = new ExpoPushService(httpClient, executor, 10L);

        EntityManagerFactory emf = mock(EntityManagerFactory.class);
        EntityManager em = mock(EntityManager.class);
        Query q = mock(Query.class);
        CountDownLatch dbQueried = new CountDownLatch(1);
        CountDownLatch httpSent = new CountDownLatch(1);
        String callerThreadName = Thread.currentThread().getName();
        List<String> workerThreadNames = new ArrayList<>();

        when(emf.createEntityManager()).thenAnswer(inv -> {
            workerThreadNames.add(Thread.currentThread().getName());
            dbQueried.countDown();
            return em;
        });
        when(em.createNativeQuery(anyString())).thenReturn(q);
        when(q.getResultList()).thenReturn(List.of("ExponentPushToken[abc1234567890123]"));

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            httpSent.countDown();
            return mockHttpResponse(200, "{\"data\":[{\"status\":\"ok\",\"id\":\"ticket-snap-1\"}]}");
        });

        injectEmf(service, emf);

        EmergencyAlerts alert = new EmergencyAlerts();
        alert.setId(UUID.randomUUID());
        alert.setTitle("Flood Evacuation");
        alert.setType("Evacuation");
        alert.setPriority("EVACUATION");
        alert.setLocation("Zone 3");
        alert.setMessage("Proceed to Barangay Hall immediately.");

        service.sendEmergencyAlertPush(alert);
        // Mutate alert immediately after call to ensure snapshot was captured synchronously
        alert.setTitle("Mutated Title");

        assertThat(dbQueried.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(httpSent.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(workerThreadNames).isNotEmpty();
        assertThat(workerThreadNames.get(0)).isNotEqualTo(callerThreadName);

        // Give response processing a moment to store the ticket
        Thread.sleep(100);
        assertThat(service.getPendingReceiptTickets()).containsEntry("ticket-snap-1", "ExponentPushToken[abc1234567890123]");
        verify(em, atLeastOnce()).close();
    }

    @Test
    @SuppressWarnings("unchecked")
    void retriesOnlyFailedBatchOn429And5xxWithoutRetryingSucceededBatch() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        executor = Executors.newScheduledThreadPool(2);
        ExpoPushService service = new ExpoPushService(httpClient, executor, 15L);

        // 101 tokens -> Batch 1 (100 tokens) + Batch 2 (1 token)
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            tokens.add("ExponentPushToken[token-" + i + "-abcdef]");
        }

        AtomicInteger callCount = new AtomicInteger(0);
        CountDownLatch batch2FinalSuccess = new CountDownLatch(1);

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            int n = callCount.incrementAndGet();
            if (n == 1) {
                // Batch 1 succeeds immediately
                return mockHttpResponse(200, "{\"data\":[{\"status\":\"ok\",\"id\":\"t-b1\"}]}");
            }
            if (n == 2) {
                // Batch 2 attempt 0 -> HTTP 429
                return mockHttpResponse(429, "{\"errors\":[{\"code\":\"RATE_LIMIT\"}]}");
            }
            if (n == 3) {
                // Batch 2 attempt 1 -> HTTP 503
                return mockHttpResponse(503, "Service Unavailable");
            }
            // Batch 2 attempt 2 -> HTTP 200
            batch2FinalSuccess.countDown();
            return mockHttpResponse(200, "{\"data\":[{\"status\":\"ok\",\"id\":\"t-b2\"}]}");
        });

        service.sendBatches(tokens, "Alert", "Body", "emergency-alerts", Map.of("type", "emergency"));

        assertThat(batch2FinalSuccess.await(5, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(100);
        // 1 call for Batch 1 + 3 calls for Batch 2 (initial + 2 retries) = 4 total; Batch 1 was never retried
        verify(httpClient, times(4)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        assertThat(service.getPendingReceiptTickets()).containsKey("t-b1").containsKey("t-b2");
    }

    @Test
    @SuppressWarnings("unchecked")
    void parsesHttp200TicketsRetainsIdsAndDeactivatesDeviceNotRegisteredTokens() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        executor = Executors.newScheduledThreadPool(2);
        ExpoPushService service = new ExpoPushService(httpClient, executor, 10L);

        EntityManagerFactory emf = mock(EntityManagerFactory.class);
        EntityManager em = mock(EntityManager.class);
        EntityTransaction tx = mock(EntityTransaction.class);
        Query updateQuery = mock(Query.class);

        when(emf.createEntityManager()).thenReturn(em);
        when(em.getTransaction()).thenReturn(tx);
        when(em.createNativeQuery(anyString())).thenReturn(updateQuery);
        when(updateQuery.setParameter(eq("token"), any())).thenReturn(updateQuery);
        when(updateQuery.executeUpdate()).thenReturn(1);

        injectEmf(service, emf);

        String goodToken = "ExponentPushToken[good-token-123456]";
        String deadToken = "ExponentPushToken[dead-token-999999]";
        String responseJson = """
                {
                  "data": [
                    { "status": "ok", "id": "receipt-ok-001" },
                    { "status": "error", "message": "Not registered", "details": { "error": "DeviceNotRegistered" } }
                  ]
                }
                """;
        HttpResponse<String> mockedResp = mockHttpResponse(200, responseJson);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockedResp);

        service.sendBatches(List.of(goodToken, deadToken), "Alert", "Body", "emergency-alerts", Map.of());

        assertThat(service.getPendingReceiptTickets()).containsEntry("receipt-ok-001", goodToken);
        assertThat(service.getUnregisteredTokens()).contains(deadToken);
        verify(updateQuery, times(2)).setParameter("token", deadToken);
        verify(tx, times(1)).commit();
        verify(em, atLeastOnce()).close();
    }
}
