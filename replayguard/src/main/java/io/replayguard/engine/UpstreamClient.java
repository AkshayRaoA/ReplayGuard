package io.replayguard.engine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class UpstreamClient implements AutoCloseable {
    record Result(Integer status, String contentType, byte[] body, String failure, long durationMs) {}
    private final URI origin;
    private final HttpClient http;
    private final int limit;
    private final Duration timeout;
    private final String bearer;
    private final CapturePolicy capturePolicy;

    UpstreamClient(String upstream, int connectMs, int timeoutMs, int limit, String bearer, CapturePolicy capturePolicy) {
        origin = URI.create(upstream);
        if (!List.of("http", "https").contains(origin.getScheme()) || origin.getHost() == null
                || origin.getRawUserInfo() != null || origin.getRawQuery() != null
                || origin.getRawFragment() != null || !List.of("", "/").contains(origin.getRawPath())) {
            throw new IllegalArgumentException("rg.upstream must be a fixed HTTP(S) origin");
        }
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connectMs))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.timeout = Duration.ofMillis(timeoutMs);
        this.limit = limit;
        this.bearer = bearer;
        this.capturePolicy = java.util.Objects.requireNonNull(capturePolicy);
        if (!bearer.isEmpty() && !bearer.matches("[A-Za-z0-9._~+/-]+=*")) {
            throw new IllegalArgumentException("Invalid upstream test credential");
        }
    }

    Result send(String method, String path, String rawQuery, byte[] requestBody, boolean json) {
        if (!capturePolicy.allowed(method, path)) throw new IllegalArgumentException("Disallowed route");
        URI uri = URI.create(origin.getScheme() + "://" + origin.getRawAuthority() + path
                + (rawQuery == null ? "" : "?" + rawQuery));
        if (uri.getFragment() != null || !origin.getRawAuthority().equals(uri.getRawAuthority())
                || !path.equals(uri.getRawPath())) throw new IllegalArgumentException("Invalid destination");
        var builder = HttpRequest.newBuilder(uri).timeout(timeout).header("Accept", "application/json");
        if (json) builder.header("Content-Type", "application/json");
        if (!bearer.isEmpty()) builder.header("Authorization", "Bearer " + bearer);
        builder.method(method, requestBody.length == 0 ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(requestBody));

        long started = System.nanoTime();
        var pending = http.sendAsync(builder.build(), info -> new LimitedBody(limit));
        try {
            var response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return new Result(response.statusCode(), response.headers().firstValue("Content-Type").orElse(null),
                    response.body(), null, elapsed(started));
        } catch (TimeoutException e) {
            pending.cancel(true);
            return failed("UPSTREAM_TIMEOUT", started);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            return failed("UPSTREAM_INTERRUPTED", started);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            while (cause != null) {
                if (cause instanceof HttpTimeoutException) return failed("UPSTREAM_TIMEOUT", started);
                if (cause instanceof BodyTooLarge) return failed("UPSTREAM_BODY_LIMIT", started);
                cause = cause.getCause();
            }
            return failed("UPSTREAM_CONNECTION", started);
        }
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static Result failed(String reason, long started) {
        return new Result(null, null, new byte[0], reason, elapsed(started));
    }

    @Override
    public void close() {
        http.close();
    }

    private static final class BodyTooLarge extends IOException {}

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        LimitedBody(int limit) {
            this.limit = limit;
        }

        public CompletionStage<byte[]> getBody() {
            return result;
        }

        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                int count = buffer.remaining();
                if (count > limit - bytes.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new BodyTooLarge());
                    return;
                }
                byte[] chunk = new byte[count];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        public void onComplete() {
            result.complete(bytes.toByteArray());
        }
    }
}
