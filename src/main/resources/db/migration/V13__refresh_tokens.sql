-- Rotating refresh tokens. The browser holds the token in an HttpOnly cookie; only its SHA-256 hash is stored.
-- Every refresh marks the presented token as used and issues the next one for the same session, so a token
-- that comes back after it was used is a copy, and the whole session is ended. One exception: two tabs that
-- refresh at the same moment present the same token, so the token that was replaced (successor_hash) is accepted
-- once more within a few seconds, as long as its successor is unused (grace_used_datetime).
create table session_refresh_tokens (
    token_hash          varchar(64)  primary key,
    session_id          varchar(36)  not null references user_sessions (id) on delete cascade,
    created_datetime    timestamp(6) not null,
    used_datetime       timestamp(6),
    successor_hash      varchar(64),
    grace_used_datetime timestamp(6)
);
create index ix_session_refresh_tokens_session on session_refresh_tokens (session_id);

-- Whether the sign-in that opened the session included a second factor. Roles that require two-step sign-in
-- (owners) only work with such sessions, so a password-only session does not gain owner rights by a promotion.
alter table user_sessions add column second_factor boolean not null default false;
