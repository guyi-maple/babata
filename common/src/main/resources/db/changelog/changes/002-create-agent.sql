--liquibase formatted sql

--changeset babata:002-create-agent dbms:postgresql
CREATE TABLE agent (
    id        BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    code      VARCHAR(255),
    name      VARCHAR(255),
    system    JSONB,
    params    JSONB
);

--rollback DROP TABLE agent;
