--liquibase formatted sql

--changeset babata:008-conversation dbms:postgresql
CREATE TABLE conversation (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES account(id),
    agent_id UUID NOT NULL,
    agent_version_id UUID NOT NULL,
    title VARCHAR(160) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id, id),
    FOREIGN KEY(owner_id, agent_id, agent_version_id) REFERENCES agent_version(owner_id, agent_id, id)
);
CREATE INDEX conversation_recent ON conversation(owner_id, updated_at DESC, id);

CREATE TABLE conversation_turn (
    run_id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    conversation_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    turn_no BIGINT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('RUNNING','COMPLETED','FAILED','CANCELLED')),
    error_code TEXT,
    terminal_sequence BIGINT NOT NULL DEFAULT 1,
    prompt_tokens INTEGER,
    completion_tokens INTEGER,
    total_tokens INTEGER,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id, conversation_id) REFERENCES conversation(owner_id, id),
    UNIQUE(owner_id, conversation_id, run_id),
    UNIQUE(conversation_id, idempotency_key),
    UNIQUE(conversation_id, turn_no)
);
CREATE UNIQUE INDEX conversation_one_running ON conversation_turn(conversation_id) WHERE status='RUNNING';

CREATE TABLE message (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL,
    conversation_id UUID NOT NULL,
    run_id UUID NOT NULL,
    sequence BIGINT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('USER','ASSISTANT')),
    body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id, conversation_id, run_id) REFERENCES conversation_turn(owner_id, conversation_id, run_id),
    UNIQUE(conversation_id, sequence),
    UNIQUE(run_id, role)
);
