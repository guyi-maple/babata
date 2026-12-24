--liquibase formatted sql

--changeset babata:029-recurring dbms:postgresql
-- 一个任务仍只接受一份创建回执，后续控制决定分别按来源去重。
ALTER TABLE task_proposal DROP CONSTRAINT task_proposal_owner_id_task_id_key;
CREATE UNIQUE INDEX task_creation_receipt ON task_proposal(owner_id,task_id)
    WHERE (content #>> '{constraints,scope}') IS DISTINCT FROM 'CONTROL';

CREATE TABLE task_revision (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    snapshot JSONB NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id,task_id,revision),
    FOREIGN KEY(owner_id,task_id) REFERENCES task(owner_id,id)
);
CREATE TRIGGER immutable_task_revision BEFORE UPDATE OR DELETE ON task_revision
    FOR EACH ROW EXECUTE FUNCTION protect_execution_history();

CREATE TABLE task_progress (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    business_key TEXT NOT NULL,
    data JSONB NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id,task_id,business_key),
    FOREIGN KEY(owner_id,task_id) REFERENCES task(owner_id,id)
);
