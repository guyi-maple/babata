--liquibase formatted sql

--changeset babata:003-agent-type dbms:postgresql
ALTER TABLE agent ADD COLUMN IF NOT EXISTS type VARCHAR(255);

--rollback ALTER TABLE agent DROP COLUMN type;
