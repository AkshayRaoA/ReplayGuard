package io.replayguard.engine;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.replayguard.engine.ComparisonRules.Severity;
import static io.replayguard.engine.SemanticComparator.Category;

class SemanticComparatorTest {
    private final SemanticComparator comparator = new SemanticComparator();

    private ReplayStore.Pair pair(String before, String after) {
        return pair(200, before, 10, null, 200, after, 10, null);
    }

    private ReplayStore.Pair pair(Integer status, String before, long duration, String failure,
                                  Integer nextStatus, String after, long nextDuration, String nextFailure) {
        return new ReplayStore.Pair(UUID.randomUUID(), 1, "POST", "/cart/price", null,
                new ReplayStore.Outcome(status, before, duration, failure),
                new ReplayStore.Outcome(nextStatus, after, nextDuration, nextFailure));
    }

    @Test
    void detectsExactPathsTypesNullAndMissing() {
        var result = comparator.compare(pair(
                "{\"total\":900,\"meta\":{\"a/b~c\":null},\"items\":[{\"qty\":1}],\"old\":true}",
                "{\"total\":990,\"meta\":{},\"items\":[{\"qty\":\"1\"},null],\"new\":true}"),
                ComparisonRules.defaults());
        assertEquals(Severity.HIGH, result.highestSeverity());
        assertEquals(6, result.differences().size());
        var total = result.differences().stream().filter(d -> d.path().equals("/total")).findFirst().orElseThrow();
        assertEquals(Category.VALUE_CHANGED, total.category());
        assertEquals("900", total.baseline().json());
        assertEquals("990", total.candidate().json());
        var missing = result.differences().stream().filter(d -> d.path().equals("/meta/a~1b~0c")).findFirst().orElseThrow();
        assertEquals(Category.FIELD_REMOVED, missing.category());
        assertTrue(missing.baseline().present());
        assertEquals("null", missing.baseline().json());
        assertFalse(missing.candidate().present());
        assertTrue(result.differences().stream().anyMatch(d -> d.path().equals("/items/0/qty") && d.category() == Category.TYPE_CHANGED));
    }

    @Test
    void ignoresOnlyConfiguredPathsAndUsesExactDecimalArithmetic() {
        var rules = new ComparisonRules(List.of("/meta/time", "/items/*/id"), null,
                Map.of("/price", new BigDecimal("0.01")), null, null, null, null);
        var clean = comparator.compare(pair(
                "{\"meta\":{\"time\":1},\"price\":1.00,\"items\":[{\"id\":\"a\",\"qty\":2}]}",
                "{\"items\":[{\"qty\":2.0,\"id\":\"b\"}],\"price\":1.01,\"meta\":{\"time\":2}}"), rules);
        assertTrue(clean.differences().isEmpty());
        var change = comparator.compare(pair("{\"price\":1.00}", "{\"price\":1.01000000000000000001}"), rules);
        assertEquals(1, change.differences().size());
        var order = comparator.compare(pair("{\"a\":1,\"b\":2}", "{\"b\":2.00,\"a\":1.0}"), ComparisonRules.defaults());
        assertTrue(order.differences().isEmpty());
    }

    @Test
    void unorderedMatchingHandlesDuplicatesAndNonGreedyTolerance() {
        var rules = new ComparisonRules(null, List.of("/values"), Map.of("/values/*", BigDecimal.ONE),
                null, null, null, null);
        assertTrue(comparator.compare(pair("{\"values\":[2,1]}", "{\"values\":[1,3]}"), rules).differences().isEmpty());
        var strict = new ComparisonRules(null, List.of("/values"), null, null, null, null, null);
        assertTrue(comparator.compare(pair("{\"values\":[1,2,1]}", "{\"values\":[1,1,2]}"), strict).differences().isEmpty());
        assertEquals(Category.UNORDERED_ARRAY_CHANGED, comparator.compare(pair("{\"values\":[1,1,2]}",
                "{\"values\":[1,2,2]}"), strict).differences().getFirst().category());
        assertFalse(comparator.compare(pair("[1,2]", "[2,1]"), ComparisonRules.defaults()).differences().isEmpty());
    }

    @Test
    void classifiesStatusLatencyAndInvalidResponses() {
        var changed = comparator.compare(pair(200, "{}", 20, null, 500, "{}", 140, null), ComparisonRules.defaults());
        assertEquals(List.of(Category.STATUS_CHANGED, Category.LATENCY_REGRESSION),
                changed.differences().stream().map(SemanticComparator.Difference::category).toList());
        assertTrue(comparator.compare(pair(200, "{}", 300, null, 200, "{}", 410, null),
                ComparisonRules.defaults()).differences().isEmpty());
        var failed = comparator.compare(pair(200, "{}", 20, null, null, null, 1000, "UPSTREAM_TIMEOUT"),
                ComparisonRules.defaults());
        assertTrue(failed.comparisonFailure());
        assertTrue(failed.differences().stream().anyMatch(d -> d.category() == Category.REPLAY_FAILURE));
        assertTrue(comparator.compare(pair("{}", "{bad"), ComparisonRules.defaults()).comparisonFailure());
        assertTrue(comparator.compare(pair(null, "null"), ComparisonRules.defaults()).differences().getFirst()
                .candidate().present());
    }

    @Test
    void validatesRulesAndComputesLatencyStatistics() {
        assertThrows(IllegalArgumentException.class,
                () -> new ComparisonRules(List.of("bad"), null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ComparisonRules(null, null, Map.of("/x", BigDecimal.valueOf(-1)), null, null, null, null));
        assertEquals(new ReportService.Latency(4, 2.5, 100L), ReportService.latency(List.of(100L, 1L, 2L, 3L)));
        assertNull(ReportService.latency(List.of()).p95Ms());
    }
}
