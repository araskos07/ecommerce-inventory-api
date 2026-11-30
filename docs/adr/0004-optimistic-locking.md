# 4. Optimistic locking with row versions, targeted row locks for invariants

Date: 2026-11-30 · Status: accepted

## Context

Several people work on the same records at once: a warehouse user adjusts stock while a sale takes it, two
managers decide on the same approval request, the owner resets a password while that user signs in, a
manager uploads a product photo while another changes the price. JPA writes the whole entity on flush, so
without concurrency control the later writer puts back values it read before the other change
(lost update): stock credited twice, a reset password restored by a concurrent sign-in, a price change
undone by a photo upload.

A few rules span several rows and cannot be protected by a version on one row: "the shop always keeps at
least one owner" and "a category is never moved under one of its own descendants".

## Decision

- **Version columns on every row that is changed concurrently**, mapped with JPA `@Version`:
  - `stocks.version` since the first schema
    ([`V1__initial_schema.sql`](../../src/main/resources/db/migration/V1__initial_schema.sql),
    [`Stock`](../../src/main/java/com/araskos/ecommerce/stock/Stock.java));
  - `approval_requests.version`
    ([`V4__decision_safety_and_notification_kind.sql`](../../src/main/resources/db/migration/V4__decision_safety_and_notification_kind.sql),
    [`ApprovalRequest`](../../src/main/java/com/araskos/ecommerce/approval/ApprovalRequest.java)), so two
    deciders cannot both approve, and the approved action rolls back with the losing decision;
  - `users`, `orders` and `products`
    ([`V6__row_versions.sql`](../../src/main/resources/db/migration/V6__row_versions.sql),
    [`User`](../../src/main/java/com/araskos/ecommerce/user/User.java),
    [`Order`](../../src/main/java/com/araskos/ecommerce/order/Order.java),
    [`Product`](../../src/main/java/com/araskos/ecommerce/product/Product.java)).
- **A conflict is a 409 for the client**, not a retry on the server.
  [`GlobalExceptionHandler`](../../src/main/java/com/araskos/ecommerce/common/GlobalExceptionHandler.java)
  maps `ObjectOptimisticLockingFailureException` to "Someone else changed this at the same time. Reload and
  try again." The user decides again with fresh data; for stock and money that is safer than replaying.
- **Writes that must not touch the rest of a row** use a conditional update instead of saving the entity.
  Sign-in stores only `last_login_at`, and only while the account still has the version that was checked
  (`UserRepository.recordLogin`, called from
  [`AuthService`](../../src/main/java/com/araskos/ecommerce/auth/AuthService.java)); a concurrent password
  reset or role change therefore makes the sign-in fail instead of being reverted by it.
- **Version bumps for state the row does not hold.** Filing a cancellation request on an order forces an
  increment of the order's version (`OPTIMISTIC_FORCE_INCREMENT` in
  [`OrderService.requestCancel`](../../src/main/java/com/araskos/ecommerce/order/OrderService.java)), so a
  completion running at the same moment fails instead of leaving a completed order with an open request.
- **Pessimistic row locks only where an invariant spans rows**, taken at the start of the transaction and
  in a fixed order:
  - Last owner: [`StaffService.ensureAnotherOwner`](../../src/main/java/com/araskos/ecommerce/staff/StaffService.java)
    locks all active owner rows (`UserRepository.lockActiveByRole`, `PESSIMISTIC_WRITE`) before counting
    them. Two owners demoting or deactivating each other then run one after the other, and the second sees
    the first one's result.
  - Category moves: [`CategoryService.update`](../../src/main/java/com/araskos/ecommerce/category/CategoryService.java)
    locks all active categories (`CategoryRepository.lockAllActive`) before walking up from the new parent,
    so two crossing moves cannot both pass the loop check.
  - Lock order: the account row is written before session rows in sign-in, password change, reset and
    deactivation, so these paths cannot deadlock each other.
- Database constraints remain the last line: stock quantity has a non-negative check, and the partial
  unique index `ux_approvals_pending` allows one pending request per action and record.

## Consequences

- No lost updates on stock, orders, products, accounts or approvals; the concurrency regression tests
  ([`ConcurrencyRegressionTests`](../../src/test/java/com/araskos/ecommerce/ConcurrencyRegressionTests.java),
  [`PostgresIntegrationTests`](../../src/test/java/com/araskos/ecommerce/PostgresIntegrationTests.java))
  fail when a version or lock is removed.
- Under contention a user sometimes sees a 409 and has to reload. The interface shows the message; nothing
  retries automatically.
- The pessimistic locks serialise owner role changes and category moves. Both are rare owner or manager
  actions on small tables, so the cost is negligible; the same approach would not suit hot paths.
- Every new entity that people edit concurrently needs a version column in a migration
  ([ADR 0003](0003-flyway-owns-the-schema.md)) and `@Version` on the entity.

## Alternatives considered

- **Pessimistic locks everywhere** (`SELECT ... FOR UPDATE` on every read for update). Rejected: holds locks
  across user think time in multi-step flows, invites deadlocks, and reduces throughput on stock, the
  busiest table.
- **SERIALIZABLE isolation.** Would cover the multi-row invariants too, but turns many ordinary transactions
  into serialisation failures that all need retry logic, and H2 does not behave the same way in tests.
- **Automatic retry on conflict.** Rejected for business actions: replaying a stock change or a decision
  with data the user never saw can be wrong; a clear 409 is safer.
- **Database triggers or advisory locks for the invariants.** Would work, but move business rules out of
  the services and out of the H2 tests.
