--liquibase formatted sql

--changeset babata:017-devices dbms:postgresql
CREATE TABLE device (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL, update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL,
    name TEXT NOT NULL,
    tag TEXT NOT NULL,
    access_hash TEXT,
    refresh_hash TEXT,
    expires_at TIMESTAMPTZ NOT NULL,
    session_id TEXT,
    last_seen TIMESTAMPTZ,
    revoked BOOLEAN NOT NULL,
    version BIGINT NOT NULL,
    FOREIGN KEY(owner_id) REFERENCES account(id),
    UNIQUE(owner_id,id),
    UNIQUE(refresh_hash), UNIQUE(access_hash)
);

CREATE TABLE pair_ticket (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL, update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL,
    digest TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used BOOLEAN NOT NULL,
    FOREIGN KEY(owner_id) REFERENCES account(id),
    UNIQUE(owner_id,id),
    UNIQUE(digest)
);

CREATE TABLE device_capability (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL, update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    declared BOOLEAN NOT NULL,
    grant_id BIGINT,
    FOREIGN KEY(owner_id) REFERENCES account(id),
    UNIQUE(owner_id,id),
    FOREIGN KEY(owner_id,device_id) REFERENCES device(owner_id,id), UNIQUE(device_id), FOREIGN KEY(owner_id,grant_id) REFERENCES permission_grant(owner_id,id)
);

CREATE TABLE device_command (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL, update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    invocation_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    grant_id BIGINT NOT NULL,
    kind TEXT NOT NULL,
    state TEXT NOT NULL,
    deadline TIMESTAMPTZ NOT NULL,
    connection TEXT,
    fence BIGINT NOT NULL,
    payload JSONB NOT NULL,
    result JSONB,
    version BIGINT NOT NULL,
    FOREIGN KEY(owner_id) REFERENCES account(id),
    UNIQUE(owner_id,id),
    FOREIGN KEY(owner_id,device_id) REFERENCES device(owner_id,id), UNIQUE(invocation_id), UNIQUE(run_id), FOREIGN KEY(owner_id,run_id) REFERENCES task_run(owner_id,id), FOREIGN KEY(owner_id,grant_id) REFERENCES permission_grant(owner_id,id)
);

CREATE TABLE recruitment_plan (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL, update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    options JSONB NOT NULL,
    next_at TIMESTAMPTZ,
    stop_at TIMESTAMPTZ NOT NULL,
    quota_date TEXT NOT NULL,
    used INTEGER NOT NULL,
    stopped BOOLEAN NOT NULL,
    version BIGINT NOT NULL,
    FOREIGN KEY(owner_id) REFERENCES account(id),
    UNIQUE(owner_id,id),
    FOREIGN KEY(owner_id,device_id) REFERENCES device(owner_id,id), UNIQUE(task_id), FOREIGN KEY(owner_id,task_id) REFERENCES task(owner_id,id)
);

CREATE TABLE recruitment_item (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL, update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    external_id TEXT NOT NULL,
    thread_id TEXT NOT NULL,
    kind TEXT NOT NULL,
    body TEXT NOT NULL,
    evidence TEXT NOT NULL,
    draft TEXT,
    status TEXT NOT NULL,
    run_id BIGINT,
    version BIGINT NOT NULL,
    FOREIGN KEY(owner_id) REFERENCES account(id),
    UNIQUE(owner_id,id),
    FOREIGN KEY(owner_id,task_id) REFERENCES task(owner_id,id), UNIQUE(owner_id,kind,external_id)
);

CREATE INDEX device_pending ON device_command(device_id,state,id);
CREATE INDEX device_expiry ON device_command(deadline,state);
CREATE INDEX plan_due ON recruitment_plan(next_at) WHERE NOT stopped;
CREATE UNIQUE INDEX thread_serial ON recruitment_item(owner_id,thread_id) WHERE status='PENDING';
