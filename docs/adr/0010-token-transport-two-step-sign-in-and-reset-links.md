# 10. Token transport, two-step sign-in and reset links

Date: 2026-11-30 · Status: accepted · Replaces the token lifetime and browser storage parts of [ADR 0002](0002-jwt-with-server-side-sessions.md)

## Context

[ADR 0002](0002-jwt-with-server-side-sessions.md) made every token point at a session row, so ending a session
works at once. Two weaknesses remained and were listed in the [threat model](../threat-model.md): the eight-hour
token sat in `localStorage`, where any injected script could read and copy it, and the owner account, which can
change everything, was protected by a password alone. Password resets were done by the owner typing a new
password for someone else, so the owner knew it. Startup without `JWT_SECRET` only logged a warning, and the API
description was public everywhere.

## Decision

### Access token in memory, refresh token in a cookie

- **Access token**: the same HS256 JWT as before (session id as `jti`, checked against the session row on every
  request), now with a `use: access` claim and a lifetime of 15 minutes (`app.jwt.expiration-minutes`), never
  beyond the session's end. The browser keeps it in a JavaScript closure only
  ([`helpers.js`](../../src/main/resources/static/js/app/helpers.js), `createTokenStore`). Nothing about the session is in
  `localStorage` or `sessionStorage`; a token left there by an older version is removed on load. The theme,
  language and assistant model choices stay in `localStorage`.
- **Refresh token**: 256 random bits in the cookie `__Host-depotly-refresh` with `HttpOnly; Secure;
  SameSite=Strict; Path=/`, no `Domain`, and a `Max-Age` up to the session's end. The `__Host-` prefix makes
  browsers accept it only host-only and over HTTPS, so a sibling subdomain cannot plant a cookie of that name to fix
  a victim to the attacker's session. The prefix requires `Path=/`, so the scoping is done on the server: only the
  two endpoints under `/api/auth/session` read it, and a request that carries it twice is refused without using
  either value. A session lasts `SESSION_LIFETIME_MINUTES` (480). Only its SHA-256 hash is stored, in
  `session_refresh_tokens` (V13), bound to the `user_sessions` row
  ([`RefreshTokenService`](../../src/main/java/com/araskos/ecommerce/session/RefreshTokenService.java)).
- **Rotation and reuse detection**: `POST /api/auth/session/refresh` marks the presented token as used with a
  conditional update and issues the next one. A token that was already used can only be a copy, because the
  browser always holds the newest one: the whole session is ended (`REFRESH_TOKEN_REUSED`) and the event is
  audited (`auth.refresh.reuse`). Of two refreshes racing with the same token exactly one wins.
- **Page load**: the page starts without a token and calls the refresh endpoint; with a live session it gets an
  access token, the person and their permissions in one answer.
- **Transparent renewal**: every API call, file download and the assistant's streamed answer go through one
  wrapper (`authorizedFetch`). A 401 triggers one refresh, shared by all requests waiting at that moment, and the
  request is sent again; only a failed refresh shows the sign-in page.
- **Several tabs** share one cookie. Where the browser has the Web Locks API (`navigator.locks`), refreshes
  are serialised across tabs. Without it (older browsers, or a page that is not a secure context), two tabs can
  send the same cookie at the same moment, so the server gives the token that was just replaced one second
  chance: within 10 seconds of its use, only once, and only while the token that replaced it is still unused.
  The late tab gets an access token and no new cookie, because the browser already holds the newest one from the
  answer to the first tab. Any other repeat of a used token is reuse and ends the session. The stored row records
  the successor of each used token and when its second chance was taken (V13). The second chance first locks the
  replacing token while it is unused, so a renewal with it that committed before makes the attempt fail (and count
  as reuse), and one that starts during the attempt waits for it; the race is tested with a fixed
  interleaving (`SessionRaceTests`).
- **Sign-out** (`POST /api/auth/session/logout`) ends the cookie's session and clears the cookie; the bearer
  `POST /api/auth/logout` also clears it.

### Cross-site request forgery

Only the two cookie endpoints act on a cookie; the rest of the API takes the bearer header, which a browser never
adds by itself, so it stays without CSRF tokens. The cookie endpoints are protected in three layers
([`SessionRequestGuard`](../../src/main/java/com/araskos/ecommerce/auth/SessionRequestGuard.java)):

1. the request must carry the custom header `X-Requested-By: depotly`. Another site cannot add a custom header
   to a cross-origin request without a CORS preflight, and the application answers no preflight;
2. a browser's `Origin`, when sent, must name this host, and `Sec-Fetch-Site`, when sent, must be `same-origin`;
3. the cookie is `SameSite=Strict`, so a cross-site request does not carry it at all.

The Origin check compares host names only: behind the TLS proxy the scheme and port the application sees can
differ from the browser's. Spring Security's synchronizer token was not chosen because it needs a token endpoint
or a readable cookie plus a server-side store, for two endpoints that the header check already covers.

### Two-step sign-in

- TOTP as in RFC 6238 (HMAC-SHA1, 30-second steps, 6 digits), accepted for the current step and one step either
  side ([`Totp`](../../src/main/java/com/araskos/ecommerce/auth/twofactor/Totp.java)). The step of the last
  accepted code is stored, and a code is only accepted for a later step, so a code cannot be used twice, not even
  within its own 30 seconds.
- **Required for owners, optional for managers.** Sales and warehouse staff are not offered it.
- **Sign-in becomes two-step.** A correct password no longer opens a session for someone with an authenticator:
  the answer carries a five-minute challenge (a signed token with `use: 2fa`, the account id and its row
  version, so a password change makes it worthless) and `twoFactor: CODE`. `POST /api/auth/login/two-factor`
  with the challenge and a code or a recovery code opens the session. An owner without an authenticator gets
  `twoFactor: ENROL` instead, sets one up with the challenge (QR code and key) and completes the sign-in with its
  first code. The setup answer carries a new challenge bound to the fingerprint of the pending secret it stored;
  only that challenge completes the enrolment, and only while that secret is still the pending one. Replacing a
  pending secret and turning one on are conditional updates (`enabled_datetime is null`, same secret), so a setup
  that runs alongside a confirmation can never overwrite a confirmed authenticator; once it is on, a new one
  needs the owner's reset.
- **Throttled like passwords**: every code attempt is counted before it is checked; five wrong codes lock code
  entry for that account for 15 minutes, on every instance (the shared counter table of
  [ADR 0005](0005-persistent-throttling.md)). Wrong codes and locks appear in the sign-in history.
- **Secrets encrypted at rest** with AES-256-GCM, the user id bound in as associated data, under a key derived
  from `TOTP_ENCRYPTION_KEY` (V14, `staff_two_factor`). It fails closed: outside demo mode the application does
  not start without the key.
- **Ten recovery codes** of about 79 random bits, shown once, stored as SHA-256 hashes, each usable once.
- **QR code** drawn on the server as SVG (`io.nayuki:qrcodegen`) and delivered as a `data:` image, which the
  Content Security Policy already allows; no script or third-party service is involved.
- **Sessions remember the second factor.** Each session row records whether its sign-in included a code or a
  recovery code (`second_factor`, V13). A role that requires two-step sign-in only works in such a session: the
  per-request check and the refresh both refuse a password-only owner session. Promoting someone to owner ends
  their password-only sessions at once (audited), so a manager's session opened with the password alone never
  gains owner rights.
- **Owner reset**: the owner can remove another staff member's authenticator and recovery codes after a lost
  phone; it ends all their sessions and is audited. Nobody resets their own.
- **Public demo**: with `DEMO_MODE=true` the four published demo accounts are not forced and cannot set up an
  authenticator. Every visitor shares them, so the first visitor to enrol the owner account would lock everybody
  else out. Other owner accounts created in the demo are forced like anywhere else. The requirement can only be
  switched off through the property `app.two-factor.owner-required`, which has no environment variable and is
  used by the automated tests so their owner accounts can sign in with a password; the requirement has its own
  tests.

### Password reset links

The owner no longer sets another person's password. `POST /api/staff/{id}/password-reset-link` creates a
single-use link, valid for one hour, shown once in the owner console to be handed over in person or through a
trusted channel (there is no email). Only the token's hash is stored (V14, `password_reset_links`); a newer link
replaces an older one. The link carries the token in the address fragment (`/#/reset/<token>`), which browsers
do not send to servers or in `Referer`. Using it sets a new password under the password rules, ends every session
of that person and is audited; used, replaced and expired links and links of deactivated accounts are refused.

### Startup and published surface

- Outside demo mode the application refuses to start without `JWT_SECRET` (and `TOTP_ENCRYPTION_KEY`), with a
  message naming the variable ([`JwtKeyConfig`](../../src/main/java/com/araskos/ecommerce/security/JwtKeyConfig.java)).
- Swagger UI and `/v3/api-docs` are published when `API_DOCS_ENABLED` is true, which defaults to `DEMO_MODE`:
  on in the public demo, off in a production deployment (which now always has `JWT_SECRET`). The tests switch
  it on for the documentation test.
- The IBM Plex Sans fonts are served from `/fonts` with their licence, so the Content Security Policy names no
  third-party origin.

## Consequences

- A script injected into the page can still act as the user while the page is open, but it can no longer copy
  a long-lived token: the access token expires within 15 minutes and the refresh token is out of its reach.
  A copied refresh token (for example from a stolen disk) is detected the moment both copies are used.
- A refresh response lost on the network leaves the browser with a used token; its next refresh is treated as
  reuse and the person signs in again. This is rare and errs on the safe side.
- Over plain HTTP on a host other than `localhost` browsers drop the Secure cookie; `SESSION_COOKIE_SECURE=false`
  exists for that test setup only.
- Every deployment needs two secrets. The hosting blueprint generates both; `docker-compose.yml` requires them
  from a git-ignored `.env` (see `.env.example`) and keeps `DEMO_MODE` off, while the demo has its own file and
  Compose project (`docker-compose.demo.yml`), which the passive web scan uses. An existing installation can never
  slip into demo mode by an upgrade.
- Losing `TOTP_ENCRYPTION_KEY` makes every authenticator unreadable; recovery codes and the owner reset still work.
- The owner's role in password resets shrinks to handing over a link; owners can no longer know a staff
  member's password.

## Alternatives considered

- **Access token in `sessionStorage`**: still readable by any script on the page.
- **Session cookie for every request (no bearer token)**: would need CSRF protection on every state-changing
  endpoint and changes the API for non-browser clients.
- **Refresh without rotation, or rotation without remembering used tokens**: a stolen refresh token would stay
  valid for the whole session, or its reuse would go unnoticed.
- **Only serialising refreshes in the browser**: not every browser or deployment has the Web Locks API, and a
  missing lock would turn two simultaneous tabs into a false theft alarm. A longer or repeatable grace period was
  rejected too: a copied token that arrives within the 10 seconds gets one access token (15 minutes) but never a
  refresh token, and only while the real browser has not refreshed again.
- **A leader tab through BroadcastChannel or a storage flag**: works without Web Locks, but adds election and
  failover logic in every tab; the server-side second chance covers the same race in one place.
- **Email-based password reset**: there is no mail delivery, and the owner handing over a link keeps the step
  inside the shop's own process.
- **WebAuthn passkeys**: stronger against phishing, but more moving parts; TOTP works with any authenticator app
  and can be added to later.
