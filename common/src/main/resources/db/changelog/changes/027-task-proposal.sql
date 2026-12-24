--liquibase formatted sql

--changeset babata:027-task-proposal dbms:postgresql
-- 会话服务传入已核验的来源标识，任务服务不读取会话表。旧任务无需补建提案。
CREATE TABLE task_proposal (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    conversation_id BIGINT NOT NULL CHECK (conversation_id > 0),
    message_id BIGINT NOT NULL CHECK (message_id > 0),
    revision BIGINT NOT NULL CHECK (revision > 0),
    content JSONB NOT NULL,
    digest VARCHAR(64) NOT NULL CHECK (length(digest) = 64),
    task_id BIGINT,
    submitted_at TIMESTAMPTZ,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id,conversation_id,message_id),
    UNIQUE(owner_id,task_id),
    FOREIGN KEY(owner_id,task_id) REFERENCES task(owner_id,id),
    CHECK ((task_id IS NULL) = (submitted_at IS NULL))
);
