--liquibase formatted sql

--changeset babata:006-capability dbms:postgresql
CREATE TABLE capability (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    code VARCHAR(100) NOT NULL,
    version_no INTEGER NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (owner_id, code, version_no),
    UNIQUE (owner_id, id)
);

ALTER TABLE permission_grant ADD UNIQUE (owner_id, id);
CREATE TABLE capability_invocation (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    capability_id BIGINT NOT NULL,
    grant_id BIGINT NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    input JSONB NOT NULL,
    output JSONB,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (owner_id, capability_id) REFERENCES capability(owner_id, id),
    FOREIGN KEY (owner_id, grant_id) REFERENCES permission_grant(owner_id, id),
    UNIQUE (owner_id, idempotency_key)
);
