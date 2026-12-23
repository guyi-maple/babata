--liquibase formatted sql

--changeset babata:016-provider-api-key dbms:postgresql
-- 历史别名无法还原密钥，保留提供方及模型关联，等待用户补录。
ALTER TABLE model_provider ADD COLUMN api_key_ciphertext TEXT;
ALTER TABLE model_provider ALTER COLUMN secret_ref DROP NOT NULL;

--rollback ALTER TABLE model_provider DROP COLUMN api_key_ciphertext;
