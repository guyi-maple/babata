--liquibase formatted sql

--changeset babata:005-models dbms:postgresql
--preconditions onFail:HALT
--precondition-sql-check expectedResult:0 SELECT count(*) FROM model_provider
DROP TABLE model_provider;

CREATE TABLE model_provider (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES account(id),
    name VARCHAR(80) NOT NULL,
    base_url TEXT NOT NULL,
    secret_ref VARCHAR(63) NOT NULL CHECK (secret_ref ~ '^[A-Z][A-Z0-9_]{0,62}$'),
    enabled BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE (owner_id, name),
    UNIQUE (owner_id, id)
);

CREATE TABLE model_profile (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES account(id),
    provider_id UUID NOT NULL,
    name VARCHAR(80) NOT NULL,
    model_name VARCHAR(200) NOT NULL,
    temperature DOUBLE PRECISION CHECK (temperature BETWEEN 0 AND 2),
    max_tokens INTEGER CHECK (max_tokens > 0),
    timeout_seconds INTEGER NOT NULL DEFAULT 30 CHECK (timeout_seconds BETWEEN 1 AND 300),
    enabled BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE (owner_id, name),
    UNIQUE (owner_id, id),
    FOREIGN KEY (owner_id, provider_id) REFERENCES model_provider(owner_id, id)
);
