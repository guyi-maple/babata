--liquibase formatted sql

--changeset babata:021-device-tools dbms:postgresql
ALTER TABLE device_capability DROP CONSTRAINT device_capability_device_id_key,
    ALTER COLUMN scope DROP DEFAULT,
    ADD UNIQUE (device_id, scope);
DELETE FROM device_capability WHERE NOT declared AND grant_id IS NULL;
