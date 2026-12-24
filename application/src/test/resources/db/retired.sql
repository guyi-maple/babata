--liquibase formatted sql

--changeset test:legacy-source dbms:postgresql
INSERT INTO task(id,owner_id,objective,state,executor_ref,policy_snapshot)
VALUES (202,101,'旧来源','ACTIVE','recruitment','{"original":true}');
INSERT INTO task_trigger(id,owner_id,task_id,type,enabled,schedule,timezone,next_fire_at)
VALUES (401,101,202,'CRON',true,'0 0 0 * * *','UTC',now());
INSERT INTO recruitment_item(id,owner_id,task_id,external_id,thread_id,kind,body,evidence,status,receipt,version,create_at)
VALUES (501,101,202,'old','old','item','source','proof','PENDING','saved',0,now());
