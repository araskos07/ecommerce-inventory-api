# 5. Sign-in lock and request limit counters in PostgreSQL

Date: 2026-11-30 · Status: accepted

## Context

The sign-in lock (5 failures per email and address, 20 per address, 15 minutes) and the request limit
(300 API calls per address and minute) were counted in memory. A restart cleared every lock, and with
more than one instance each instance counted on its own, so an attacker spreading guesses over instances
got the limit once per instance. Every refused attempt during a lock also added a row to
`sign_in_attempts`, so hammering a locked account grew the table without bound, and all rows were kept
for 90 days.

## Decision

- Counters live in the `auth_throttle` table (V8), one row per key: `login:<email>|<ip>`,
  `login-ip:<ip>` and `rate:<ip>`, with the count and the start of its window in UTC. No new
  infrastructure: the application already depends on PostgreSQL, and Redis would be a second service to
  run and secure.
- Taking a sign-in attempt is atomic across instances: in one short transaction of its own the row is
  created if missing (`INSERT ... ON CONFLICT DO NOTHING`), locked (`SELECT ... FOR UPDATE`) and
  updated. Parallel attempts for one key wait for each other, so no more than the limit get through.
  The transaction commits at once, independent of the sign-in, and the sign-in itself runs in a
  separate transaction afterwards, so one sign-in never holds two database connections.
  The same SQL runs on PostgreSQL and on the H2 database used by most tests.
- The request limit uses fixed windows aligned to the minute, so every instance counts in the same
  window. To keep it cheap, only `/api/` calls are counted (no static files, no health check), and each
  instance adds its local count to the shared row in batches: on a client's first call in a window,
  then every twentieth of the limit or every five seconds. If the database cannot be reached the local
  count decides, so the API keeps working.
- Attempts refused while a key is locked are kept as one `LOCKED` row per key, lock window and account
  (`lock_window`, a hash of the three, unique; emails without an account share one row), whose
  `attempt_count` grows and whose time is the latest attempt. An address lock refusing attempts at real
  accounts thus files them under those accounts, with their 90-day retention. The security page shows the number and counts it in the failed sign-ins of the last day.
- Retention: failed attempts that name no account are removed after 30 days, every other attempt after
  90, counters a day after their window. Indexes on `(ip_address, created_datetime)` and
  `(lower(email), created_datetime)` serve lookups by address and by email.
- The nightly clean-up holds a ShedLock row (`shedlock` table, database clock) so only one instance runs
  it.

## Consequences

- A lock survives restarts and deploys and applies on every instance; tests prove it with a second
  application context on the same database, also on PostgreSQL.
- A sign-in now costs a few small extra statements; it is a rare request.
- With several instances, a client can exceed the request limit by up to one batch per instance, and a
  restart forgets at most the last unsent batch.
- `LoginThrottle` and `RateLimiter` work on a `CounterStore` interface; unit tests use the in-memory
  implementation.
