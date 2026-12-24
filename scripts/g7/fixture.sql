INSERT INTO account(id,issuer,oidc_subject) VALUES(1,'issuer','a'),(2,'other','a');
INSERT INTO task(id,owner_id,objective,state,executor_ref,policy_snapshot)
VALUES(10,1,'first','ACTIVE','recruitment','{}'),(20,2,'second','ACTIVE','missing','{}');
INSERT INTO task_trigger(id,owner_id,task_id,type,enabled) VALUES(1,1,10,'MANUAL',true),(2,2,20,'MANUAL',true);
INSERT INTO task_progress(id,owner_id,task_id,business_key,data) VALUES(1,1,10,'same','{"n":1}'),(2,2,20,'same','{"n":2}');
INSERT INTO recruitment_item(id,create_at,owner_id,task_id,external_id,thread_id,kind,body,evidence,status,version,receipt)
VALUES(1,now(),1,10,'external','thread','test','body','proof','DONE',0,'receipt-1');
INSERT INTO task_run(id,owner_id,task_id,trigger_key,state,version_snapshot,deadline,plan_version)
VALUES(1,2,20,'once','WAITING_USER','{}',now(),1);
INSERT INTO device(id,create_at,owner_id,name,tag,expires_at,revoked,version) VALUES(1,now(),2,'device','test',now(),true,0);
INSERT INTO meeting_record(id,owner_id,device_id,task_id,run_id,phase,participants,live,retention_until,due_at,segments,version,create_at)
VALUES(1,2,1,20,1,'DONE','test',false,now()+interval '1 day',now(),'[]',0,now());
INSERT INTO artifact(id,owner_id,meeting_id,object_key,size_bytes,sha256,status,mime_type,retention_until,version,create_at)
VALUES(1,2,1,'private/sample',3,encode(sha256('abc'),'hex'),'READY','text/plain',now()+interval '1 day',0,now());
INSERT INTO gateway_publication(id,owner_id,ref,binding,enabled,remaining,revision) VALUES(1,2,'missing','old',true,1,1);
INSERT INTO gateway_call(id,owner_id,operation_key,ref,binding,revision,digest,payload,status,deadline,run_id)
VALUES(1,2,'original','missing','old',1,'old-hash','{}','UNKNOWN',now(),1);
INSERT INTO task_wait(id,owner_id,run_id,kind,correlation,phase,expires_at,payload_hash,decision)
VALUES(1,2,1,'APPROVAL','old','DONE',now(),'old-hash','APPROVE');
