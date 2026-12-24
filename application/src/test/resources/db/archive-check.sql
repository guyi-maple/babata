--liquibase formatted sql

--changeset test:archive-check dbms:postgresql
--preconditions onFail:HALT
--precondition-sql-check expectedResult:1 SELECT count(*) FROM task_archive_entry WHERE task_id=202 AND owner_id=101 AND data->>'receipt'='saved' AND data->>'status'='PENDING'
--precondition-sql-check expectedResult:1 SELECT count(*) FROM task WHERE id=202 AND state='PAUSED' AND policy_snapshot @> '{"original":true,"retired":true}'
--precondition-sql-check expectedResult:1 SELECT count(*) FROM task_trigger WHERE id=401 AND NOT enabled AND timezone='UTC'
--precondition-sql-check expectedResult:1 SELECT count(*) FROM task WHERE id=201 AND state='ACTIVE'
SELECT 1;
