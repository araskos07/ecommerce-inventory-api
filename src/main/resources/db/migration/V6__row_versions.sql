-- Optimistic locking for rows that several people can change at the same time. A write based on an
-- outdated copy of the row now fails instead of silently putting old values back.
alter table users add column version bigint not null default 0;
alter table orders add column version bigint not null default 0;
alter table products add column version bigint not null default 0;
