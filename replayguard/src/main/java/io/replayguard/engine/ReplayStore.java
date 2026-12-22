package io.replayguard.engine;

import java.sql.Types;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class ReplayStore {
    public record Outcome(Integer status, String body, long durationMs, String failure) {}
    public record Pair(UUID recordingId, long sequence, String method, String path, String skipReason,
                       Outcome baseline, Outcome candidate) {}
    public record Summary(UUID id, UUID sessionId, String baselineId, String candidateId, int parallelism,
                          String state, long durationMs, long total, long successful, long failed, long skipped) {}
    private final JdbcClient db;

    public ReplayStore(JdbcClient db) {
        this.db = db;
    }

    UUID create(UUID session, String baseline, String candidate, int parallelism) {
        UUID id = UUID.randomUUID();
        db.sql("""
                INSERT INTO replay_run(id, session_id, baseline_id, candidate_id, parallelism, state)
                VALUES (?, ?, ?, ?, ?, 'RUNNING')
                """).params(id, session, baseline, candidate, parallelism).update();
        return id;
    }

    void save(UUID run, Pair pair) {
        Outcome b = pair.baseline();
        Outcome c = pair.candidate();
        db.sql("""
                INSERT INTO replay_result(run_id, recording_id, sequence, method, path, skip_reason,
                    baseline_status, baseline_body, baseline_duration_ms, baseline_failure,
                    candidate_status, candidate_body, candidate_duration_ms, candidate_failure)
                VALUES (:run, :recording, :sequence, :method, :path, :skip,
                    :bs, :bb, :bd, :bf, :cs, :cb, :cd, :cf)
                """).param("run", run).param("recording", pair.recordingId()).param("sequence", pair.sequence())
                .param("method", pair.method()).param("path", pair.path()).param("skip", pair.skipReason(), Types.VARCHAR)
                .param("bs", b == null ? null : b.status(), Types.INTEGER)
                .param("bb", b == null ? null : b.body(), Types.VARCHAR)
                .param("bd", b == null ? null : b.durationMs(), Types.BIGINT)
                .param("bf", b == null ? null : b.failure(), Types.VARCHAR)
                .param("cs", c == null ? null : c.status(), Types.INTEGER)
                .param("cb", c == null ? null : c.body(), Types.VARCHAR)
                .param("cd", c == null ? null : c.durationMs(), Types.BIGINT)
                .param("cf", c == null ? null : c.failure(), Types.VARCHAR).update();
    }

    void finish(UUID run, String state, long durationMs) {
        db.sql("UPDATE replay_run SET state = ?, duration_ms = ? WHERE id = ?")
                .params(state, durationMs, run).update();
    }

    Summary summary(UUID run) {
        return db.sql("""
                SELECT r.id, r.session_id, r.baseline_id, r.candidate_id, r.parallelism, r.state, r.duration_ms,
                    count(p.sequence) AS total,
                    count(p.sequence) FILTER (WHERE p.skip_reason IS NULL AND
                        p.baseline_failure IS NULL AND p.candidate_failure IS NULL) AS successful,
                    count(p.sequence) FILTER (WHERE p.skip_reason IS NULL AND
                        (p.baseline_failure IS NOT NULL OR p.candidate_failure IS NOT NULL)) AS failed,
                    count(p.sequence) FILTER (WHERE p.skip_reason IS NOT NULL) AS skipped
                FROM replay_run r LEFT JOIN replay_result p ON r.id = p.run_id
                WHERE r.id = ? GROUP BY r.id
                """).param(run).query(Summary.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown replay run"));
    }

    List<Pair> list(UUID run, long after, int limit) {
        summary(run);
        return db.sql("""
                SELECT recording_id, sequence, method, path, skip_reason,
                    baseline_status, baseline_body, baseline_duration_ms, baseline_failure,
                    candidate_status, candidate_body, candidate_duration_ms, candidate_failure
                FROM replay_result WHERE run_id = ? AND sequence > ? ORDER BY sequence LIMIT ?
                """).params(run, after, limit).query((rs, row) -> {
                    String skip = rs.getString("skip_reason");
                    Outcome baseline = skip == null ? new Outcome(rs.getObject("baseline_status", Integer.class),
                            rs.getString("baseline_body"), rs.getLong("baseline_duration_ms"),
                            rs.getString("baseline_failure")) : null;
                    Outcome candidate = skip == null ? new Outcome(rs.getObject("candidate_status", Integer.class),
                            rs.getString("candidate_body"), rs.getLong("candidate_duration_ms"),
                            rs.getString("candidate_failure")) : null;
                    return new Pair(rs.getObject("recording_id", UUID.class), rs.getLong("sequence"),
                            rs.getString("method"), rs.getString("path"), skip, baseline, candidate);
                }).list();
    }
}
