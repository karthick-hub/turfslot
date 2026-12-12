-- V1: users, turfs, slots. Booking/payment tables come in Week 2-3 as new migrations.
-- Never edit a migration after it is applied; add V2, V3 ... instead.

CREATE TABLE users (
    id            BIGSERIAL PRIMARY KEY,
    name          VARCHAR(100) NOT NULL,
    phone         VARCHAR(15)  NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL,          -- PLAYER, TURF_OWNER, ADMIN
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE turfs (
    id                  BIGSERIAL PRIMARY KEY,
    owner_id            BIGINT        NOT NULL REFERENCES users(id),
    name                VARCHAR(120)  NOT NULL,
    location            VARCHAR(200)  NOT NULL,
    base_price_per_hour NUMERIC(10,2) NOT NULL CHECK (base_price_per_hour > 0),
    active              BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_turfs_owner ON turfs(owner_id);

CREATE TABLE slots (
    id         BIGSERIAL PRIMARY KEY,
    turf_id    BIGINT        NOT NULL REFERENCES turfs(id),
    slot_date  DATE          NOT NULL,
    start_time TIME          NOT NULL,
    end_time   TIME          NOT NULL,
    price      NUMERIC(10,2) NOT NULL CHECK (price > 0),
    status     VARCHAR(20)   NOT NULL,            -- AVAILABLE, HELD, BOOKED, BLOCKED
    version    BIGINT        NOT NULL DEFAULT 0,  -- optimistic locking (@Version)
    CONSTRAINT chk_slot_time CHECK (end_time > start_time),
    -- last line of defence against duplicate slots, even if app logic has a bug
    CONSTRAINT uq_slot_turf_date_start UNIQUE (turf_id, slot_date, start_time)
);

CREATE INDEX idx_slots_turf_date ON slots(turf_id, slot_date);
