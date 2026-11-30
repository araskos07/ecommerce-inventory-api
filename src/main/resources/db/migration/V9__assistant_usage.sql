-- Token use of the in-app assistant per person, model and day (UTC), for the daily budgets.
-- Questions and answers are not stored anywhere; each question also leaves one audit entry without its text.
create table assistant_usage (
    usage_day     date         not null,
    user_id       bigint       not null references users (id),
    model         varchar(120) not null,
    questions     integer      not null default 0,
    input_tokens  bigint       not null default 0,
    output_tokens bigint       not null default 0,
    failures      integer      not null default 0,
    primary key (usage_day, user_id, model)
);
create index ix_assistant_usage_day on assistant_usage (usage_day);
