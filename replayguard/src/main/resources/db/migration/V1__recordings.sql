CREATE TABLE recording_session (
    id uuid PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE SEQUENCE recording_sequence;
CREATE TABLE traffic_recording (
    id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES recording_session(id),
    sequence bigint NOT NULL UNIQUE,
    method varchar(8) NOT NULL,
    path varchar(256) NOT NULL,
    query_json text NOT NULL,
    request_headers text NOT NULL,
    request_body text,
    response_status integer,
    response_headers text NOT NULL,
    response_body text,
    duration_ms bigint NOT NULL CHECK (duration_ms >= 0),
    failure varchar(48),
    replayable boolean NOT NULL,
    captured_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX traffic_recording_session_sequence ON traffic_recording(session_id, sequence);
