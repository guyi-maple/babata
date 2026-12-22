--liquibase formatted sql

--changeset babata:014-builtins dbms:postgresql
-- 内置工具无需授权，调用仍按账户和能力记录，历史授权关联保持不变。
ALTER TABLE capability_invocation ALTER COLUMN grant_id DROP NOT NULL;
