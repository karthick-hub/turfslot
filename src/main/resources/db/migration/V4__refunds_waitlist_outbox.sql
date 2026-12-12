-- V4: refund processing, waitlist + swaps, transactional outbox.

ALTER TABLE payments ADD COLUMN refund_amount NUMERIC(10,2);
ALTER TABLE payments ADD COLUMN refund_attempts INT NOT NULL DEFAULT 0;
ALTER TABLE payments ADD COLUMN next_refund_at TIMESTAMP;
ALTER TABLE payments ADD COLUMN refund_ref VARCHAR(64);
CREATE INDEX idx_payments_refund_due ON payments(status, next_refund_at);

-- A waitlisted player promoted to replace a paid player who wants out.
ALTER TABLE booking_participants ADD COLUMN replaces_participant_id BIGINT REFERENCES booking_participants(id);
ALTER TABLE booking_participants ADD COLUMN offer_expires_at TIMESTAMP;

CREATE TABLE waitlist_entries (
    id         BIGSERIAL PRIMARY KEY,
    booking_id BIGINT      NOT NULL REFERENCES bookings(id),
    user_id    BIGINT      NOT NULL REFERENCES users(id),
    status     VARCHAR(20) NOT NULL,           -- WAITING, PROMOTED
    created_at TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_waitlist UNIQUE (booking_id, user_id)
);
CREATE INDEX idx_waitlist_booking_status ON waitlist_entries(booking_id, status, created_at);

-- Written in the SAME transaction as the business change; a relay publishes them afterwards.
CREATE TABLE outbox_events (
    id                BIGSERIAL PRIMARY KEY,
    event_type        VARCHAR(40)   NOT NULL,
    recipient_user_id BIGINT        NOT NULL,
    booking_id        BIGINT,
    message           VARCHAR(500)  NOT NULL,
    created_at        TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at      TIMESTAMP,
    attempts          INT           NOT NULL DEFAULT 0
);
CREATE INDEX idx_outbox_unpublished ON outbox_events(published_at, id);
