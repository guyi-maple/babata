--liquibase formatted sql

--changeset babata:008-conversation dbms:postgresql
CREATE TABLE conversation (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    agent_id BIGINT NOT NULL,
    agent_version_id BIGINT NOT NULL,
    title VARCHAR(160) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(owner_id, id),
    FOREIGN KEY(owner_id, agent_id, agent_version_id) REFERENCES agent_version(owner_id, agent_id, id)
);
CREATE INDEX conversation_recent ON conversation(owner_id, update_at DESC, id);

CREATE TABLE conversation_turn (
    id BIGINT PRIMARY KEY,
    run_id UUID NOT NULL UNIQUE,
    owner_id BIGINT NOT NULL,
    conversation_id BIGINT NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    turn_no BIGINT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('RUNNING','COMPLETED','FAILED','CANCELLED')),
    error_code TEXT,
    terminal_sequence BIGINT NOT NULL DEFAULT 1,
    prompt_tokens INTEGER,
    completion_tokens INTEGER,
    total_tokens INTEGER,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(owner_id, conversation_id) REFERENCES conversation(owner_id, id),
    UNIQUE(owner_id, conversation_id, run_id),
    UNIQUE(conversation_id, idempotency_key),
    UNIQUE(conversation_id, turn_no)
);
CREATE UNIQUE INDEX conversation_one_running ON conversation_turn(conversation_id) WHERE status='RUNNING';

CREATE TABLE message (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    conversation_id BIGINT NOT NULL,
    run_id UUID NOT NULL,
    sequence BIGINT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('USER','ASSISTANT')),
    body TEXT NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(owner_id, conversation_id, run_id) REFERENCES conversation_turn(owner_id, conversation_id, run_id),
    UNIQUE(conversation_id, sequence),
    UNIQUE(run_id, role)
);
