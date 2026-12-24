--liquibase formatted sql

--changeset babata:028-babata dbms:postgresql
CREATE TABLE assistant_binding (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL UNIQUE REFERENCES account(id),
    connector_id BIGINT NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (owner_id,connector_id) REFERENCES agent_connector(owner_id,id)
);
ALTER TABLE conversation ADD COLUMN babata BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE message ADD COLUMN proposal_id BIGINT;
ALTER TABLE task_proposal ADD COLUMN rejected BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN run_id BIGINT,
    ADD CONSTRAINT proposal_decision CHECK (NOT rejected OR task_id IS NULL),
    ADD FOREIGN KEY (owner_id,run_id) REFERENCES task_run(owner_id,id);
