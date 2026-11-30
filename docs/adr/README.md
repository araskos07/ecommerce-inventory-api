# Architecture decision records

Each record describes one decision: the situation that led to it, what was decided, what follows from it
and which alternatives were set aside. Records are not rewritten when a decision changes; a new record
replaces the old one and says so.

| # | Decision | Status |
|---|---|---|
| [0001](0001-stack-and-modular-monolith.md) | Stack and modular-monolith layout | accepted |
| [0002](0002-jwt-with-server-side-sessions.md) | Stateless JWT with server-side session rows | accepted |
| [0003](0003-flyway-owns-the-schema.md) | Flyway owns the schema, Hibernate only validates it | accepted |
| [0004](0004-optimistic-locking.md) | Optimistic locking with row versions, targeted row locks for invariants | accepted |
| [0005](0005-persistent-throttling.md) | Sign-in lock and request limit counters in PostgreSQL | accepted |
| [0006](0006-client-address-and-proxy-trust.md) | Client address and proxy trust | accepted |
| [0007](0007-provider-agnostic-assistant.md) | Provider-agnostic, read-only assistant | accepted |
| [0008](0008-bounded-retry-for-stock-conflicts.md) | Bounded retry for stock conflicts in create and adjust commands | accepted |
| [0009](0009-cumulative-approval-thresholds.md) | Cumulative approval thresholds over a rolling 24 hours | accepted |

The [threat model](../threat-model.md) lists the risks these decisions address and the ones that remain.
