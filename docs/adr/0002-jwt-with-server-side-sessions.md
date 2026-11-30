# 2. Stateless JWT with server-side session rows

Date: 2026-11-30 · Status: accepted; the token lifetime, its storage in the browser and the signing key fallback are replaced by [ADR 0010](0010-token-transport-two-step-sign-in-and-reset-links.md)

## Context

The single-page app calls a JSON API. Staff must be able to sign out, see their signed-in devices and end
them, and the owner must be able to end anyone's session. A password change, a password reset, a role
change or a deactivation has to take effect on the next request, not when an eight-hour token runs out.
A plain stateless JWT cannot be withdrawn, and the role written into it at sign-in goes stale the moment
the owner changes it. A classic server session with a cookie would need CSRF protection and sticky or
shared session storage.

## Decision

- **A signed JWT is the bearer credential.** Sign-in ([`AuthService.login`](../../src/main/java/com/araskos/ecommerce/auth/AuthService.java))
  issues an HS256 token through [`JwtService`](../../src/main/java/com/araskos/ecommerce/security/JwtService.java)
  with the user id as subject, a session id as `jti` and an expiry of `app.jwt.expiration-minutes` (480).
  The client sends it in the `Authorization` header; there is no cookie, so CSRF protection is switched
  off and the security filter chain is `STATELESS`
  ([`SecurityConfig`](../../src/main/java/com/araskos/ecommerce/security/SecurityConfig.java)).
- **Every token points at a session row.** A successful sign-in inserts a `user_sessions` row (V5) with the
  address, device, creation time and expiry, in the same transaction as the sign-in
  ([`SessionService.start`](../../src/main/java/com/araskos/ecommerce/session/SessionService.java)).
- **Each request is checked against the database.** The JWT authentication converter in `SecurityConfig`
  decodes the token with a fixed algorithm (`NimbusJwtDecoder`, HS256 only), then:
  1. refuses it unless `SessionService.isActive(jti, userId)` finds an open, unexpired session of that user;
  2. loads the account and refuses it if it is deleted or not a staff role (customers never sign in);
  3. grants `ROLE_<role>` and the permissions of the role **read from the database**. Role claims in the
     token are informational only and never used for access decisions.
- **Revocation is a column update.** Sign-out, "sign out other devices", the owner ending a session, a
  password change (other sessions), a password reset and a deactivation (all sessions) set
  `revoked_datetime` and a reason ([`AuthService`](../../src/main/java/com/araskos/ecommerce/auth/AuthService.java),
  [`StaffService`](../../src/main/java/com/araskos/ecommerce/staff/StaffService.java),
  [`SecurityController`](../../src/main/java/com/araskos/ecommerce/session/SecurityController.java)).
  The account row is written before the sessions are ended, so a sign-in with an old password that runs at
  the same moment either committed first (and its session is ended) or fails on the changed row version
  ([ADR 0004](0004-optimistic-locking.md)).
- **Signing key.** `JWT_SECRET` (at least 32 bytes, enforced at startup). Without it a random key is
  generated per start, so no key from the source code can ever be valid; the cost is that a restart signs
  everybody out. The hosting blueprint ([`render.yaml`](../../render.yaml)) generates the secret.
- A nightly job ([`SessionMaintenance`](../../src/main/java/com/araskos/ecommerce/session/SessionMaintenance.java))
  removes sessions well after their token has expired, under a scheduler lock.

## Consequences

- Sign-out, role changes and deactivation are immediate. A demoted manager's next call already runs with the
  new role, and a stolen token stops working once its session is ended.
- Every authenticated request costs two primary-key reads (session, user) and an occasional "last seen"
  update. That is acceptable for a back office and keeps the database the single source of truth.
- The session list doubles as a device list and as evidence on the security page.
- The token is kept in the browser's `localStorage`, so a script injection in the page could read it. The
  CSP without inline scripts and the absence of third-party scripts limit that risk; a short-lived access
  token in memory with an HttpOnly refresh cookie is the planned hardening (see the
  [threat model](../threat-model.md)).
- Tokens are not refreshed; staff sign in again after eight hours.

## Alternatives considered

- **Pure stateless JWT with a short lifetime and refresh tokens.** Still leaves a window in which a revoked
  or demoted user keeps access, and needs refresh-token storage anyway.
- **A deny list of revoked token ids.** Equivalent cost per request, but it cannot list active devices and
  grows with every sign-out; an allow list of sessions answers both questions.
- **Server sessions with an HttpOnly cookie (Spring Session).** Keeps the token away from scripts but needs
  CSRF protection on every state-changing endpoint and a shared session store for more than one instance.
  It remains an option if the token storage in the browser becomes the main concern.
- **Role in the token, trusted until expiry.** Rejected: privilege changes would lag by up to eight hours.
