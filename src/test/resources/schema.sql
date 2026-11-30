-- Tables that no entity maps, so Hibernate does not create them for the in-memory test database.
-- In every real database Flyway creates them (V8__persistent_throttling.sql).
create table if not exists auth_throttle (
    throttle_key varchar(300) primary key,
    hits         integer      not null,
    window_start timestamp(6) not null
);
create table if not exists shedlock (
    name       varchar(64)  primary key,
    lock_until timestamp(3) not null,
    locked_at  timestamp(3) not null,
    locked_by  varchar(255) not null
);
