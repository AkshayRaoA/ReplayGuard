package io.replayguard.engine;

final class MarkdownReport {
    private MarkdownReport() {}

    static String render(ReportService.Report report) {
        var run = report.run();
        var out = new StringBuilder("# ReplayGuard regression report\n\n")
                .append("**Gate: ").append(report.passed() ? "PASS" : "FAIL").append("**\n\n")
                .append("- Replay run: ").append(run.id()).append("\n")
                .append("- Baseline: ").append(escape(run.baselineId())).append("\n")
                .append("- Candidate: ").append(escape(run.candidateId())).append("\n")
                .append("- Execution: ").append(run.state()).append(" (").append(run.durationMs()).append(" ms)\n")
                .append("- Total: ").append(run.total()).append(" | Successful: ").append(run.successful())
                .append(" | Failed: ").append(run.failed()).append(" | Skipped: ").append(run.skipped()).append("\n")
                .append("- Affected requests: ").append(report.regressedRequests()).append(" | Blocking: ")
                .append(report.blockingRequests()).append(" | Comparison failures: ").append(report.comparisonFailures()).append("\n")
                .append("- Gate threshold: ").append(report.rules().failAt()).append(", permitted blocking requests: ")
                .append(report.rules().maxBlockingRequests()).append("\n\n")
                .append("## Timing (ms)\n\n")
                .append("| Version | Samples | Median | p95 |\n| --- | ---: | ---: | ---: |\n");
        timing(out, "Baseline", report.baselineLatency());
        timing(out, "Candidate", report.candidateLatency());
        out.append("\n## Endpoints\n\n| Endpoint | Total | Affected | Failed | Skipped | Baseline p95 | Candidate p95 |\n")
                .append("| --- | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        for (var endpoint : report.endpoints()) {
            out.append("| ").append(escape(endpoint.method() + " " + endpoint.path())).append(" | ")
                    .append(endpoint.total()).append(" | ").append(endpoint.regressed()).append(" | ")
                    .append(endpoint.failed()).append(" | ").append(endpoint.skipped()).append(" | ")
                    .append(display(endpoint.baseline().p95Ms())).append(" | ")
                    .append(display(endpoint.candidate().p95Ms())).append(" |\n");
        }
        out.append("\n## Differences\n\n");
        if (report.findings().isEmpty()) out.append("No differences or skipped requests.\n");
        for (var finding : report.findings()) {
            out.append("\n### ").append(escape(finding.method() + " " + finding.path())).append(" (#")
                    .append(finding.sequence()).append(")\n\n");
            if (finding.skipReason() != null) {
                out.append("Skipped — ").append(escape(finding.skipReason())).append("\n");
                continue;
            }
            out.append("| Path | Category | Severity | Baseline | Candidate |\n")
                    .append("| --- | --- | --- | --- | --- |\n");
            for (var change : finding.assessment().differences()) {
                out.append("| ").append(change.path().isEmpty() ? "(root)" : escape(change.path()))
                        .append(" | ").append(change.category()).append(" | ").append(change.severity())
                        .append(" | ").append(value(change.baseline())).append(" | ")
                        .append(value(change.candidate())).append(" |\n");
            }
            if (finding.assessment().truncated()) out.append("\nAdditional differences omitted from display.\n");
        }
        if (report.detailsTruncated()) out.append("\nReport detail limit reached; full sanitized response pairs remain available via the replay results API.\n");
        return out.toString();
    }

    private static void timing(StringBuilder out, String label, ReportService.Latency latency) {
        out.append("| ").append(label).append(" | ").append(latency.count()).append(" | ")
                .append(display(latency.medianMs())).append(" | ").append(display(latency.p95Ms())).append(" |\n");
    }

    private static String display(Number n) {
        return n == null ? "—" : n.toString();
    }

    private static String value(SemanticComparator.Value value) {
        if (!value.present()) return "(missing)";
        return escape(value.json()) + (value.truncated() ? "… (preview)" : "");
    }

    private static String escape(String input) {
        // HTML entities avoid table injection, Markdown links, images and raw HTML.
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (ch == '\n' || ch == '\r') out.append(" ");
            else if ("&<>|[]()!*`_#~\\@".indexOf(ch) >= 0) out.append("&#").append((int) ch).append(';');
            else out.append(ch);
        }
        return out.toString();
    }
}
