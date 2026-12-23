--liquibase formatted sql

--changeset babata:025-step-clock dbms:postgresql
ALTER TABLE task_step ALTER COLUMN due_at SET DEFAULT statement_timestamp();
