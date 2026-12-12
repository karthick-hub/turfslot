# TurfSlot 🏏

Turf booking with **team-split payments**: a booking is confirmed only when enough players have paid their share.

**Live demo:** https://turfslot-no7m.onrender.com (log in as a demo player, password `password123`; open a second tab as a friend). Free hosting: the first visit after a quiet spell takes about a minute to wake up.

[![CI](https://github.com/karthick-hub/turfslot/actions/workflows/ci.yml/badge.svg)](https://github.com/karthick-hub/turfslot/actions/workflows/ci.yml)

## Status
- [x] **Week 1:** auth (JWT), turfs, slots, Flyway schema, global error handling, tests
- [x] **Week 2:** booking state machine, 15-min hold, expiry job, 20-thread concurrency test
- [x] **Week 3:** invite codes, split payments, captain cover, idempotency keys, auto-confirm, refund marking
- [x] **Week 4:** refund job with backoff, cancellation policy, waitlist + paid-player swaps, transactional outbox (RabbitMQ publisher pending Docker)
- [x] Week 5: token-bucket rate limiting (memory + Redis Lua), reconciliation job, audit log, peak pricing
- [x] Week 6: Dockerfile, docker compose (Postgres, Redis, RabbitMQ), GitHub Actions CI, k6 load script

Full explanation: [docs/TurfSlot-Complete-Guide.pdf](docs/TurfSlot-Complete-Guide.pdf). Tests: 78, all passing, on real PostgreSQL 16 + Redis 7 via Testcontainers (Docker needed).

**Interview prep:** [docs/TurfSlot-Interview-QA.pdf](docs/TurfSlot-Interview-QA.pdf), 72 questions with answers, from the pitch to concurrency, payments, security, SQL and HR.

## Run locally
```bash
mvn spring-boot:run                                         # H2 in-memory (no setup)
docker compose up -d && mvn spring-boot:run -Dspring-boot.run.profiles=postgres   # real Postgres
mvn test
```
Swagger UI: http://localhost:8080/swagger-ui.html

## API (Week 1)
| Method | Path | Who |
|---|---|---|
| POST | /api/auth/register, /api/auth/login | public |
| GET | /api/turfs, /api/turfs/{id} | public |
| POST/PUT/DELETE | /api/turfs, /api/turfs/{id} | TURF_OWNER (own turfs only) |
| GET | /api/turfs/{id}/slots?date=YYYY-MM-DD | public |
| POST | /api/turfs/{id}/slots, .../{slotId}/block, .../unblock | TURF_OWNER |

## Design decisions
- **PostgreSQL over MongoDB:** slots and bookings need transactions and UNIQUE constraints to stop double-booking.
- **Flyway owns the schema** (`ddl-auto: validate`), so every change is versioned and reviewable.
- **Two layers against duplicate slots:** a friendly overlap check in the service, plus a DB UNIQUE constraint for races.
- **`@Version` on Slot:** optimistic locking, so concurrent updates return 409 instead of silently overwriting.
- **Stateless JWT:** no session store, so it scales horizontally. Trade-off: a token can't be revoked early, so expiry is short.
- **Ownership checked in the service layer**, and slot IDs are validated against the turf in the URL (prevents IDOR).
- **Double-booking guard = atomic conditional UPDATE** (`UPDATE slots SET status='HELD' WHERE id=? AND status='AVAILABLE'`). The DB row lock lets exactly one request win; tested with 20 concurrent threads → 1 success, 19 × 409.
- **State machine in the enum** (`BookingStatus`): every allowed transition in one place; invalid moves return 409.
- **Hold expiry job** uses `fixedDelay` (runs never overlap), one transaction per booking, and is idempotent. Slot release can be up to 30s late, which is acceptable here.
- **Injected `Clock` (IST)** so tests control time and slot times don't depend on the server's timezone.
- **Payment = TX1 reserve → gateway call (no lock held) → TX2 finalize.** A slow gateway never holds a DB lock or connection.
- **Pessimistic lock (`SELECT FOR UPDATE`) on the booking for money operations**, optimistic/atomic updates for slots. Money races must never lose; per-booking contention is tiny.
- **PENDING counts as reserved**, and the last payer pays only the remainder, so the total collected never exceeds the turf price (tested: last share + captain cover racing).
- **Idempotency-Key header** + `UNIQUE(user_id, idempotency_key)`: double taps and retries replay the first result (tested with 10 concurrent identical requests → 1 payment row).
- **Gateway timeout ≠ failure.** The payment stays PENDING and blocks a second charge until reconciliation (Week 5) learns the real outcome.
- **Money taken after the hold expired → REFUND_PENDING**, never silently kept.
- **Transactional outbox:** notifications are rows written in the same transaction as the booking change, then a relay publishes them (at-least-once). No "cancelled but nobody told" or "told about a rollback".
- **Refunds retry with exponential backoff** (1, 2, 4, 8 min), then REFUND_FAILED for manual review. Refund calls are idempotent on paymentId, so retrying is safe.
- **Cancellation policy as a pure function** (≥24h 100%, 6–24h 50%, <6h 0%), unit-tested at the boundaries.
- **Paid-player swap:** on a confirmed game a player can leave only if a waitlisted player pays the same amount within 10 minutes; then the leaver is refunded in full. The turf is never left unpaid.
- **Background jobs are disabled in tests** and called directly, so a job can never change data under an assertion.
- **One error format** (`ApiError`) for every failure. Stack traces are logged, never returned.

## Verified on the real stack (Docker)
`docker compose up --build` starts PostgreSQL 16, Redis 7, RabbitMQ and the app (profiles `postgres,demo`). Checked by hand on that stack:
- Flyway applied all 5 migrations to PostgreSQL; demo data seeded
- Hold → join → pay → double tap (same Idempotency-Key replayed, one payment row) → CONFIRMED
- 20 parallel holds on one slot: 1×201, 19×409, exactly one booking row in Postgres
- Login rate limit through Redis: 10×401 then 429; buckets visible as `rl:*` keys

**k6 load test** (`load-test/booking-rush.js`, 200 virtual users on one slot, run via the `grafana/k6` Docker image):

| Metric | Result |
|---|---|
| Bookings created | **1** |
| 409 conflicts | 199 |
| Unexpected responses | **0** |
| p95 latency (all requests) | 557 ms |
| p95 latency (successful requests) | 84 ms |

App UI: http://localhost:8080 (demo players 9000000001–9000000005, password `password123`).

## Tests
`.\mvnw.cmd test` runs all 89 tests against throwaway **PostgreSQL 16** and **Redis 7** containers (Testcontainers), so Docker must be running. CI does the same on GitHub's runners.
No Docker? Override the datasource to H2 (see the comment in `src/test/resources/application.properties`); the Redis test needs Docker either way.
