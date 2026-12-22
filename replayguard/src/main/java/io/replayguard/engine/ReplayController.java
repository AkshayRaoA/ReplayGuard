package io.replayguard.engine;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ReplayController {
    public record Start(UUID sessionId, int parallelism) {}
    private final ReplayService service;
    private final ReplayStore store;

    public ReplayController(ReplayService service, ReplayStore store) {
        this.service = service;
        this.store = store;
    }

    @PostMapping("/replays")
    @ResponseStatus(HttpStatus.CREATED)
    public ReplayStore.Summary start(@RequestBody Start input) {
        return service.run(input.sessionId(), input.parallelism());
    }

    @GetMapping("/replays/{id}")
    public ReplayStore.Summary summary(@PathVariable UUID id) {
        return store.summary(id);
    }

    @GetMapping("/replays/{id}/results")
    public List<ReplayStore.Pair> results(@PathVariable UUID id, @RequestParam(defaultValue = "0") long after,
                                         @RequestParam(defaultValue = "100") int limit) {
        if (after < 0 || limit < 1 || limit > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination");
        }
        return store.list(id, after, limit);
    }
}
