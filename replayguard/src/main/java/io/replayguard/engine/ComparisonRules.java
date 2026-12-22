package io.replayguard.engine;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public record ComparisonRules(List<String> ignorePaths, List<String> unorderedArrayPaths,
                              Map<String, BigDecimal> numericTolerances, Long latencyMinIncreaseMs,
                              BigDecimal latencyRatio, Severity failAt, Integer maxBlockingRequests) {
    public enum Severity { LOW, MEDIUM, HIGH }

    public ComparisonRules {
        ignorePaths = pointers(ignorePaths);
        unorderedArrayPaths = pointers(unorderedArrayPaths);
        numericTolerances = numericTolerances == null ? Map.of() : Map.copyOf(numericTolerances);
        if (numericTolerances.size() > 100) throw new IllegalArgumentException("Too many tolerance rules");
        for (var entry : numericTolerances.entrySet()) {
            validatePointer(entry.getKey());
            if (entry.getValue().signum() < 0 || !boundedDecimal(entry.getValue())) throw new IllegalArgumentException("Negative numeric tolerance");
        }
        latencyMinIncreaseMs = latencyMinIncreaseMs == null ? 100L : latencyMinIncreaseMs;
        latencyRatio = latencyRatio == null ? BigDecimal.valueOf(2) : latencyRatio;
        failAt = failAt == null ? Severity.HIGH : failAt;
        maxBlockingRequests = maxBlockingRequests == null ? 0 : maxBlockingRequests;
        if (latencyMinIncreaseMs < 1 || latencyRatio.compareTo(BigDecimal.ONE) < 0 || !boundedDecimal(latencyRatio) || maxBlockingRequests < 0) {
            throw new IllegalArgumentException("Invalid latency or gate configuration");
        }
    }

    public static ComparisonRules defaults() {
        return new ComparisonRules(null, null, null, null, null, null, null);
    }

    static boolean boundedDecimal(BigDecimal value) {
        return Math.abs((long) value.scale()) <= 1000 && value.precision() <= 1000;
    }

    private static List<String> pointers(List<String> rules) {
        if (rules == null) return List.of();
        if (rules.size() > 100) throw new IllegalArgumentException("Too many path rules");
        List<String> validated = new ArrayList<>();
        for (String rule : rules) {
            validatePointer(rule);
            validated.add(rule);
        }
        return List.copyOf(validated);
    }

    private static void validatePointer(String pointer) {
        if (pointer == null || pointer.length() > 1024 || (!pointer.isEmpty() && !pointer.startsWith("/"))
                || java.util.regex.Pattern.compile("~(?![01])").matcher(pointer).find()) {
            throw new IllegalArgumentException("Invalid JSON pointer pattern");
        }
    }

    private static boolean matches(String pattern, String path) {
        if (pattern.equals(path)) return true;
        if (pattern.isEmpty() || path.isEmpty()) return false;
        String[] expected = pattern.substring(1).split("/", -1);
        String[] actual = path.substring(1).split("/", -1);
        if (expected.length != actual.length) return false;
        for (int i = 0; i < expected.length; i++) {
            if (!expected[i].equals("*") && !expected[i].equals(actual[i])) return false;
        }
        return true;
    }

    boolean ignored(String path) {
        return ignorePaths.stream().anyMatch(pattern -> matches(pattern, path));
    }

    boolean unordered(String path) {
        return unorderedArrayPaths.stream().anyMatch(pattern -> matches(pattern, path));
    }

    BigDecimal tolerance(String path) {
        if (numericTolerances.containsKey(path)) return numericTolerances.get(path);
        return numericTolerances.entrySet().stream().filter(e -> matches(e.getKey(), path))
                .sorted(Comparator.<Map.Entry<String, BigDecimal>>comparingLong(e ->
                        java.util.Arrays.stream(e.getKey().split("/", -1)).filter("*"::equals).count())
                        .thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getValue).findFirst().orElse(BigDecimal.ZERO);
    }
}
