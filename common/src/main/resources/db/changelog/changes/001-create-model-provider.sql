--liquibase formatted sql

--changeset babata:001-create-model-provider dbms:postgresql
CREATE TABLE model_provider (
    id        BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ,
    update_at TIMESTAMPTZ,
    code      VARCHAR(255),
    url       VARCHAR(255),
    api_key   VARCHAR(255),
    model     VARCHAR(255),
    api_type  VARCHAR(255)
);

--rollback DROP TABLE model_provider;
