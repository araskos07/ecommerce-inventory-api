-- Token reservations of assistant model calls that are still running. A call reserves its worst case here
-- before it starts and the row is deleted when the call is settled; one row per day for everyone ("all") and
-- one per person ("user:<id>") in assistant_budget serve as locks, so parallel calls on any instance stay
-- within the budgets. Each reservation carries its own expiry, set when it is made; an expired reservation
-- (its process died) is released and its tokens counted as used.
create table assistant_budget (
    budget_day date        not null,
    scope      varchar(40) not null,
    primary key (budget_day, scope)
);
create table assistant_reservation (
    id         varchar(36)  primary key,
    budget_day date         not null,
    user_id    bigint       not null,
    model      varchar(120) not null,
    tokens     bigint       not null,
    created_at timestamp(6) not null,
    expires_at timestamp(6) not null
);
create index ix_assistant_reservation_day_user on assistant_reservation (budget_day, user_id);
create index ix_assistant_reservation_expires on assistant_reservation (expires_at);
