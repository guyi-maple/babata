--liquibase formatted sql

--changeset babata:013-orchestration dbms:postgresql
CREATE TABLE plan_definition (
    id BIGINT PRIMARY KEY, owner_id BIGINT NOT NULL, task_id BIGINT NOT NULL UNIQUE,
    kind TEXT NOT NULL CHECK (kind IN ('workflows','teams')), name VARCHAR(100) NOT NULL,
    published INTEGER NOT NULL DEFAULT 0, version BIGINT NOT NULL DEFAULT 0, body JSONB NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(), update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id,task_id) REFERENCES task(owner_id,id),
    UNIQUE(owner_id,id), UNIQUE(owner_id,kind,name)
);
CREATE TABLE plan_version (
    id BIGINT PRIMARY KEY, owner_id BIGINT NOT NULL, definition_id BIGINT NOT NULL,
    grant_id BIGINT, FOREIGN KEY(owner_id,grant_id) REFERENCES permission_grant(owner_id,id),
    revision INTEGER NOT NULL CHECK (revision > 0), body JSONB NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(), update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id,definition_id) REFERENCES plan_definition(owner_id,id),
    UNIQUE(definition_id,revision)
);
CREATE TRIGGER immutable_plan BEFORE UPDATE OR DELETE ON plan_version
    FOR EACH ROW EXECUTE FUNCTION protect_execution_history();

ALTER TABLE task_run ADD COLUMN graph_ready BOOLEAN;
CREATE INDEX graph_wakeup ON task_run(update_at,id) WHERE graph_ready;
ALTER TABLE task_wait DROP CONSTRAINT task_wait_run_id_key;
ALTER TABLE task_wait ADD COLUMN step_id BIGINT,
    ADD FOREIGN KEY(owner_id,run_id,step_id) REFERENCES task_step(owner_id,run_id,id);
CREATE UNIQUE INDEX one_active_wait ON task_wait(run_id)
    WHERE phase IN ('PENDING','APPROVED','SUBSCRIBED','ACCEPTED','RECONCILE');
CREATE UNIQUE INDEX one_write_per_run ON task_wait(run_id) WHERE invocation_id IS NOT NULL;
CREATE INDEX wait_run ON task_wait(owner_id,run_id);
