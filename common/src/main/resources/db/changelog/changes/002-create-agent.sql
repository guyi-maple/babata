--liquibase formatted sql

--changeset babata:002-create-agent dbms:postgresql
CREATE TABLE agent (
    id        BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ,
    update_at TIMESTAMPTZ,
    code      VARCHAR(255),
    name      VARCHAR(255),
    system    JSONB,
    params    JSONB
);

--rollback DROP TABLE agent;
