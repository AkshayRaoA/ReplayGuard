package io.replayguard.engine;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "RG_STAGE4_TEST_DB", matches = "true")
class ReplayShopTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private HttpClient client;

    private HttpResponse<String> send(URI base, String method, String path, UUID session, String body) throws Exception {
        var builder = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(60));
        if (session != null) builder.header("X-Recording-Session", session.toString());
        if (body != null) builder.header("Content-Type", "application/json");
        return client.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode expect(URI base, String method, String path, UUID session, String body, int status) throws Exception {
        var response = send(base, method, path, session, body);
        assertEquals(status, response.statusCode(), response.body());
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }

    private void awaitShop(URI target) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(100).toNanos();
        while (System.nanoTime() < deadline) {
            try {
                if (send(target, "GET", "/products", null, null).statusCode() == 200) return;
            } catch (IOException ignored) {
                // The container is starting and may not yet be listening.
            }
            Thread.sleep(1000);
        }
        fail("Shop did not become ready: " + target.getHost());
    }

    private UUID session(URI engine) throws Exception {
        return UUID.fromString(expect(engine, "POST", "/recordings/sessions", null, null, 201)
                .get("id").stringValue());
    }

    private String start(UUID session, int parallelism) {
        return "{\"sessionId\":\"" + session + "\",\"parallelism\":" + parallelism + "}";
    }

    private void total(String expected, String body) {
        assertEquals(0, new BigDecimal(expected).compareTo(json.readTree(body).get("total").decimalValue()));
    }

    @Test
    void capturesRealShopAndReplaysSafelyAcrossIsolatedDatabases() throws Exception {
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
             var app = SpringApplication.run(ReplayGuardApplication.class, "--server.port=0")) {
            client = http;
            URI engine = URI.create("http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port"));
            URI baseline = URI.create(System.getenv("RG_BASELINE"));
            URI candidate = URI.create(System.getenv("RG_CANDIDATE"));
            awaitShop(baseline);
            awaitShop(candidate);
            assertEquals(expect(baseline, "GET", "/products", null, null, 200),
                    expect(candidate, "GET", "/products", null, null, 200));

            UUID session = session(engine);
            String quote = "{\"cartId\":1,\"coupon\":\"SAVE10\"}";
            expect(engine, "POST", "/replays", null, start(session, 1), 409);
            expect(engine, "GET", "/proxy/products?page=2&limit=3", session, null, 200);
            expect(engine, "POST", "/proxy/cart/price", session, quote, 200);
            expect(engine, "GET", "/proxy/carts/1", session, null, 200);
            expect(engine, "POST", "/proxy/cart/price", session, "{\"cartId\":1,\"coupon\":\"RETIRED\"}", 422);
            expect(engine, "GET", "/proxy/products/MISSING", session, null, 404);
            expect(engine, "POST", "/recordings/sessions/" + session + "/seal", null, null, 204);
            expect(engine, "GET", "/proxy/products", session, null, 409);

            var store = app.getBean(ReplayStore.class);
            var sequential = expect(engine, "POST", "/replays", null, start(session, 1), 201);
            UUID run = UUID.fromString(sequential.get("id").stringValue());
            assertEquals("COMPLETE", sequential.get("state").stringValue());
            assertEquals(5, sequential.get("successful").intValue());
            assertEquals(0, sequential.get("failed").intValue());
            var rows = store.list(run, 0, 100);
            assertEquals(5, rows.size());
            for (var row : rows) {
                assertEquals(row.baseline().status(), row.candidate().status());
                assertEquals(json.readTree(row.baseline().body()), json.readTree(row.candidate().body()));
            }
            assertEquals("/products", rows.getFirst().path());
            total("900.00", rows.get(1).baseline().body());
            assertEquals(422, rows.get(3).baseline().status());
            assertEquals(404, rows.get(4).candidate().status());
            assertEquals(2, expect(engine, "GET", "/replays/" + run + "/results?limit=2", null, null, 200).size());
            assertEquals(5, expect(engine, "GET", "/replays/" + run, null, null, 200).get("total").intValue());

            // Ignore incidental local startup timing for functional report assertions.
            String rules = "{\"latencyMinIncreaseMs\":60000}";
            var cleanReport = expect(engine, "POST", "/replays/" + run + "/report", null, rules, 200);
            assertTrue(cleanReport.get("passed").booleanValue());
            assertEquals(0, cleanReport.get("regressedRequests").longValue());
            assertEquals(5, cleanReport.get("baselineLatency").get("count").longValue());

            var concurrent = expect(engine, "POST", "/replays", null, start(session, 4), 201);
            var concurrentRows = store.list(UUID.fromString(concurrent.get("id").stringValue()), 0, 100);
            assertEquals(rows.stream().map(ReplayStore.Pair::recordingId).toList(),
                    concurrentRows.stream().map(ReplayStore.Pair::recordingId).toList());
            assertEquals(5, concurrent.get("successful").intValue());

            // Deliberately mutate only the candidate after the clean controls.
            expect(candidate, "PUT", "/carts/1/items/BOOK", null, "{\"quantity\":2}", 200);
            var changed = expect(engine, "POST", "/replays", null, start(session, 2), 201);
            var changedRows = store.list(UUID.fromString(changed.get("id").stringValue()), 0, 100);
            total("900", changedRows.get(1).baseline().body());
            total("1800", changedRows.get(1).candidate().body());
            UUID changedRun = UUID.fromString(changed.get("id").stringValue());
            var report = app.getBean(ReportService.class).generate(changedRun,
                    new ComparisonRules(null, null, null, 60000L, null, null, null));
            assertFalse(report.passed());
            assertEquals(2, report.regressedRequests());
            var difference = report.findings().stream().filter(f -> f.path().equals("/cart/price"))
                    .flatMap(f -> f.assessment().differences().stream()).filter(d -> d.path().equals("/total"))
                    .findFirst().orElseThrow();
            assertEquals(0, new BigDecimal("900").compareTo(new BigDecimal(difference.baseline().json())));
            assertEquals(0, new BigDecimal("1800").compareTo(new BigDecimal(difference.candidate().json())));
            var markdown = send(engine, "POST", "/replays/" + changedRun + "/report/markdown", null, rules);
            assertEquals(200, markdown.statusCode());
            assertTrue(markdown.headers().firstValue("Content-Type").orElse("").startsWith("text/markdown"));
            assertTrue(markdown.body().contains("Gate: FAIL"));
            assertTrue(markdown.body().contains("/total"));
            assertTrue(app.getBean(ReportService.class).generate(changedRun,
                    new ComparisonRules(null, null, null, 60000L, null, null, 2)).passed());


            UUID unsafe = session(engine);
            expect(engine, "POST", "/proxy/carts", unsafe, null, 201);
            expect(engine, "GET", "/proxy/products?token=masked-test-value", unsafe, null, 200);
            expect(engine, "POST", "/recordings/sessions/" + unsafe + "/seal", null, null, 204);
            var skipped = expect(engine, "POST", "/replays", null, start(unsafe, 2), 201);
            assertEquals(2, skipped.get("skipped").intValue());
            assertEquals(0, skipped.get("successful").intValue());
            assertFalse(expect(engine, "POST", "/replays/" + skipped.get("id").stringValue() + "/report",
                    null, rules, 200).get("passed").booleanValue());

            assertTrue(store.list(UUID.fromString(skipped.get("id").stringValue()), 0, 100)
                    .stream().allMatch(row -> row.baseline() == null && row.candidate() == null));
            assertEquals(10, expect(baseline, "GET", "/products/BOOK", null, null, 200).get("stock").intValue());
            assertEquals(10, expect(candidate, "GET", "/products/BOOK", null, null, 200).get("stock").intValue());
        }
    }
}
