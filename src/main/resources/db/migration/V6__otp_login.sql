-- V6: phone OTP login. Users who sign up with OTP have no password.

ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;

CREATE TABLE otp_codes (
    id          BIGSERIAL PRIMARY KEY,
    phone       VARCHAR(15)  NOT NULL,
    code_hash   VARCHAR(64)  NOT NULL,          -- HMAC-SHA256 of the code; the code itself is never stored
    expires_at  TIMESTAMP    NOT NULL,
    attempts    INT          NOT NULL DEFAULT 0,
    consumed_at TIMESTAMP,                      -- set when used, or when a newer code replaces it
    created_at  TIMESTAMP    NOT NULL
);

CREATE INDEX idx_otp_phone_created ON otp_codes (phone, created_at);
