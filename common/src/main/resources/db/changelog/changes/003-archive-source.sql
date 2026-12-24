-- 历史导入使用负号段，保留已有归档编号。未标记来源的旧记录不参与去重。
CREATE SEQUENCE archive_import_id AS bigint INCREMENT BY -1 START WITH -1;
ALTER TABLE task_archive_entry ADD COLUMN source_key text;
CREATE UNIQUE INDEX archive_source_key ON task_archive_entry(owner_id,task_id,source_key);
