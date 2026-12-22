package io.replayguard.engine;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Repository
public class RecordingStore {
    public record Recording(UUID id, UUID sessionId, long sequence, String method, String path,
                            String queryJson, String requestHeaders, String requestBody,
                            Integer responseStatus, String responseHeaders, String responseBody,
                            long durationMs, String failure, boolean replayable) {}
    private final JdbcClient db;

    public RecordingStore(JdbcClient db) {
        this.db = db;
    }

    UUID createSession() {
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO recording_session (id) VALUES (?)").param(id).update();
        return id;
    }

    void requireSession(UUID session) {
        if (db.sql("SELECT id FROM recording_session WHERE id = ?").param(session)
                .query(UUID.class).optional().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown recording session");
        }
    }

    long reserveSequence() {
        return db.sql("SELECT nextval('recording_sequence')").query(Long.class).single();
    }

    void save(Recording r) {
        db.sql("""
                INSERT INTO traffic_recording (id, session_id, sequence, method, path, query_json,
                    request_headers, request_body, response_status, response_headers, response_body,
                    duration_ms, failure, replayable)
                VALUES (:id, :session, :sequence, :method, :path, :query, :rqheaders, :rqbody,
                    :status, :rsheaders, :rsbody, :duration, :failure, :replayable)
                """).param("id", r.id()).param("session", r.sessionId()).param("sequence", r.sequence())
                .param("method", r.method()).param("path", r.path()).param("query", r.queryJson())
                .param("rqheaders", r.requestHeaders()).param("rqbody", r.requestBody(), java.sql.Types.VARCHAR)
                .param("status", r.responseStatus(), java.sql.Types.INTEGER).param("rsheaders", r.responseHeaders())
                .param("rsbody", r.responseBody(), java.sql.Types.VARCHAR).param("duration", r.durationMs())
                .param("failure", r.failure(), java.sql.Types.VARCHAR).param("replayable", r.replayable()).update();
    }

    List<Recording> list(UUID session, long after, int limit) {
        requireSession(session);
        return db.sql("""
                SELECT id, session_id, sequence, method, path, query_json, request_headers, request_body,
                       response_status, response_headers, response_body, duration_ms, failure, replayable
                FROM traffic_recording WHERE session_id = ? AND sequence > ? ORDER BY sequence LIMIT ?
                """).params(session, after, limit).query(Recording.class).list();
    }
}
