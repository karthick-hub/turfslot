-- V5: append-only audit trail. The app only ever INSERTs here (no update/delete code exists).
-- In production, also REVOKE UPDATE, DELETE on audit_log from the app's DB user.

CREATE TABLE audit_log (
    id          BIGSERIAL PRIMARY KEY,
    actor_id    BIGINT,                 -- NULL = system (a scheduled job)
    action      VARCHAR(40)  NOT NULL,
    entity_type VARCHAR(20)  NOT NULL,  -- BOOKING, PAYMENT, PARTICIPANT
    entity_id   BIGINT       NOT NULL,
    details     VARCHAR(500),
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_audit_entity ON audit_log(entity_type, entity_id, id);
