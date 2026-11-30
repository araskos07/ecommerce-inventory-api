-- Indexes for the paged lists, the report and dashboard date ranges, and the search boxes.

-- Orders of one status over a date range (cancelled orders in the sales report, status filters)
create index ix_orders_status_created on orders (status, created_datetime desc);

-- Purchases list, newest first, and "purchases since a day"
create index ix_buying_date on buying (purchase_date desc, id desc);

-- Stock history of all products, newest first
create index ix_stock_movements_created on stock_movements (created_datetime desc, id desc);

-- Search boxes look for a word anywhere in a name ("contains", case-insensitive with ILIKE). A plain
-- B-tree index, also one on lower(column), cannot serve a pattern that starts with a wildcard; trigram
-- indexes can. pg_trgm ships with PostgreSQL and is a trusted extension, but a database may still not
-- offer it or the role may not be allowed to add it: then the search keeps working without these indexes.
do $$
declare
    trgm_schema text;
begin
    if exists (select 1 from pg_available_extensions where name = 'pg_trgm') then
        begin
            create extension if not exists pg_trgm;
        exception when insufficient_privilege or feature_not_supported then
            raise notice 'pg_trgm could not be enabled (%); search runs without trigram indexes', sqlerrm;
        end;
    end if;

    select n.nspname into trgm_schema
    from pg_extension e join pg_namespace n on n.oid = e.extnamespace
    where e.extname = 'pg_trgm';
    if trgm_schema is null then
        return;
    end if;

    execute format('create index if not exists ix_products_name_trgm on products using gin (name %I.gin_trgm_ops)', trgm_schema);
    execute format('create index if not exists ix_products_sku_trgm on products using gin (sku %I.gin_trgm_ops)', trgm_schema);
    execute format('create index if not exists ix_buying_supplier_trgm on buying using gin (supplier_name %I.gin_trgm_ops)', trgm_schema);
    execute format('create index if not exists ix_buying_invoice_trgm on buying using gin (invoice_number %I.gin_trgm_ops)', trgm_schema);
    execute format('create index if not exists ix_orders_number_trgm on orders using gin (order_number %I.gin_trgm_ops)', trgm_schema);
    execute format('create index if not exists ix_users_email_trgm on users using gin (email %I.gin_trgm_ops)', trgm_schema);
    execute format('create index if not exists ix_audit_actor_trgm on audit_logs using gin (actor_name %I.gin_trgm_ops)', trgm_schema);
    execute format('create index if not exists ix_audit_details_trgm on audit_logs using gin (details %I.gin_trgm_ops)', trgm_schema);
end
$$;
