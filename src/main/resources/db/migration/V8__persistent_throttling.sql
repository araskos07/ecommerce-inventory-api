-- Sign-in lock and request limit counters. Kept in the database, so they hold across restarts and are
-- shared by every instance. One row per key ("login:<email>|<ip>", "login-ip:<ip>", "rate:<ip>"),
-- counting the hits in the window that started at window_start (UTC).
create table auth_throttle (
    throttle_key varchar(300) primary key,
    hits         integer      not null,
    window_start timestamp(6) not null
);
create index ix_auth_throttle_window on auth_throttle (window_start);

-- Attempts refused while a key is locked share one row per lock instead of adding a row each.
alter table sign_in_attempts add column attempt_count integer not null default 1;
alter table sign_in_attempts add column lock_window varchar(64);
create unique index ux_sign_in_attempts_lock_window on sign_in_attempts (lock_window);

-- Looking up the attempts of one address or one email
create index ix_sign_in_attempts_ip on sign_in_attempts (ip_address, created_datetime);
create index ix_sign_in_attempts_email on sign_in_attempts (lower(email), created_datetime);

-- Scheduled jobs run on one instance at a time (ShedLock)
create table shedlock (
    name       varchar(64)  primary key,
    lock_until timestamp(3) not null,
    locked_at  timestamp(3) not null,
    locked_by  varchar(255) not null
);
