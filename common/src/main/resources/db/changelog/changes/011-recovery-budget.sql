--liquibase formatted sql

--changeset babata:011-recovery-budget dbms:postgresql
ALTER TABLE task_run ADD COLUMN token_budget BIGINT NOT NULL DEFAULT 131072 CHECK (token_budget > 0),
    ADD COLUMN reserved_tokens BIGINT NOT NULL DEFAULT 0 CHECK (reserved_tokens >= 0),
    ADD COLUMN used_tokens BIGINT NOT NULL DEFAULT 0 CHECK (used_tokens >= 0);
ALTER TABLE task_step ADD COLUMN reason TEXT, ADD COLUMN partial_text TEXT;
CREATE INDEX task_step_active ON task_step(lease_until, owner_id)
    WHERE status IN ('RUNNING','CANCEL_REQUESTED');
ALTER TABLE checkpoint ADD COLUMN framework_state TEXT, ADD COLUMN reason TEXT,
    ADD COLUMN plan_version BIGINT NOT NULL DEFAULT 1,
    ADD COLUMN reserved_tokens BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN used_tokens BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN token_budget BIGINT NOT NULL DEFAULT 131072,
    ADD COLUMN input_ref TEXT, ADD COLUMN output_ref TEXT;
CREATE INDEX checkpoint_framework ON checkpoint(owner_id, run_id, step_id, id DESC)
    WHERE framework_state IS NOT NULL;

-- 每次模型请求单独预留，未知实际用量时保留预留额以免重试透支。
CREATE TABLE usage_reservation (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    attempt_no INTEGER NOT NULL,
    call_no INTEGER NOT NULL CHECK (call_no > 0),
    reserved BIGINT NOT NULL CHECK (reserved > 0),
    actual BIGINT CHECK (actual >= 0),
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(step_id, attempt_no, call_no),
    FOREIGN KEY(owner_id,run_id,step_id) REFERENCES task_step(owner_id,run_id,id),
    FOREIGN KEY(step_id,attempt_no) REFERENCES step_attempt(step_id,attempt_no)
);

-- 只在领取短事务内串行检查全局容量，模型执行不持有此锁。
CREATE TABLE scheduler_gate (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO scheduler_gate(id) VALUES (1);
