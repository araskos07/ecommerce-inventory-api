-- One row per running assistant model call: its reserved tokens, day and start time. The budget rows only
-- serve as per-day locks now; a reservation that is never settled (the process died) is released once it is
-- older than the answer time limit plus a margin.
create table assistant_reservation (
    id         varchar(36)  primary key,
    budget_day date         not null,
    user_id    bigint       not null,
    tokens     bigint       not null,
    created_at timestamp(6) not null
);
create index ix_assistant_reservation_day_user on assistant_reservation (budget_day, user_id);
create index ix_assistant_reservation_created on assistant_reservation (created_at);
alter table assistant_budget drop column reserved_tokens;
