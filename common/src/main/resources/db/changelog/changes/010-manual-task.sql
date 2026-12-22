--liquibase formatted sql

--changeset babata:010-manual-task dbms:postgresql
-- 009 的运行没有手动输入，保留空摘要，禁止把旧记录当成新请求重放。
ALTER TABLE task_run ADD COLUMN request_hash VARCHAR(64);
ALTER TABLE task_run ADD UNIQUE(owner_id, id, plan_version);

CREATE TABLE task_trigger (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    type TEXT NOT NULL,
    schedule TEXT,
    timezone TEXT,
    next_fire_at TIMESTAMPTZ,
    enabled BOOLEAN NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id, task_id) REFERENCES task(owner_id, id)
);
CREATE UNIQUE INDEX task_manual_trigger ON task_trigger(task_id) WHERE type = 'MANUAL';
CREATE INDEX task_trigger_due ON task_trigger(enabled, next_fire_at);

CREATE TABLE task_step (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    logical_step_id TEXT NOT NULL,
    plan_version BIGINT NOT NULL,
    executor_ref TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('QUEUED','RUNNING','WAITING_EVENT','WAITING_USER',
        'RETRY_WAIT','CANCEL_REQUESTED','SUCCEEDED','FAILED','CANCELLED')),
    due_at TIMESTAMPTZ NOT NULL,
    priority INTEGER NOT NULL DEFAULT 0,
    lease_owner TEXT,
    lease_until TIMESTAMPTZ,
    fence_token BIGINT NOT NULL DEFAULT 0,
    attempt_no INTEGER NOT NULL DEFAULT 0,
    input JSONB NOT NULL,
    output JSONB,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id, run_id, plan_version) REFERENCES task_run(owner_id, id, plan_version),
    UNIQUE(run_id, plan_version, logical_step_id),
    UNIQUE(owner_id, run_id, id)
);
CREATE INDEX task_step_due ON task_step(status, due_at);

CREATE TABLE step_dependency (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    predecessor_id BIGINT NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (step_id <> predecessor_id),
    UNIQUE(step_id, predecessor_id),
    FOREIGN KEY(owner_id, run_id, step_id) REFERENCES task_step(owner_id, run_id, id),
    FOREIGN KEY(owner_id, run_id, predecessor_id) REFERENCES task_step(owner_id, run_id, id)
);

CREATE TABLE step_attempt (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    attempt_no INTEGER NOT NULL CHECK (attempt_no > 0),
    started_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ,
    status TEXT NOT NULL,
    error TEXT,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(step_id, attempt_no),
    FOREIGN KEY(owner_id, run_id, step_id) REFERENCES task_step(owner_id, run_id, id)
);

CREATE TABLE checkpoint (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    attempt_no INTEGER,
    framework_key TEXT,
    payload_ref TEXT NOT NULL,
    committed_at TIMESTAMPTZ NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id, run_id, step_id) REFERENCES task_step(owner_id, run_id, id),
    FOREIGN KEY(step_id, attempt_no) REFERENCES step_attempt(step_id, attempt_no)
);
CREATE INDEX checkpoint_latest ON checkpoint(run_id, step_id, committed_at DESC);

--changeset babata:010-execution-guard dbms:postgresql splitStatements:false
-- 即使使用脱管实体合并，历史运行的快照、请求身份和终态也不能被覆盖。
CREATE FUNCTION protect_execution_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Execution history is immutable' USING ERRCODE = '23514';
END;
$$;

--changeset babata:010-history-triggers dbms:postgresql
CREATE TRIGGER protect_run_history BEFORE UPDATE ON task_run FOR EACH ROW
    WHEN ((OLD.state IN ('SUCCEEDED','FAILED','CANCELLED') AND NEW.state <> OLD.state)
          OR NEW.version_snapshot IS DISTINCT FROM OLD.version_snapshot
          OR NEW.request_hash IS DISTINCT FROM OLD.request_hash
          OR (NEW.owner_id, NEW.task_id, NEW.trigger_key) <> (OLD.owner_id, OLD.task_id, OLD.trigger_key))
    EXECUTE FUNCTION protect_execution_history();

CREATE TRIGGER protect_step_history BEFORE UPDATE ON task_step FOR EACH ROW
    WHEN ((OLD.status IN ('SUCCEEDED','FAILED','CANCELLED') AND NEW.status <> OLD.status)
          OR NEW.input IS DISTINCT FROM OLD.input OR NEW.executor_ref <> OLD.executor_ref)
    EXECUTE FUNCTION protect_execution_history();
