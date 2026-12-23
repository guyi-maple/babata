--liquibase formatted sql

--changeset babata:023-model-connectors dbms:postgresql
-- 保留原模型主键及草稿、发布版本的账户外键。初始修订与原模型同号。
ALTER TABLE model_profile RENAME TO model_connector;
ALTER TABLE model_connector ADD COLUMN revision_id BIGINT;
CREATE TABLE model_connector_revision (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    connector_id BIGINT NOT NULL,
    base_url TEXT NOT NULL,
    api_key_ciphertext TEXT,
    model_key VARCHAR(200) NOT NULL,
    temperature DOUBLE PRECISION CHECK (temperature BETWEEN 0 AND 2),
    max_tokens INTEGER CHECK (max_tokens > 0),
    timeout_seconds INTEGER NOT NULL CHECK (timeout_seconds BETWEEN 1 AND 300),
    legacy_provider_id BIGINT,
    legacy_provider_version BIGINT,
    legacy_profile_version BIGINT,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (owner_id, connector_id, id),
    FOREIGN KEY (owner_id, connector_id) REFERENCES model_connector(owner_id, id)
);
INSERT INTO model_connector_revision
    (id, owner_id, connector_id, base_url, api_key_ciphertext, model_key, temperature,
     max_tokens, timeout_seconds, legacy_provider_id, legacy_provider_version, legacy_profile_version)
SELECT m.id, m.owner_id, m.id, p.base_url, p.api_key_ciphertext, m.model_name, m.temperature,
       m.max_tokens, m.timeout_seconds, p.id, p.version, m.version
FROM model_connector m JOIN model_provider p ON (p.owner_id, p.id) = (m.owner_id, m.provider_id);

UPDATE model_connector m SET revision_id = m.id, enabled = m.enabled AND p.enabled
FROM model_provider p WHERE (p.owner_id, p.id) = (m.owner_id, m.provider_id);
ALTER TABLE model_connector
    DROP COLUMN provider_id, DROP COLUMN model_name, DROP COLUMN temperature,
    DROP COLUMN max_tokens, DROP COLUMN timeout_seconds,
    ADD FOREIGN KEY (owner_id, id, revision_id) REFERENCES model_connector_revision(owner_id, connector_id, id);
-- 未配置模型的旧提供商仍保留，供升级核对。
ALTER TABLE model_provider RENAME TO legacy_model_provider;
ALTER TABLE agent_draft RENAME COLUMN model_profile_id TO model_connector_id;
ALTER TABLE agent_version RENAME COLUMN model_profile_id TO model_connector_id;
ALTER TABLE agent_version ADD COLUMN model_revision_id BIGINT;
-- 仅在本次迁移的排他锁内回填，原业务配置保持不变。
ALTER TABLE agent_version DISABLE TRIGGER immutable_agent_version;
UPDATE agent_version SET model_revision_id = model_connector_id;
ALTER TABLE agent_version ENABLE TRIGGER immutable_agent_version;
ALTER TABLE agent_version ALTER COLUMN model_revision_id SET NOT NULL,
    ADD FOREIGN KEY (owner_id, model_connector_id, model_revision_id)
    REFERENCES model_connector_revision(owner_id, connector_id, id);
