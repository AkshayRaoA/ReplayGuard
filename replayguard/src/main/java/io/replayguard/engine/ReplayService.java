package io.replayguard.engine;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ReplayService {
    private static final Logger LOG = LoggerFactory.getLogger(ReplayService.class);
    private final RecordingStore recordings;
    private final ReplayStore replays;
    private final UpstreamClient baseline;
    private final UpstreamClient candidate;
    private final String baselineId;
    private final String candidateId;
    private final int maxRequests;
    private final int maxRequestBytes;
    private final JsonMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private final TrafficSanitizer sanitizer;
    private final CapturePolicy capturePolicy;
    private final ReentrantLock runLock = new ReentrantLock();

    public ReplayService(RecordingStore recordings, ReplayStore replays,
            @Value("${rg.baseline}") String baselineOrigin, @Value("${rg.candidate}") String candidateOrigin,
            @Value("${rg.baseline-id}") String baselineId, @Value("${rg.candidate-id}") String candidateId,
            @Value("${rg.baseline-bearer}") String baselineBearer, @Value("${rg.candidate-bearer}") String candidateBearer,
            @Value("${rg.connect-timeout-ms}") int connectMs, @Value("${rg.request-timeout-ms}") int timeoutMs,
            @Value("${rg.max-response-bytes}") int responseLimit, @Value("${rg.max-request-bytes}") int maxRequestBytes,
            @Value("${rg.replay-max-requests}") int maxRequests, @Value("${rg.sensitive-fields}") String fields,
            @Value("${rg.read-only-routes:}") String readOnlyRoutes) {
        if (sameOrigin(baselineOrigin, candidateOrigin) || !validId(baselineId) || !validId(candidateId)
                || maxRequests < 1 || maxRequests > 100000 || maxRequestBytes < 1 || maxRequestBytes > 10485760
                || responseLimit < 1 || responseLimit > 10485760 || connectMs < 1 || timeoutMs < 1) {
            throw new IllegalArgumentException("Invalid replay configuration");
        }
        this.recordings = recordings;
        this.replays = replays;
        this.baselineId = baselineId;
        this.candidateId = candidateId;
        this.maxRequests = maxRequests;
        this.maxRequestBytes = maxRequestBytes;
        this.sanitizer = new TrafficSanitizer(json, fields);
        capturePolicy = new CapturePolicy(readOnlyRoutes);
        baseline = new UpstreamClient(baselineOrigin, connectMs, timeoutMs, responseLimit, baselineBearer, capturePolicy);
        candidate = new UpstreamClient(candidateOrigin, connectMs, timeoutMs, responseLimit, candidateBearer, capturePolicy);
    }

    private static boolean validId(String id) {
        return id.matches("[A-Za-z0-9._-]{1,128}");
    }

    private static boolean sameOrigin(String first, String second) {
        URI a = URI.create(first);
        URI b = URI.create(second);
        return a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b);
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equals(uri.getScheme()) ? 443 : 80;
    }

    @PreDestroy
    void close() {
        baseline.close();
        candidate.close();
    }

    public ReplayStore.Summary run(UUID session, int parallelism) {
        if (session == null || parallelism < 1 || parallelism > 16) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose parallelism between 1 and 16");
        }
        if (!runLock.tryLock()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Replay already running");
        try {
            recordings.requireSealed(session);
            long expected = recordings.count(session);
            if (expected > maxRequests) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Replay session exceeds configured limit");
            }
            UUID run = replays.create(session, baselineId, candidateId, parallelism);
            long started = System.nanoTime();
            try (var workers = Executors.newFixedThreadPool(parallelism)) {
                long after = 0;
                long processed = 0;
                // At most one bounded wave is loaded or in flight. Persist in capture order.
                while (processed < expected) {
                    var batch = recordings.list(session, after, parallelism);
                    if (batch.isEmpty()) throw new IllegalStateException("Sealed session changed");
                    List<Callable<ReplayStore.Pair>> jobs = new ArrayList<>(batch.size());
                    for (var recording : batch) jobs.add(() -> compareInputs(recording));
                    for (var future : workers.invokeAll(jobs)) {
                        replays.save(run, future.get());
                        processed++;
                    }
                    after = batch.getLast().sequence();
                }
                replays.finish(run, "COMPLETE", elapsed(started));
            } catch (InterruptedException e) {
                replays.finish(run, "FAILED", elapsed(started));
                Thread.currentThread().interrupt();
            } catch (ExecutionException | RuntimeException e) {
                LOG.error("Replay run {} failed with {}", run, e.getClass().getSimpleName());
                replays.finish(run, "FAILED", elapsed(started));
            }
            return replays.summary(run);
        } finally {
            runLock.unlock();
        }
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private ReplayStore.Pair compareInputs(RecordingStore.Recording recording) {
        if (!recording.replayable() || !capturePolicy.safeToReplay(recording.method(), recording.path())) {
            return skip(recording, "UNSAFE_OR_REDACTED_CAPTURE");
        }
        byte[] body = recording.requestBody() == null ? new byte[0]
                : recording.requestBody().getBytes(StandardCharsets.UTF_8);
        String query;
        boolean jsonContent;
        try {
            if (body.length > maxRequestBytes || sanitizer.body(body).redacted()
                    || ("GET".equals(recording.method()) && body.length != 0)) {
                return skip(recording, "INVALID_REPLAY_INPUT");
            }
            query = reconstructQuery(recording.queryJson());
            JsonNode headers = json.readTree(recording.requestHeaders());
            JsonNode media = headers.get("content-type");
            jsonContent = media != null && "application/json".equals(media.stringValue());
            if (body.length > 0 && !jsonContent) return skip(recording, "INVALID_REPLAY_INPUT");
        } catch (RuntimeException e) {
            return skip(recording, "INVALID_REPLAY_INPUT");
        }
        var original = outcome(baseline.send(recording.method(), recording.path(), query, body, jsonContent));
        var revised = outcome(candidate.send(recording.method(), recording.path(), query, body, jsonContent));
        return new ReplayStore.Pair(recording.id(), recording.sequence(), recording.method(), recording.path(),
                null, original, revised);
    }

    private static ReplayStore.Pair skip(RecordingStore.Recording r, String reason) {
        return new ReplayStore.Pair(r.id(), r.sequence(), r.method(), r.path(), reason, null, null);
    }

    private String reconstructQuery(String stored) {
        JsonNode values = json.readTree(stored);
        if (!values.isArray()) throw new IllegalArgumentException("Invalid stored query");
        List<String> pairs = new ArrayList<>();
        for (JsonNode entry : values) {
            String name = entry.get("name").stringValue();
            String value = entry.get("value").stringValue();
            if (name == null || value == null || !Set.of("page", "limit", "offset").contains(name)
                    || !value.matches("[0-9]{1,9}")) {
                throw new IllegalArgumentException("Unsafe stored query");
            }
            pairs.add(name + "=" + value);
        }
        return pairs.isEmpty() ? null : String.join("&", pairs);
    }

    private ReplayStore.Outcome outcome(UpstreamClient.Result result) {
        String failure = result.failure();
        String body = null;
        if (failure == null && result.body().length > 0) {
            if (!TrafficSanitizer.isJson(result.contentType())) {
                failure = "NON_JSON_RESPONSE";
            } else {
                try {
                    body = sanitizer.body(result.body()).json();
                } catch (RuntimeException e) {
                    failure = "INVALID_JSON_RESPONSE";
                }
            }
        }
        return new ReplayStore.Outcome(result.status(), body, result.durationMs(), failure);
    }
}
