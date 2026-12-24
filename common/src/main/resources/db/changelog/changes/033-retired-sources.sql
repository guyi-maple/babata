--liquibase formatted sql

--changeset babata:033-retired-sources dbms:postgresql
-- 仅隔离已下线来源。保留历史正文、回执和原定时表达式，不继承旧审批。
CREATE VIEW task_archive_entry AS
SELECT id, owner_id, task_id, create_at, update_at,
       jsonb_build_object('externalId',external_id,'threadId',thread_id,'kind',kind,
         'body',body,'evidence',evidence,'draft',draft,'status',status,'receipt',receipt,
         'runId',run_id::text,'version',version,'contactDay',contact_day) AS data
FROM recruitment_item;

UPDATE task_trigger SET enabled=false, version=version+1, update_at=now()
WHERE enabled AND task_id IN (SELECT id FROM task WHERE executor_ref='recruitment'
    UNION SELECT task_id FROM recruitment_plan);
UPDATE task SET state=CASE WHEN state='ACTIVE' THEN 'PAUSED' ELSE state END,
    policy_snapshot=policy_snapshot || '{"retired":true}'::jsonb, version=version+1, update_at=now()
WHERE executor_ref='recruitment' OR id IN (SELECT task_id FROM recruitment_plan);
UPDATE recruitment_plan SET stopped=true,version=version+1,update_at=now() WHERE NOT stopped;
