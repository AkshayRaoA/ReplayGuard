package io.replayguard.engine;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@RestController
public class RecordingController {
    public record Session(UUID id) {}
    private final RecordingStore store;
    private final TrafficSanitizer sanitizer;
    private final UpstreamClient upstream;
    private final int maxRequestBytes;
    private final CapturePolicy capturePolicy;

    public RecordingController(RecordingStore store, @Value("${rg.upstream}") String origin,
            @Value("${rg.connect-timeout-ms}") int connectMs, @Value("${rg.request-timeout-ms}") int timeoutMs,
            @Value("${rg.max-request-bytes}") int maxRequestBytes, @Value("${rg.max-response-bytes}") int responseLimit,
            @Value("${rg.sensitive-fields}") String fields, @Value("${rg.upstream-bearer}") String bearer,
            @Value("${rg.read-only-routes:}") String readOnlyRoutes) {
        if (maxRequestBytes < 1 || maxRequestBytes > 10485760 || responseLimit < 1 || responseLimit > 10485760
                || connectMs < 1 || timeoutMs < 1) {
            throw new IllegalArgumentException("Invalid proxy limits");
        }
        this.store = store;
        this.maxRequestBytes = maxRequestBytes;
        sanitizer = new TrafficSanitizer(JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build(), fields);
        capturePolicy = new CapturePolicy(readOnlyRoutes);
        upstream = new UpstreamClient(origin, connectMs, timeoutMs, responseLimit, bearer, capturePolicy);
    }

    @PreDestroy
    void close() {
        upstream.close();
    }

    @PostMapping("/recordings/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public Session createSession() {
        return new Session(store.createSession());
    }

    @GetMapping("/recordings/sessions/{id}")
    public List<RecordingStore.Recording> recordings(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") long after, @RequestParam(defaultValue = "100") int limit) {
        if (after < 0 || limit < 1 || limit > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination");
        }
        return store.list(id, after, limit);
    }

    @PostMapping("/recordings/sessions/{id}/seal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void seal(@PathVariable UUID id) {
        store.seal(id);
    }

    @RequestMapping("/proxy/**")
    public ResponseEntity<byte[]> forward(@RequestHeader("X-Recording-Session") UUID session,
                                            HttpServletRequest request) throws IOException {
        String path = request.getRequestURI().substring("/proxy".length());
        String method = request.getMethod();
        if (!capturePolicy.allowed(method, path)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Route is not in the capture allowlist");
        }
        store.requireSession(session);
        byte[] body;
        if (request.getContentLengthLong() > maxRequestBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        try (InputStream input = request.getInputStream()) {
            body = input.readNBytes(maxRequestBytes + 1);
        }
        if (body.length > maxRequestBytes) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        if (body.length > 0 && !TrafficSanitizer.isJson(request.getContentType())) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Expected JSON");
        }
        if ("GET".equals(method) && body.length != 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String rawQuery = request.getQueryString();
        TrafficSanitizer.Sanitized input;
        TrafficSanitizer.Sanitized query;
        try {
            input = sanitizer.body(body);
            query = sanitizer.query(rawQuery);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid JSON or query");
        }

        long sequence = store.begin(session);
        UUID id = UUID.randomUUID();
        UpstreamClient.Result result;
        boolean completed = false;
        try {
            try {
                result = upstream.send(method, path, rawQuery, body, TrafficSanitizer.isJson(request.getContentType()));
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid destination");
            }
            String failure = result.failure();
            String responseBody = null;
            if (failure == null && result.body().length > 0) {
                if (!TrafficSanitizer.isJson(result.contentType())) {
                    failure = "NON_JSON_RESPONSE";
                } else {
                    try {
                        responseBody = sanitizer.body(result.body()).json();
                    } catch (RuntimeException e) {
                        failure = "INVALID_JSON_RESPONSE";
                    }
                }
            }
            boolean replayable = failure == null && !input.redacted() && !query.redacted()
                    && capturePolicy.safeToReplay(method, path);
            store.complete(new RecordingStore.Recording(id, session, sequence, method, path, query.json(),
                    sanitizer.headers(request.getContentType(), request.getHeader("Accept")), input.json(),
                    result.status(), sanitizer.headers(result.contentType(), null), responseBody,
                    result.durationMs(), failure, replayable));
            completed = true;
        } finally {
            if (!completed) store.abandon(session);
        }

        int status = result.status() == null
                ? ("UPSTREAM_TIMEOUT".equals(result.failure()) ? 504 : 502) : result.status();
        if (result.status() == null) {
            return ResponseEntity.status(status).header("X-Recording-Id", id.toString()).build();
        }
        return ResponseEntity.status(status).header("X-Recording-Id", id.toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(TrafficSanitizer.isJson(result.contentType()) ? MediaType.APPLICATION_JSON
                        : MediaType.APPLICATION_OCTET_STREAM)
                .body(result.body());
    }
}
