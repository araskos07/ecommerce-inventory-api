-- Tables that no entity maps, so Hibernate does not create them for the in-memory test database.
-- In every real database Flyway creates them (V8__persistent_throttling.sql, V9__assistant_usage.sql, V11__assistant_reservations.sql,
-- V12__cumulative_approval_totals.sql).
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
create table if not exists assistant_usage (
    usage_day     date         not null,
    user_id       bigint       not null,
    model         varchar(120) not null,
    questions     integer      not null default 0,
    input_tokens  bigint       not null default 0,
    output_tokens bigint       not null default 0,
    failures      integer      not null default 0,
    primary key (usage_day, user_id, model)
);
create table if not exists assistant_budget (
    budget_day date        not null,
    scope      varchar(40) not null,
    primary key (budget_day, scope)
);
create table if not exists assistant_reservation (
    id         varchar(36)  primary key,
    budget_day date         not null,
    user_id    bigint       not null,
    model      varchar(120) not null,
    tokens     bigint       not null,
    created_at timestamp(6) not null,
    expires_at timestamp(6) not null
);
create table if not exists approval_window_locks (
    lock_key varchar(200) primary key
);
