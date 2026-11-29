-- Optimistic locking for approval decisions, so two managers cannot run the same action twice.
alter table approval_requests add column version bigint not null default 0;

-- Notifications keep what happened and who did it, so the UI can word them in the reader's language.
alter table notifications add column kind varchar(30);
alter table notifications add column actor_name varchar(130);
