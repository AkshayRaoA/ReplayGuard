package io.replayguard.engine;

import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class ReportController {
    private final ReportService service;

    public ReportController(ReportService service) {
        this.service = service;
    }

    @PostMapping("/replays/{id}/report")
    public ReportService.Report report(@PathVariable UUID id, @RequestBody(required = false) ComparisonRules rules) {
        return service.generate(id, rules);
    }

    @PostMapping(value = "/replays/{id}/report/markdown", produces = "text/markdown")
    public ResponseEntity<String> markdown(@PathVariable UUID id, @RequestBody(required = false) ComparisonRules rules) {
        return ResponseEntity.ok().contentType(new MediaType("text", "markdown", java.nio.charset.StandardCharsets.UTF_8))
                .body(MarkdownReport.render(service.generate(id, rules)));
    }
}
