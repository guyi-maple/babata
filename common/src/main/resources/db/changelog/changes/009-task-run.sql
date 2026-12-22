--liquibase formatted sql

--changeset babata:009-task-run dbms:postgresql
CREATE TABLE task (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    objective TEXT NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('DRAFT','ACTIVE','PAUSED','COMPLETED','CANCELLED','ARCHIVED')),
    executor_ref TEXT NOT NULL,
    policy_snapshot JSONB NOT NULL,
    trigger_version BIGINT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id, id)
);
CREATE INDEX task_owner_state ON task(owner_id, state);

CREATE TABLE task_run (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    trigger_key TEXT NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('QUEUED','RUNNING','WAITING_EVENT','WAITING_USER',
        'RETRY_WAIT','CANCEL_REQUESTED','SUCCEEDED','FAILED','CANCELLED')),
    version_snapshot JSONB NOT NULL,
    deadline TIMESTAMPTZ NOT NULL,
    plan_version BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id, task_id) REFERENCES task(owner_id, id),
    UNIQUE(task_id, trigger_key),
    UNIQUE(owner_id, id)
);
