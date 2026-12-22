package io.replayguard.engine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.stereotype.Service;

@Service
public class ReportService {
    private static final int DETAIL_LIMIT = 1000;
    private static final int TOTAL_DIFFERENCE_LIMIT = 5000;
    private final ReplayStore store;
    private final SemanticComparator comparator = new SemanticComparator();

    public record Latency(long count, Double medianMs, Long p95Ms) {}
    public record Endpoint(String method, String path, long total, long regressed, long failed, long skipped,
                           Latency baseline, Latency candidate) {}
    public record Finding(UUID recordingId, long sequence, String method, String path,
                          String skipReason, SemanticComparator.Assessment assessment) {}
    public record Report(ReplayStore.Summary run, ComparisonRules rules, boolean passed, long regressedRequests,
                         long blockingRequests, long comparisonFailures, Latency baselineLatency,
                         Latency candidateLatency, List<Endpoint> endpoints, List<Finding> findings,
                         boolean detailsTruncated) {}

    public ReportService(ReplayStore store) {
        this.store = store;
    }

    public Report generate(UUID id, ComparisonRules rules) {
        if (rules == null) rules = ComparisonRules.defaults();
        ReplayStore.Summary summary = store.summary(id);
        TreeMap<String, EndpointAccumulator> endpoints = new TreeMap<>();
        List<Long> baselineTimes = new ArrayList<>();
        List<Long> candidateTimes = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        long regressed = 0;
        long blocking = 0;
        long comparisonFailures = 0;
        long after = 0;
        long seen = 0;
        boolean truncated = false;
        int remainingDifferences = TOTAL_DIFFERENCE_LIMIT;
        // Capture the summary's result boundary. A running run is always a failing gate.
        while (seen < summary.total()) {
            int limit = (int) Math.min(100, summary.total() - seen);
            var page = store.list(id, after, limit);
            if (page.isEmpty()) {
                comparisonFailures++;
                break;
            }
            for (ReplayStore.Pair pair : page) {
                var endpoint = endpoints.computeIfAbsent(pair.method() + " " + pair.path(),
                        key -> new EndpointAccumulator(pair.method(), pair.path()));
                endpoint.total++;
                var assessment = comparator.compare(pair, rules);
                if (pair.skipReason() != null) {
                    endpoint.skipped++;
                } else if (pair.baseline().failure() != null || pair.candidate().failure() != null) {
                    endpoint.failed++;
                } else {
                    long b = pair.baseline().durationMs();
                    long c = pair.candidate().durationMs();
                    endpoint.baseline.add(b);
                    endpoint.candidate.add(c);
                    baselineTimes.add(b);
                    candidateTimes.add(c);
                }
                if (assessment.comparisonFailure()) comparisonFailures++;
                if (assessment.highestSeverity() != null) {
                    regressed++;
                    endpoint.regressed++;
                    if (assessment.highestSeverity().ordinal() >= rules.failAt().ordinal()) blocking++;
                }
                if (assessment.highestSeverity() != null || pair.skipReason() != null) {
                    if (findings.size() >= DETAIL_LIMIT || (remainingDifferences == 0
                            && !assessment.differences().isEmpty())) {
                        truncated = true;
                    } else {
                        int keep = Math.min(remainingDifferences, assessment.differences().size());
                        var retained = new SemanticComparator.Assessment(
                                List.copyOf(assessment.differences().subList(0, keep)), assessment.highestSeverity(),
                                assessment.truncated() || keep < assessment.differences().size(),
                                assessment.comparisonFailure());
                        findings.add(new Finding(pair.recordingId(), pair.sequence(), pair.method(), pair.path(),
                                pair.skipReason(), retained));
                        remainingDifferences -= keep;
                        truncated |= retained.truncated() || retained.differences().stream()
                                .anyMatch(d -> d.baseline().truncated() || d.candidate().truncated());
                    }
                }
                seen++;
                after = pair.sequence();
            }
        }
        boolean passed = "COMPLETE".equals(summary.state()) && summary.successful() > 0
                && summary.failed() == 0 && comparisonFailures == 0 && blocking <= rules.maxBlockingRequests();
        return new Report(summary, rules, passed, regressed, blocking, comparisonFailures,
                latency(baselineTimes), latency(candidateTimes),
                endpoints.values().stream().map(EndpointAccumulator::result).toList(),
                List.copyOf(findings), truncated);
    }

    static Latency latency(List<Long> samples) {
        if (samples.isEmpty()) return new Latency(0, null, null);
        var sorted = new ArrayList<>(samples);
        sorted.sort(Comparator.naturalOrder());
        int count = sorted.size();
        double median = count % 2 == 1 ? sorted.get(count / 2).doubleValue()
                : sorted.get(count / 2 - 1) / 2.0 + sorted.get(count / 2) / 2.0;
        long p95 = sorted.get((int) Math.ceil(count * 0.95) - 1);
        return new Latency(count, median, p95);
    }

    private static final class EndpointAccumulator {
        private final String method;
        private final String path;
        private long total;
        private long regressed;
        private long failed;
        private long skipped;
        private final List<Long> baseline = new ArrayList<>();
        private final List<Long> candidate = new ArrayList<>();

        EndpointAccumulator(String method, String path) {
            this.method = method;
            this.path = path;
        }

        Endpoint result() {
            return new Endpoint(method, path, total, regressed, failed, skipped, latency(baseline), latency(candidate));
        }
    }
}
