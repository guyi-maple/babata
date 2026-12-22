--liquibase formatted sql

--changeset test:legacy-task dbms:postgresql
INSERT INTO account(id, issuer, oidc_subject) VALUES (101, 'test', 'old-owner');
INSERT INTO task(id, owner_id, objective, state, executor_ref, policy_snapshot)
VALUES (201, 101, '历史任务', 'ACTIVE', 'mock@1', '{}');
INSERT INTO task_run(id, owner_id, task_id, trigger_key, state, version_snapshot, deadline, plan_version)
VALUES (301, 101, 201, 'legacy', 'SUCCEEDED', '{"executor":"mock@1"}', now(), 1);
