ALTER TABLE recording_session ADD COLUMN sealed boolean NOT NULL DEFAULT false;
ALTER TABLE recording_session ADD COLUMN in_flight integer NOT NULL DEFAULT 0 CHECK (in_flight >= 0);
ALTER TABLE recording_session ADD COLUMN incomplete boolean NOT NULL DEFAULT false;

CREATE TABLE replay_run (
    id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES recording_session(id),
    baseline_id varchar(128) NOT NULL,
    candidate_id varchar(128) NOT NULL,
    parallelism integer NOT NULL CHECK (parallelism BETWEEN 1 AND 16),
    state varchar(16) NOT NULL CHECK (state IN ('RUNNING', 'COMPLETE', 'FAILED')),
    duration_ms bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE replay_result (
    run_id uuid NOT NULL REFERENCES replay_run(id),
    recording_id uuid NOT NULL REFERENCES traffic_recording(id),
    sequence bigint NOT NULL,
    method varchar(8) NOT NULL,
    path varchar(256) NOT NULL,
    skip_reason varchar(48),
    baseline_status integer,
    baseline_body text,
    baseline_duration_ms bigint,
    baseline_failure varchar(48),
    candidate_status integer,
    candidate_body text,
    candidate_duration_ms bigint,
    candidate_failure varchar(48),
    PRIMARY KEY (run_id, sequence),
    UNIQUE (run_id, recording_id)
);
