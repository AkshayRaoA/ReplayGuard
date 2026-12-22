package io.replayguard.shop;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfEnvironmentVariable(named = "RG_STAGE2_TEST_DB", matches = "true")
class ShopPostgresTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private HttpClient client;
    private URI base;

    private HttpRequest request(String method, String path, String payload) {
        var body = payload == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(payload);
        return HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json").method(method, body).build();
    }

    private JsonNode send(String method, String path, String payload, int status) throws Exception {
        var response = client.send(request(method, path, payload), HttpResponse.BodyHandlers.ofString());
        return check(response, status);
    }

    private JsonNode check(HttpResponse<String> response, int status) throws Exception {
        assertEquals(status, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private int stock(String sku) throws Exception {
        return send("GET", "/products/" + sku, null, 200).get("stock").intValue();
    }

    @Test
    void seededQuotesInventoryAndCheckoutAreConsistent() throws Exception {
        try (var app = SpringApplication.run(ShopApplication.class, "--server.address=127.0.0.1", "--server.port=0");
             var http = HttpClient.newHttpClient()) {
            client = http;
            base = URI.create("http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port"));
            String quote = "{\"cartId\":1,\"coupon\":\"SAVE10\"}";
            var before = send("POST", "/cart/price", quote, 200);
            assertEquals(0, new BigDecimal("900.00").compareTo(before.get("total").decimalValue()));
            assertEquals(before, send("POST", "/cart/price", quote, 200));
            assertEquals(10, stock("BOOK"));
            send("POST", "/cart/price", "{\"cartId\":1,\"coupon\":\"RETIRED\"}", 422);
            send("POST", "/cart/price", "{}", 400);
            send("PUT", "/carts/1/items/BOOK", "{\"quantity\":-1}", 400);
            send("GET", "/products/UNKNOWN", null, 404);
            assertEquals(3, send("GET", "/products", null, 200).size());

            long second = send("POST", "/carts", null, 201).get("id").longValue();
            String item = "/carts/" + second + "/items/";
            send("PUT", item + "BOOK", "{\"quantity\":1}", 200);
            send("PUT", item + "LAMP", "{\"quantity\":3}", 200);
            send("PUT", "/carts/1/items/LAMP", "{\"quantity\":1}", 200);

            // Concurrent retries for cart 1 must yield one order and one inventory decrement.
            HttpRequest checkout = request("POST", "/orders", quote);
            var first = client.sendAsync(checkout, HttpResponse.BodyHandlers.ofString());
            var secondTry = client.sendAsync(checkout, HttpResponse.BodyHandlers.ofString());
            CompletableFuture.allOf(first, secondTry).join();
            JsonNode order = check(first.join(), 200);
            assertEquals(order, check(secondTry.join(), 200));
            assertEquals(order, send("GET", "/orders/" + order.get("id").longValue(), null, 200));
            assertEquals(9, stock("BOOK"));
            assertEquals(2, stock("LAMP"));
            send("POST", "/orders", "{\"cartId\":1}", 409);
            send("PUT", "/carts/1/items/BOOK", "{\"quantity\":0}", 409);

            // BOOK is decremented first; insufficient LAMP inventory must roll it back.
            String terms = "{\"cartId\":" + second + "}";
            send("POST", "/orders", terms, 409);
            assertEquals(9, stock("BOOK"));
            send("PUT", item + "LAMP", "{\"quantity\":0}", 200);
            assertEquals(1, send("GET", "/carts/" + second, null, 200).get("items").size());
            var finalOrder = send("POST", "/orders", terms, 200);
            assertEquals(0, new BigDecimal("1000").compareTo(finalOrder.get("quote").get("total").decimalValue()));
            assertEquals(8, stock("BOOK"));
        }
    }
}
