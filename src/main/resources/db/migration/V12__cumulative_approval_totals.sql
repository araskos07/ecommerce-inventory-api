-- Approval limits also apply to what one person did in the last 24 hours (ADR 0009): adjustments of one
-- product and purchases from one supplier are added up per person. Rows written before this migration have
-- no author and are not counted.

-- Who made each stock movement (for an approved request: the person who asked for it)
alter table stock_movements add column created_by bigint references users (id);
create index ix_stock_movements_product_author on stock_movements (product_id, created_by, created_datetime);

-- Who booked each purchase, and the supplier name in the form used for grouping: no whitespace, lower case
alter table buying add column created_by bigint references users (id);
alter table buying add column supplier_key varchar(120);
create index ix_buying_author_supplier on buying (created_by, supplier_key, created_datetime);

-- One row per person and product or supplier, locked while their 24-hour total is checked, so two parallel
-- actions of the same person cannot both pass the check on totals that do not include each other
create table approval_window_locks (
    lock_key varchar(200) primary key
);
