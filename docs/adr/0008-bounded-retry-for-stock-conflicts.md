# 8. Bounded retry for stock conflicts in create and adjust commands

Date: 2026-11-30 · Status: accepted · Amends [0004](0004-optimistic-locking.md)

## Context

[ADR 0004](0004-optimistic-locking.md) answers every optimistic-lock conflict with a 409 and leaves the
retry to the person. For most conflicts that is right: an edit, a decision or a cancellation was made on
data the person looked at, and replaying it against newer data could do something they did not intend.

Three commands are different. Creating an order, receiving a purchase and adjusting stock carry only what
the person asked for (customer, products, quantities, a reason), not a copy of a row they read. Their only
contested row is the product's stock, which every sale and delivery changes. When two sales of the same
product commit at the same moment, one of them gets a 409 although nothing about the request is wrong;
with a busy product this happens regularly, and the person simply sends the same form again.

## Decision

- [`ConflictRetry`](../../src/main/java/com/araskos/ecommerce/common/ConflictRetry.java) runs a command in
  its own transaction and, when it fails with an optimistic-lock conflict, runs the whole command again at
  most twice, after a short growing pause with jitter (about 25-50 ms, then 50-75 ms).
- It is used for exactly three entry points: `POST /api/orders`, `POST /api/purchases` and
  `POST /api/stock/adjustments` (the controllers wrap the service call).
- Every attempt is a new transaction with a new persistence context, so stock, products, prices and the
  approval rules are read again and every check (enough stock, approval thresholds, removed products) runs
  again. A failed attempt rolls back completely: no order, purchase, movement, approval request or audit
  entry is left behind.
- When called inside an existing transaction it does not retry, because a repeat would reuse that
  transaction's outdated rows; the outer caller decides.
- After the third failed attempt the conflict is thrown as before and the client gets the same 409.

## Consequences

- A single collision on a stock row no longer reaches the user; a persistent one still does, after at most
  about 150 ms of extra waiting.
- A repeated order can see a different price or stock level than the first attempt, exactly as if the person
  had sent the form a moment later. This is the behaviour they get today by pressing the button again.
- Edits, approvals, cancellations and completions keep the 409 of ADR 0004.
- [`ConflictRetryTests`](../../src/test/java/com/araskos/ecommerce/ConflictRetryTests.java) make another
  connection change the stock row right after the command read it: one conflict is absorbed, a persistent
  one ends in a 409 with nothing saved.

## Alternatives considered

- **Pessimistic lock on the stock rows** (`SELECT ... FOR UPDATE`). Removes the conflict but serialises
  every sale of a product behind the slowest one and needs a fixed lock order across products to avoid
  deadlocks.
- **Atomic SQL updates** (`quantity = quantity - n where quantity >= n`). Would avoid the version check for
  the quantity, but the movement log stores the quantity after each change and the entity model would need
  a second write path.
- **Retry in the browser.** Repeats the whole HTTP round trip and needs the same safety rules in a second
  place.
