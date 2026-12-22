--liquibase formatted sql

--changeset babata:001-create-model-provider dbms:postgresql
CREATE TABLE model_provider (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    base_url TEXT NOT NULL,
    secret_ref VARCHAR(63) NOT NULL CHECK (secret_ref ~ '^[A-Z][A-Z0-9_]{0,62}$'),
    enabled BOOLEAN NOT NULL DEFAULT true,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE (owner_id, name),
    UNIQUE (owner_id, id)
);

--rollback DROP TABLE model_provider;
