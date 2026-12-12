-- V2: bookings. Participants and payments arrive in V3 (Week 3).

CREATE TABLE bookings (
    id              BIGSERIAL PRIMARY KEY,
    slot_id         BIGINT        NOT NULL REFERENCES slots(id),
    captain_id      BIGINT        NOT NULL REFERENCES users(id),
    status          VARCHAR(20)   NOT NULL,   -- HELD, CONFIRMED, COMPLETED, EXPIRED, CANCELLED
    total_amount    NUMERIC(10,2) NOT NULL CHECK (total_amount > 0),
    min_players     INT           NOT NULL,
    max_players     INT           NOT NULL,
    hold_expires_at TIMESTAMP     NOT NULL,
    created_at      TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version         BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_players CHECK (min_players >= 2 AND max_players >= min_players AND max_players <= 30)
);

CREATE INDEX idx_bookings_slot ON bookings(slot_id);
CREATE INDEX idx_bookings_captain_status ON bookings(captain_id, status);
-- The expiry job scans "HELD and hold_expires_at < now" every 30s; this index keeps that cheap.
CREATE INDEX idx_bookings_status_expiry ON bookings(status, hold_expires_at);
