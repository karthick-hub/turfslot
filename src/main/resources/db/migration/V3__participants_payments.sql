-- V3: team-split payments.

ALTER TABLE bookings ADD COLUMN invite_code VARCHAR(12);
ALTER TABLE bookings ADD CONSTRAINT uq_bookings_invite UNIQUE (invite_code);

CREATE TABLE booking_participants (
    id           BIGSERIAL PRIMARY KEY,
    booking_id   BIGINT        NOT NULL REFERENCES bookings(id),
    user_id      BIGINT        NOT NULL REFERENCES users(id),
    share_amount NUMERIC(10,2) NOT NULL CHECK (share_amount > 0),
    status       VARCHAR(20)   NOT NULL,          -- JOINED, PAID (DROPPED in Week 4)
    joined_at    TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_participant UNIQUE (booking_id, user_id)
);

CREATE TABLE payments (
    id              BIGSERIAL PRIMARY KEY,
    booking_id      BIGINT        NOT NULL REFERENCES bookings(id),
    participant_id  BIGINT        NOT NULL REFERENCES booking_participants(id),
    user_id         BIGINT        NOT NULL REFERENCES users(id),
    type            VARCHAR(10)   NOT NULL,       -- SHARE, COVER
    amount          NUMERIC(10,2) NOT NULL CHECK (amount > 0),
    status          VARCHAR(20)   NOT NULL,       -- PENDING, SUCCESS, FAILED, REFUND_PENDING
    idempotency_key VARCHAR(64)   NOT NULL,
    gateway_ref     VARCHAR(64),
    failure_reason  VARCHAR(200),
    created_at      TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- Same user + same key = same payment, even if two identical requests arrive together.
    CONSTRAINT uq_payment_idempotency UNIQUE (user_id, idempotency_key)
);

CREATE INDEX idx_payments_booking_status ON payments(booking_id, status);
CREATE INDEX idx_payments_participant ON payments(participant_id);
