package io.replayguard.engine;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static io.replayguard.engine.ComparisonRules.Severity;

public final class SemanticComparator {
    private static final int CHANGE_LIMIT = 100;
    private static final int VALUE_LIMIT = 2048;
    private static final int UNORDERED_LIMIT = 128;
    private final JsonMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    public enum Category {
        STATUS_CHANGED, BODY_ADDED, BODY_REMOVED, FIELD_ADDED, FIELD_REMOVED, TYPE_CHANGED,
        VALUE_CHANGED, ARRAY_ITEM_ADDED, ARRAY_ITEM_REMOVED, UNORDERED_ARRAY_CHANGED,
        LATENCY_REGRESSION, REPLAY_FAILURE, COMPARISON_LIMIT, INVALID_STORED_JSON
    }

    public record Value(boolean present, String json, boolean truncated) {}
    public record Difference(Category category, Severity severity, String path, Value baseline, Value candidate) {}
    public record Assessment(List<Difference> differences, Severity highestSeverity,
                             boolean truncated, boolean comparisonFailure) {}

    public Assessment compare(ReplayStore.Pair pair, ComparisonRules rules) {
        Collector changes = new Collector();
        if (pair.skipReason() != null) return changes.assessment();
        var baseline = pair.baseline();
        var candidate = pair.candidate();
        if (!java.util.Objects.equals(baseline.status(), candidate.status())) {
            changes.add(Category.STATUS_CHANGED, Severity.HIGH, "@status",
                    value(baseline.status()), value(candidate.status()));
        }
        if (baseline.failure() != null || candidate.failure() != null) {
            changes.add(Category.REPLAY_FAILURE, Severity.HIGH, "@replay",
                    value(baseline.failure()), value(candidate.failure()));
            changes.failure = true;
            return changes.assessment();
        }
        try {
            JsonNode left = parse(baseline.body());
            JsonNode right = parse(candidate.body());
            compareNode(left, right, "", rules, changes, new Budget(), Category.BODY_ADDED, Category.BODY_REMOVED);
        } catch (ComparisonLimit e) {
            changes.add(Category.COMPARISON_LIMIT, Severity.HIGH, "", absent(), absent());
            changes.failure = true;
        } catch (RuntimeException e) {
            changes.add(Category.INVALID_STORED_JSON, Severity.HIGH, "", absent(), absent());
            changes.failure = true;
        }

        long increase = candidate.durationMs() - baseline.durationMs();
        BigDecimal required = BigDecimal.valueOf(baseline.durationMs()).multiply(rules.latencyRatio());
        if (increase >= rules.latencyMinIncreaseMs()
                && BigDecimal.valueOf(candidate.durationMs()).compareTo(required) >= 0) {
            changes.add(Category.LATENCY_REGRESSION, Severity.MEDIUM, "@durationMs",
                    value(baseline.durationMs()), value(candidate.durationMs()));
        }
        return changes.assessment();
    }

    private JsonNode parse(String body) {
        if (body == null) return null;
        JsonNode node = json.readTree(body);
        if (node == null || node.isMissingNode()) throw new IllegalArgumentException("Missing stored JSON");
        return node;
    }

    private boolean compareNode(JsonNode left, JsonNode right, String path, ComparisonRules rules,
                                Collector changes, Budget budget, Category added, Category removed) {
        budget.consume();
        if (rules.ignored(path)) return true;
        if (left == null || right == null) {
            if (left == right) return true;
            return difference(changes, left == null ? added : removed,
                    left == null && added != Category.BODY_ADDED ? Severity.MEDIUM : Severity.HIGH,
                    path, left, right);
        }
        if (left.isNumber() && right.isNumber()) {
            BigDecimal a = left.decimalValue();
            BigDecimal b = right.decimalValue();
            if (!ComparisonRules.boundedDecimal(a) || !ComparisonRules.boundedDecimal(b)) throw new ComparisonLimit();
            return a.subtract(b).abs().compareTo(rules.tolerance(path)) <= 0
                    || difference(changes, Category.VALUE_CHANGED, Severity.HIGH, path, left, right);
        }
        if (!left.getNodeType().equals(right.getNodeType())) {
            return difference(changes, Category.TYPE_CHANGED, Severity.HIGH, path, left, right);
        }
        if (left.isObject()) {
            TreeSet<String> keys = new TreeSet<>();
            left.properties().forEach(e -> keys.add(e.getKey()));
            right.properties().forEach(e -> keys.add(e.getKey()));
            boolean equal = true;
            for (String key : keys) {
                boolean same = compareNode(left.get(key), right.get(key), child(path, key), rules, changes,
                        budget, Category.FIELD_ADDED, Category.FIELD_REMOVED);
                if (!same && changes == null) return false;
                equal &= same;
            }
            return equal;
        }
        if (left.isArray()) {
            if (rules.unordered(path)) {
                return unordered(left, right, path, rules, changes, budget);
            }
            boolean equal = true;
            for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
                boolean same = compareNode(left.get(i), right.get(i), child(path, Integer.toString(i)),
                        rules, changes, budget, Category.ARRAY_ITEM_ADDED, Category.ARRAY_ITEM_REMOVED);
                if (!same && changes == null) return false;
                equal &= same;
            }
            return equal;
        }
        return left.equals(right) || difference(changes, Category.VALUE_CHANGED, Severity.HIGH, path, left, right);
    }

    private boolean unordered(JsonNode left, JsonNode right, String path, ComparisonRules rules,
                              Collector changes, Budget budget) {
        if (left.size() != right.size()) {
            return difference(changes, Category.UNORDERED_ARRAY_CHANGED, Severity.HIGH, path, left, right);
        }
        int count = left.size();
        if (count > UNORDERED_LIMIT) throw new ComparisonLimit();
        // A maximum bipartite matching handles duplicates and overlapping numeric tolerances.
        boolean[][] edges = new boolean[count][count];
        for (int i = 0; i < count; i++) {
            for (int j = 0; j < count; j++) {
                edges[i][j] = compareNode(left.get(i), right.get(j), child(path, Integer.toString(i)),
                        rules, null, budget, Category.ARRAY_ITEM_ADDED, Category.ARRAY_ITEM_REMOVED);
            }
        }
        int[] assigned = new int[count];
        Arrays.fill(assigned, -1);
        for (int i = 0; i < count; i++) {
            if (!assign(i, edges, assigned, new boolean[count])) {
                return difference(changes, Category.UNORDERED_ARRAY_CHANGED, Severity.HIGH, path, left, right);
            }
        }
        return true;
    }

    private static boolean assign(int left, boolean[][] edges, int[] assigned, boolean[] visited) {
        for (int right = 0; right < assigned.length; right++) {
            if (!edges[left][right] || visited[right]) continue;
            visited[right] = true;
            if (assigned[right] == -1 || assign(assigned[right], edges, assigned, visited)) {
                assigned[right] = left;
                return true;
            }
        }
        return false;
    }

    private static String child(String path, String key) {
        return path + "/" + key.replace("~", "~0").replace("/", "~1");
    }

    private boolean difference(Collector changes, Category category, Severity severity, String path,
                               JsonNode left, JsonNode right) {
        if (changes != null) changes.add(category, severity, path, nodeValue(left), nodeValue(right));
        return false;
    }

    private Value value(Object value) {
        return value == null ? absent() : preview(json.writeValueAsString(value));
    }

    private static Value nodeValue(JsonNode node) {
        return node == null ? absent() : preview(node.toString());
    }

    private static Value absent() {
        return new Value(false, null, false);
    }

    private static Value preview(String value) {
        if (value.length() <= VALUE_LIMIT) return new Value(true, value, false);
        int end = VALUE_LIMIT;
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return new Value(true, value.substring(0, end), true);
    }

    private static final class Collector {
        private final List<Difference> differences = new ArrayList<>();
        private Severity highest;
        private boolean truncated;
        private boolean failure;

        void add(Category category, Severity severity, String path, Value left, Value right) {
            if (highest == null || severity.ordinal() > highest.ordinal()) highest = severity;
            if (differences.size() < CHANGE_LIMIT) differences.add(new Difference(category, severity, path, left, right));
            else truncated = true;
        }

        Assessment assessment() {
            return new Assessment(List.copyOf(differences), highest, truncated, failure);
        }
    }

    private static final class Budget {
        private int remaining = 200000;

        void consume() {
            if (--remaining < 0) throw new ComparisonLimit();
        }
    }

    private static final class ComparisonLimit extends RuntimeException {}
}
