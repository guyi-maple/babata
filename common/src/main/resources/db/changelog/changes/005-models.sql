--liquibase formatted sql

--changeset babata:005-models dbms:postgresql
ALTER TABLE model_provider ADD FOREIGN KEY (owner_id) REFERENCES account(id);

CREATE TABLE model_profile (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    provider_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    model_name VARCHAR(200) NOT NULL,
    temperature DOUBLE PRECISION CHECK (temperature BETWEEN 0 AND 2),
    max_tokens INTEGER CHECK (max_tokens > 0),
    timeout_seconds INTEGER NOT NULL DEFAULT 30 CHECK (timeout_seconds BETWEEN 1 AND 300),
    enabled BOOLEAN NOT NULL DEFAULT true,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE (owner_id, name),
    UNIQUE (owner_id, id),
    FOREIGN KEY (owner_id, provider_id) REFERENCES model_provider(owner_id, id)
);
