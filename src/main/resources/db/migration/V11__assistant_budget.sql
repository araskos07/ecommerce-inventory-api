-- Tokens reserved for assistant model calls that are still running, per UTC day: one row for everyone
-- ("all") and one per person ("user:<id>"). A call reserves its worst case here under row locks before it
-- starts and swaps it for the real use afterwards, so parallel calls on any instance stay within the budgets.
create table assistant_budget (
    budget_day      date        not null,
    scope           varchar(40) not null,
    reserved_tokens bigint      not null default 0,
    primary key (budget_day, scope)
);
