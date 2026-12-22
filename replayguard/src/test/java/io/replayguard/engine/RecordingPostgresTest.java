package io.replayguard.engine;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "RG_STAGE3_TEST_DB", matches = "true")
class RecordingPostgresTest {
    private final JsonMapper json = JsonMapper.builder().build();

    private HttpRequest request(URI base, String method, String path, UUID session, String body) {
        var builder = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json");
        if (session != null) builder.header("X-Recording-Session", session.toString());
        builder.header("Authorization", "Bearer incoming-test-secret").header("Cookie", "sid=private-cookie");
        if (body != null) builder.header("Content-Type", "application/json");
        return builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private JsonNode parse(HttpResponse<String> response, int status) {
        assertEquals(status, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    @Test
    void recordsSanitizedTrafficOrdersConcurrentCallsAndClassifiesFailures() throws Exception {
        var calls = new AtomicInteger();
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = Executors.newCachedThreadPool();
        try {
            stub.setExecutor(executor);
            stub.createContext("/", exchange -> {
                try (exchange) {
                    calls.incrementAndGet();
                    String path = exchange.getRequestURI().getPath();
                    if (path.endsWith("/SLOW")) {
                        try { Thread.sleep(2500); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    }
                    String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String auth = exchange.getRequestHeaders().getFirst("Authorization");
                    String cookie = exchange.getRequestHeaders().getFirst("Cookie");
                    boolean privacy = auth == null && cookie == null;
                    String output = switch (path) {
                        case "/cart/price" -> request.contains("body-secret")
                                ? "{\"total\":900,\"nested\":[{\"api_key\":\"response-secret\"}],\"safe\":" + privacy + "}"
                                : "{\"total\":900,\"safe\":" + privacy + "}";
                        case "/products/LARGE" -> "{\"data\":\"" + "z".repeat(2048) + "\"}";
                        case "/products/BAD" -> "{not-json";
                        case "/products/MISSING" -> "{\"message\":\"missing\"}";
                        default -> "{\"stock\":10,\"safe\":" + privacy + "}";
                    };
                    byte[] bytes = output.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("Set-Cookie", "sid=response-cookie");
                    exchange.sendResponseHeaders(path.endsWith("/MISSING") ? 404 : 200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } catch (java.io.IOException ignored) {
                    // Client timeouts and size cancellation close the connection.
                }
            });
            stub.start();
            int stubPort = stub.getAddress().getPort();
            UUID session;
            try (var app = SpringApplication.run(ReplayGuardApplication.class, "--server.port=0",
                        "--rg.upstream=http://127.0.0.1:" + stubPort,
                        "--rg.max-request-bytes=256", "--rg.max-response-bytes=1024",
                        "--rg.request-timeout-ms=1500", "--rg.sensitive-fields=privateNote");
                 var client = HttpClient.newHttpClient()) {
                URI base = URI.create("http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port"));
                session = UUID.fromString(parse(client.send(request(base, "POST", "/recordings/sessions",
                        null, null), HttpResponse.BodyHandlers.ofString()), 201).get("id").stringValue());
                String sensitive = "{\"cartId\":1,\"token\":\"body-secret\",\"privateNote\":\"hidden-note\"}";
                var forwarded = client.send(request(base, "POST", "/proxy/cart/price?page=2&api_key=query-secret",
                        session, sensitive), HttpResponse.BodyHandlers.ofString());
                assertTrue(parse(forwarded, 200).get("safe").booleanValue());
                assertTrue(forwarded.headers().firstValue("X-Recording-Id").isPresent());
                assertTrue(forwarded.headers().firstValue("Set-Cookie").isEmpty());

                var one = client.sendAsync(request(base, "GET", "/proxy/products/BOOK", session, null),
                        HttpResponse.BodyHandlers.ofString());
                var two = client.sendAsync(request(base, "POST", "/proxy/cart/price", session, "{\"cartId\":1}"),
                        HttpResponse.BodyHandlers.ofString());
                CompletableFuture.allOf(one, two).join();
                parse(one.join(), 200);
                parse(two.join(), 200);
                parse(client.send(request(base, "POST", "/proxy/orders", session, "{\"cartId\":1}"),
                        HttpResponse.BodyHandlers.ofString()), 200);
                parse(client.send(request(base, "GET", "/proxy/products/MISSING", session, null),
                        HttpResponse.BodyHandlers.ofString()), 404);
                assertEquals(200, client.send(request(base, "GET", "/proxy/products/BAD", session, null),
                        HttpResponse.BodyHandlers.discarding()).statusCode());
                assertEquals(502, client.send(request(base, "GET", "/proxy/products/LARGE", session, null),
                        HttpResponse.BodyHandlers.discarding()).statusCode());
                assertEquals(504, client.send(request(base, "GET", "/proxy/products/SLOW", session, null),
                        HttpResponse.BodyHandlers.discarding()).statusCode());

                int before = calls.get();
                assertEquals(413, client.send(request(base, "POST", "/proxy/cart/price", session, "x".repeat(257)),
                        HttpResponse.BodyHandlers.discarding()).statusCode());
                assertEquals(400, client.send(request(base, "POST", "/proxy/cart/price", session, "{}{}"),
                        HttpResponse.BodyHandlers.discarding()).statusCode());
                assertEquals(403, client.send(request(base, "GET", "/proxy/metadata", session, null),
                        HttpResponse.BodyHandlers.discarding()).statusCode());
                assertEquals(404, client.send(request(base, "GET", "/proxy/products", UUID.randomUUID(), null),
                        HttpResponse.BodyHandlers.discarding()).statusCode());
                assertEquals(before, calls.get());

                var rows = app.getBean(RecordingStore.class).list(session, 0, 100);
                assertEquals(8, rows.size());
                var redacted = rows.getFirst();
                assertFalse(redacted.replayable());
                assertTrue(redacted.requestBody().contains("[REDACTED]"));
                assertTrue(redacted.responseBody().contains("[REDACTED]"));
                assertTrue(redacted.queryJson().contains("\"value\":\"2\""));
                String stored = rows.toString();
                for (String secret : new String[]{"body-secret", "query-secret", "response-secret",
                        "hidden-note", "incoming-test-secret", "private-cookie", "response-cookie"}) {
                    assertFalse(stored.contains(secret), secret);
                }
                assertEquals(3, rows.stream().filter(RecordingStore.Recording::replayable).count());
                assertTrue(rows.stream().anyMatch(r -> "INVALID_JSON_RESPONSE".equals(r.failure())));
                assertTrue(rows.stream().anyMatch(r -> "UPSTREAM_BODY_LIMIT".equals(r.failure())));
                assertTrue(rows.stream().anyMatch(r -> "UPSTREAM_TIMEOUT".equals(r.failure())));
                for (int i = 1; i < rows.size(); i++) assertTrue(rows.get(i).sequence() > rows.get(i - 1).sequence());
                assertEquals(2, app.getBean(RecordingStore.class).list(session, rows.get(5).sequence(), 2).size());
                assertEquals(8, parse(client.send(request(base, "GET", "/recordings/sessions/" + session,
                        null, null), HttpResponse.BodyHandlers.ofString()), 200).size());
                stub.stop(0);
                assertEquals(502, client.send(request(base, "GET", "/proxy/products", session, null),
                        HttpResponse.BodyHandlers.discarding()).statusCode());
            }
            try (var restarted = SpringApplication.run(ReplayGuardApplication.class, "--server.port=0")) {
                var rows = restarted.getBean(RecordingStore.class).list(session, 0, 100);
                assertEquals(9, rows.size());
                assertEquals("UPSTREAM_CONNECTION", rows.getLast().failure());
            }
        } finally {
            stub.stop(0);
            executor.shutdownNow();
        }
    }
}
