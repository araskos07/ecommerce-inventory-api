-- Approval limits also apply to what one person did in the last 24 hours (ADR 0009): adjustments of one
-- product and purchases from one supplier are added up per person. Existing rows get their author where the
-- approval requests or the audit log tell it (below); the supplier keys are filled in by
-- V12_1__Backfill_supplier_keys, which needs the application's own name normalisation.

-- Who made each stock movement (for an approved request: the person who asked for it)
alter table stock_movements add column created_by bigint references users (id);
create index ix_stock_movements_product_author on stock_movements (product_id, created_by, created_datetime);

-- Who booked each purchase, and the key its supplier is grouped by: SHA-256 (hex) of the normalised name
alter table buying add column created_by bigint references users (id);
alter table buying add column supplier_key varchar(64);
create index ix_buying_author_supplier on buying (created_by, supplier_key, created_datetime);

-- Backfill, purchases: the person who asked for its approval (this covers every purchase still waiting),
-- otherwise the author of its "purchase.create" audit entry
update buying b set created_by = (
    select a.requested_by_id from approval_requests a
    where a.type = 'PURCHASE' and a.target_id = b.id and a.requested_by_id is not null
    order by a.id limit 1)
where b.created_by is null;
update buying b set created_by = (
    select l.actor_id from audit_logs l
    where l.action = 'purchase.create' and l.entity_type = 'Purchase' and l.entity_id = b.id
      and exists (select 1 from users u where u.id = l.actor_id)
    order by l.id limit 1)
where b.created_by is null;

-- Backfill, manual adjustments. An approved request applied within seconds of the movement, for the same
-- product and change, belongs to the person who asked for it, but only when the match is one to one: exactly
-- one such request for the movement and exactly one such movement for the request. Any other adjustment
-- goes to the author of its "stock.adjust" audit entry, written in the same transaction with the same change
-- and resulting quantity, again only when exactly one entry matches. Ambiguous matches, sales, deliveries
-- and adjustments without such a trace (made by the system) stay without an author.
update stock_movements m set created_by = (
    select a.requested_by_id from approval_requests a
    where a.type = 'STOCK_ADJUSTMENT' and a.status = 'APPROVED' and a.target_id = m.product_id
      and a.quantity = m.quantity_change and a.requested_by_id is not null
      and a.decided_datetime between m.created_datetime - interval '5 seconds' and m.created_datetime + interval '5 seconds'
      and (select count(*) from stock_movements o
           where o.type = 'ADJUSTMENT' and o.product_id = a.target_id and o.quantity_change = a.quantity
             and o.created_datetime between a.decided_datetime - interval '5 seconds' and a.decided_datetime + interval '5 seconds') = 1)
where m.type = 'ADJUSTMENT' and m.created_by is null
  and (select count(*) from approval_requests a
       where a.type = 'STOCK_ADJUSTMENT' and a.status = 'APPROVED' and a.target_id = m.product_id
         and a.quantity = m.quantity_change and a.requested_by_id is not null
         and a.decided_datetime between m.created_datetime - interval '5 seconds' and m.created_datetime + interval '5 seconds') = 1;
update stock_movements m set created_by = (
    select l.actor_id from audit_logs l
    where l.action = 'stock.adjust' and l.entity_type = 'Product' and l.entity_id = m.product_id
      and l.details like '% ' || case when m.quantity_change > 0 then '+' else '' end || m.quantity_change
                         || ' (now ' || m.quantity_after || '): %'
      and l.details not like '%(approved request #%'
      and l.created_datetime between m.created_datetime - interval '5 seconds' and m.created_datetime + interval '5 seconds'
      and exists (select 1 from users u where u.id = l.actor_id))
where m.type = 'ADJUSTMENT' and m.created_by is null
  and (select count(*) from audit_logs l
       where l.action = 'stock.adjust' and l.entity_type = 'Product' and l.entity_id = m.product_id
         and l.details like '% ' || case when m.quantity_change > 0 then '+' else '' end || m.quantity_change
                            || ' (now ' || m.quantity_after || '): %'
         and l.details not like '%(approved request #%'
         and l.created_datetime between m.created_datetime - interval '5 seconds' and m.created_datetime + interval '5 seconds'
         and exists (select 1 from users u where u.id = l.actor_id)) = 1;

-- One row per person and product or supplier, locked while their 24-hour total is checked, so two parallel
-- actions of the same person cannot both pass the check on totals that do not include each other
create table approval_window_locks (
    lock_key varchar(200) primary key
);
