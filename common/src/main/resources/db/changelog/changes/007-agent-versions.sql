--liquibase formatted sql

--changeset babata:007-agent-versions dbms:postgresql
CREATE TABLE agent_definition (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    name VARCHAR(100) NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    kind TEXT NOT NULL CHECK (kind='CHAT_CLIENT'),
    current_version_id BIGINT,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(owner_id, name),
    UNIQUE(owner_id, id)
);

CREATE TABLE agent_draft (
    id BIGINT PRIMARY KEY,
    agent_id BIGINT NOT NULL UNIQUE,
    owner_id BIGINT NOT NULL,
    model_profile_id BIGINT NOT NULL,
    instructions TEXT NOT NULL,
    capability_refs JSONB NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(owner_id, agent_id) REFERENCES agent_definition(owner_id, id),
    FOREIGN KEY(owner_id, model_profile_id) REFERENCES model_profile(owner_id, id)
);

CREATE TABLE agent_version (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    agent_id BIGINT NOT NULL,
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    kind TEXT NOT NULL CHECK (kind='CHAT_CLIENT'),
    model_profile_id BIGINT NOT NULL,
    instructions TEXT NOT NULL,
    capability_refs JSONB NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(agent_id, version_no),
    UNIQUE(owner_id, agent_id, id),
    FOREIGN KEY(owner_id, agent_id) REFERENCES agent_definition(owner_id, id),
    FOREIGN KEY(owner_id, model_profile_id) REFERENCES model_profile(owner_id, id)
);

ALTER TABLE agent_definition ADD FOREIGN KEY(owner_id, id, current_version_id)
    REFERENCES agent_version(owner_id, agent_id, id);

--changeset babata:007-version-guard dbms:postgresql splitStatements:false
CREATE FUNCTION reject_agent_version_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Published agent versions are immutable' USING ERRCODE = '23514';
END;
$$;

--changeset babata:007-version-trigger dbms:postgresql
CREATE TRIGGER immutable_agent_version BEFORE UPDATE OR DELETE ON agent_version
    FOR EACH ROW EXECUTE FUNCTION reject_agent_version_change();
