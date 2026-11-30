# 9. Cumulative approval thresholds over a rolling 24 hours

Date: 2026-11-30 · Status: accepted

## Context

The approval limits (purchase value, units per product in a purchase, units in a stock adjustment) were
checked per action. Staff without approval rights could therefore remove 60 units as four corrections of 15,
or book a €6000 delivery as three invoices of €2000, and every step was allowed. The threat model listed
this as an open item that needed an owner decision on the window and the grouping.

The owner decided: a rolling 24-hour total per person, on by default and switchable on the approval rules
page.

## Decision

- **What is added up.** For staff without `APPROVALS_DECIDE`, and only while the owner's switch
  `cumulativeThresholds` is on ([`ApprovalRules`](../../src/main/java/com/araskos/ecommerce/settings/ApprovalRules.java),
  setting `approval.cumulative.enabled`, default on):
  - stock adjustments by the same person on the same product: units up and down are added as absolute
    values, so +15 and -15 are 30 units, not 0;
  - purchases by the same person from the same supplier: the money total, and the units per product (the
    existing per-product rule, now across invoices). Supplier names are grouped after NFKC normalisation,
    with Cyrillic and Greek look-alikes replaced by their Latin twins, lower case (`Locale.ROOT`, Greek final
    sigma folded to σ; upper then lower case, so "Straße" is "STRASSE") and only letters and digits kept, so "Acme Ltd", "ACME  ltd.", full-width "Ａcme Ltd"
    and "ΟΣ"/"οσ" each are one supplier. The stored key is the SHA-256 of that text in hex, 64 characters for
    any valid name
    ([`ApprovalWindow.supplierKey`](../../src/main/java/com/araskos/ecommerce/approval/ApprovalWindow.java)).
- **The window** is the last 24 hours before the new action, measured on the creation time of the rows.
  The 24 hours are subtracted on the instant time line and only then expressed in the server's zone, in
  which creation times are written without an offset. When an autumn change lies between the cutoff and now,
  the cutoff becomes the earliest wall time of that stretch (the start of the repeated hour), so a row written
  in the repeated hour is never left out. The window is never shorter than 24 hours and can be up to an hour
  longer around an autumn change.
- **What counts**: actions that were applied, approved, or are still waiting for a decision. Waiting
  requests count so that small requests cannot be queued past the limit. Rejected requests and rejected
  purchases do not count. An approved adjustment is recorded as made by the person who asked for it, so it
  stays in their total.
- **Result.** When the new action plus the window total is over a limit, the action becomes an approval
  request exactly as a single large action does. When the action alone would not have needed approval, the
  summary says so: `Adjust Kettle by -15 (24-hour total: 30 units)`,
  `Purchase #12 from Acme, 1 line(s) (24-hour total from this supplier: €3000.00, 10 units of one product)`.
  Managers and owners are not affected.
- **Who did it.** [`V12__cumulative_approval_totals.sql`](../../src/main/resources/db/migration/V12__cumulative_approval_totals.sql)
  adds `created_by` to `stock_movements` (index on `product_id, created_by, created_datetime`) and
  `created_by` and `supplier_key` to `buying` (index on `created_by, supplier_key, created_datetime`).
  Existing rows are backfilled in the same migration where the author can be derived: a purchase from the
  requester of its approval request (so every purchase still waiting counts) or from its `purchase.create`
  audit entry; an adjustment from the approved request applied within seconds of it with the same change, or
  from its `stock.adjust` audit entry with the same change and resulting quantity, each only when the match
  is one to one (an ambiguous match leaves the row without an author rather than blaming someone else).
  `V12_1__Backfill_supplier_keys` (a Java migration, because the key uses the application's normalisation)
  fills the supplier key of every existing purchase, reading them in pages of 500 by id so memory stays
  bounded on any table size. Rows without such a trace (made by the system) keep no
  author and are not counted; waiting adjustment requests always counted, since they carry their requester.
- **Concurrency.** Two parallel actions of one person must not both pass on totals that do not contain each
  other. Before reading the total, the action locks one row in `approval_window_locks`, keyed by person and
  product or person and supplier (`INSERT ... ON CONFLICT DO NOTHING`, then `SELECT ... FOR UPDATE`, the
  same portable pattern as the throttle counters). The second action waits until the first commits and then
  sees its movement, purchase or request. This is a targeted pessimistic lock in the sense of
  [ADR 0004](0004-optimistic-locking.md): one key per action, taken before any stock row, so it cannot
  deadlock and does not touch sales or other people. Every attempt of the
  [ADR 0008](0008-bounded-retry-for-stock-conflicts.md) retry runs in a new transaction, takes the lock
  again and reads the total again.

## Consequences

- Splitting a correction or a delivery no longer avoids approval; the manager sees from the summary that the
  request was triggered by the 24-hour total.
- After a large approved action, further small actions of that person on the same product or supplier also
  need approval until the window has passed. This is deliberate: an approval covers the action that was
  shown, not more of the same.
- Only one adjustment request per product can wait at a time (`ux_approvals_pending`), so once a person's
  total has produced a waiting request, their next adjustment of that product is refused until a manager
  decides.
- The lock rows stay in the table (one per person and product or supplier); they hold no data.
- The grouping errs toward approval: names that differ only in punctuation, spacing, case or look-alike
  letters are one supplier even when they are really two ("A.B. Ltd" and "AB Ltd"). Such a merge can only
  add approval requests, never remove one, and is accepted.
- Different words for one supplier ("Acme" against "Acme Trading") and one person using two accounts are
  still not added up; managers see the supplier names in the requests and in the audit log.
- [`CumulativeApprovalTests`](../../src/test/java/com/araskos/ecommerce/CumulativeApprovalTests.java) cover
  the splitting attempts, the window edge, the grouping and the switch;
  [`ConcurrencyRegressionTests`](../../src/test/java/com/araskos/ecommerce/ConcurrencyRegressionTests.java)
  and [`PostgresIntegrationTests`](../../src/test/java/com/araskos/ecommerce/PostgresIntegrationTests.java)
  run two parallel small actions and fail when the lock is removed.

## Alternatives considered

- **Calendar day instead of a rolling window.** Easy to explain, but splitting across midnight halves the
  limit's effect.
- **Totals per product or supplier across all staff.** Would also catch two people working together, but
  blocks ordinary busy days where several people book small deliveries from the main supplier.
- **Locking the person's account row.** Serialises every action of that person, and the account row is
  also written by sign-in; a separate lock row keeps the effect narrow.
- **Relying on the stock row version.** Two parallel applied adjustments of one product already conflict on
  it, but a request that only waits for approval and purchases of different products touch no common row.
