--liquibase formatted sql

--changeset babata:018-meetings dbms:postgresql
ALTER TABLE device_capability ADD COLUMN scope TEXT NOT NULL DEFAULT 'browser.recruitment.mock@1';

CREATE TABLE meeting_record (
 id BIGINT PRIMARY KEY, owner_id BIGINT NOT NULL, device_id BIGINT NOT NULL,
 task_id BIGINT NOT NULL UNIQUE, run_id BIGINT NOT NULL UNIQUE, publication_id BIGINT UNIQUE,
 phase TEXT NOT NULL, participants TEXT NOT NULL, live BOOLEAN NOT NULL, retention_until TIMESTAMPTZ NOT NULL,
 started_at TIMESTAMPTZ, ended_at TIMESTAMPTZ, due_at TIMESTAMPTZ NOT NULL,
 segments JSONB NOT NULL, notes TEXT, target TEXT, business_key TEXT UNIQUE,
 document_id TEXT, url TEXT, operation TEXT, version BIGINT NOT NULL,
 create_at TIMESTAMPTZ NOT NULL, update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(owner_id,id), FOREIGN KEY(owner_id,device_id) REFERENCES device(owner_id,id),
 FOREIGN KEY(owner_id,task_id) REFERENCES task(owner_id,id),
 FOREIGN KEY(owner_id,run_id) REFERENCES task_run(owner_id,id),
 FOREIGN KEY(owner_id,publication_id) REFERENCES task_run(owner_id,id)
);
CREATE INDEX meeting_due ON meeting_record(phase,due_at);

CREATE TABLE artifact (
 id BIGINT PRIMARY KEY, owner_id BIGINT NOT NULL, meeting_id BIGINT NOT NULL UNIQUE,
 object_key TEXT NOT NULL UNIQUE, size_bytes BIGINT NOT NULL, sha256 TEXT NOT NULL,
 status TEXT NOT NULL, mime_type TEXT NOT NULL, retention_until TIMESTAMPTZ NOT NULL,
 cleanup_at TIMESTAMPTZ, version BIGINT NOT NULL,
 create_at TIMESTAMPTZ NOT NULL, update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 FOREIGN KEY(owner_id,meeting_id) REFERENCES meeting_record(owner_id,id)
);
CREATE INDEX artifact_cleanup ON artifact(cleanup_at);
