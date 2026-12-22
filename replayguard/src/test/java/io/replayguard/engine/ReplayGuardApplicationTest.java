package io.replayguard.engine;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.Environment;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReplayGuardApplicationTest {
    @Test
    void servesHttpOnAnEphemeralLoopbackPort() throws Exception {
        try (var context = SpringApplication.run(ReplayGuardApplication.class,
                "--spring.flyway.enabled=false", "--server.address=127.0.0.1", "--server.port=0");
             var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            Environment environment = context.getEnvironment();
            int port = environment.getRequiredProperty("local.server.port", Integer.class);
            URI uri = URI.create("http://127.0.0.1:" + port + "/unmapped-stage-one-probe");
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            assertEquals(404, response.statusCode());
        }
    }
}
