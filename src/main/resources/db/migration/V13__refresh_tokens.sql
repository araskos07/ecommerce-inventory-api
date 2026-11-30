-- Rotating refresh tokens. The browser holds the token in an HttpOnly cookie; only its SHA-256 hash is stored.
-- Every refresh marks the presented token as used and issues the next one for the same session, so a token
-- that comes back after it was used is a copy, and the whole session is ended.
create table session_refresh_tokens (
    token_hash       varchar(64)  primary key,
    session_id       varchar(36)  not null references user_sessions (id) on delete cascade,
    created_datetime timestamp(6) not null,
    used_datetime    timestamp(6)
);
create index ix_session_refresh_tokens_session on session_refresh_tokens (session_id);
