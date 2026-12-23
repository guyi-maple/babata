--liquibase formatted sql

--changeset test:legacy-models dbms:postgresql
INSERT INTO model_provider(id, owner_id, name, base_url, api_key_ciphertext, version)
VALUES (401, 101, 'legacy', 'https://example.org/v1', 'opaque-test-ciphertext', 3);
INSERT INTO model_profile(id, owner_id, provider_id, name, model_name, enabled, version)
VALUES (501, 101, 401, 'first', 'model-a', true, 4),
       (502, 101, 401, 'second', 'model-b', false, 1);
INSERT INTO agent_definition(id, owner_id, name, kind) VALUES (601, 101, 'agent', 'CHAT_CLIENT');
INSERT INTO agent_version(id, owner_id, agent_id, version_no, kind, model_profile_id, instructions, capability_refs)
VALUES (701, 101, 601, 1, 'CHAT_CLIENT', 501, 'keep', '[]');
INSERT INTO agent_draft(id, owner_id, agent_id, model_profile_id, instructions, capability_refs)
VALUES (702, 101, 601, 502, 'draft', '[]');
INSERT INTO conversation(id, owner_id, agent_id, agent_version_id, title)
VALUES (801, 101, 601, 701, 'history');
