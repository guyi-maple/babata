--liquibase formatted sql

--changeset babata:032-gateway dbms:postgresql
ALTER TABLE device_capability ADD COLUMN generation BIGINT NOT NULL DEFAULT 0;

CREATE TABLE gateway_publication (
    id BIGINT PRIMARY KEY, owner_id BIGINT NOT NULL REFERENCES account(id),
    ref TEXT NOT NULL, binding TEXT NOT NULL, enabled BOOLEAN NOT NULL,
    remaining INTEGER NOT NULL CHECK (remaining >= 0), revision BIGINT NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(), update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id, ref)
);

CREATE TABLE gateway_call (
    id BIGINT PRIMARY KEY, owner_id BIGINT NOT NULL REFERENCES account(id),
    operation_key TEXT NOT NULL, ref TEXT NOT NULL, binding TEXT NOT NULL,
    revision BIGINT NOT NULL, digest TEXT NOT NULL, payload TEXT NOT NULL,
    status TEXT NOT NULL, deadline TIMESTAMPTZ NOT NULL, decided_at TIMESTAMPTZ,
    external_id TEXT, run_id BIGINT, result TEXT, reason TEXT,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(), update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id, operation_key),
    FOREIGN KEY(owner_id,run_id) REFERENCES task_run(owner_id,id),
    FOREIGN KEY(owner_id,ref) REFERENCES gateway_publication(owner_id,ref)
);
