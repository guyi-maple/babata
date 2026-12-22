--liquibase formatted sql

--changeset babata:006-capability dbms:postgresql
CREATE TABLE capability (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES account(id),
    code VARCHAR(100) NOT NULL,
    version_no INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (owner_id, code, version_no),
    UNIQUE (owner_id, id)
);

ALTER TABLE permission_grant ADD UNIQUE (owner_id, id);
CREATE TABLE capability_invocation (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES account(id),
    capability_id UUID NOT NULL,
    grant_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    input JSONB NOT NULL,
    output JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (owner_id, capability_id) REFERENCES capability(owner_id, id),
    FOREIGN KEY (owner_id, grant_id) REFERENCES permission_grant(owner_id, id),
    UNIQUE (owner_id, idempotency_key)
);
