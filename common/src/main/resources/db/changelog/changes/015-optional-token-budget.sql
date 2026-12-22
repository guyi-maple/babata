--liquibase formatted sql

--changeset babata:015-optional-token-budget dbms:postgresql
-- 已冻结的运行和检查点保留原预算，新运行未指定时以 NULL 表示不限额。
ALTER TABLE task_run ALTER COLUMN token_budget DROP DEFAULT, ALTER COLUMN token_budget DROP NOT NULL;
ALTER TABLE checkpoint ALTER COLUMN token_budget DROP DEFAULT, ALTER COLUMN token_budget DROP NOT NULL;
