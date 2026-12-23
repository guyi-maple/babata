--liquibase formatted sql

--changeset babata:022-device-sites dbms:postgresql
ALTER TABLE device
    ADD COLUMN allowed_sites JSONB,
    ADD COLUMN sites_locked BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN pending_sites JSONB,
    ADD COLUMN site_update_id TEXT,
    ADD COLUMN site_sent_at TIMESTAMPTZ,
    ADD COLUMN site_error BOOLEAN NOT NULL DEFAULT FALSE;
