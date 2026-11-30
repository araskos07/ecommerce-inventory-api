# Depotly threat model

Last reviewed: 2026-11-30

This document describes what Depotly protects, from whom, where the trust boundaries are, which controls
are in place and which risks remain. It complements [SECURITY.md](../SECURITY.md), which lists the
protections from a user's point of view, and the [architecture decision records](adr/README.md), which
explain why the main mechanisms were chosen. Source paths are relative to
`src/main/java/com/araskos/ecommerce` unless stated otherwise.

## System overview

One Spring Boot application ([ADR 0001](adr/0001-stack-and-modular-monolith.md)) serves a vanilla
JavaScript single-page app and a JSON API under `/api/**`, and stores everything in one PostgreSQL schema
managed by Flyway ([ADR 0003](adr/0003-flyway-owns-the-schema.md)). In the reference deployment it runs as
a single container behind the hosting platform's HTTPS proxy, with a managed PostgreSQL database
([`render.yaml`](../render.yaml)). The public demo runs with `DEMO_MODE=true` and publishes the passwords of
four demo accounts.

```
 Browser (SPA, token in localStorage)
     │ HTTPS                                   ── boundary 1: browser ↔ API
 Hosting platform proxy (TLS, X-Forwarded-For) ── boundary 3: deployment proxy
     │ HTTP
 Depotly (Spring Security → controllers → services)
     │ JDBC                                    ── boundary 2: API ↔ PostgreSQL
 PostgreSQL (business data, sessions, counters, audit)
     └─ local upload folder (product images)    ── boundary 5: file uploads

 GitHub repository → CI → container registry  ── boundary 4: CI and release supply chain
 Staff roles and the approval chain            ── boundary 6: inside the application
```

## Actors

| Actor | Trust | Notes |
|---|---|---|
| Anonymous internet user | none | Can reach the sign-in endpoint, the health check, static files, `/uploads/**` and the API description |
| Public demo visitor | low | Knows every demo password, including the owner's; demo accounts themselves cannot be changed |
| SALES, WAREHOUSE | authenticated staff | Fixed permission sets in [`user/Role.java`](../src/main/java/com/araskos/ecommerce/user/Role.java); large actions need approval |
| MANAGER | elevated | Everything except staff management, audit, security and settings; decides approvals |
| OWNER | full | Manages staff, settings, sessions and the audit log |
| Former or demoted staff holding an old token | untrusted | Must lose access on the next request |
| Customer record | none | Customers are data, not users; the `CUSTOMER` role is refused at sign-in and in the token converter |
| Contributor or fork pull request | untrusted code | Runs in CI with read-only permissions |
| Platform operator (hosting, database) | trusted | Has access to the database, environment variables and logs |

## Assets

- Stock quantities and the movement history.
- Prices, purchase costs, order totals and sales figures.
- Integrity of the approval chain (maker-checker) and of the approval thresholds.
- The audit log and the sign-in history (evidence).
- Staff accounts and roles; above all the owner role.
- Session tokens, the JWT signing key (`JWT_SECRET`) and the database credentials.
- Customer personal data: names, emails, phone numbers, delivery addresses.
- Uploaded product images and the host's file system.
- The build pipeline and the published container image.

## STRIDE by trust boundary

Each table lists threats (S spoofing, T tampering, R repudiation, I information disclosure, D denial of
service, E elevation of privilege), the controls in place and what remains.

### 1. Browser ↔ API

| | Threat | Controls | Residual |
|---|---|---|---|
| S | Guessing a staff password | BCrypt, [`auth/PasswordPolicy.java`](../src/main/java/com/araskos/ecommerce/auth/PasswordPolicy.java); lock per email and address and per address, counted in PostgreSQL ([`auth/LoginThrottle.java`](../src/main/java/com/araskos/ecommerce/auth/LoginThrottle.java), [ADR 0005](adr/0005-persistent-throttling.md)); identical answer and similar timing for unknown accounts ([`auth/AuthService.java`](../src/main/java/com/araskos/ecommerce/auth/AuthService.java)) | Many addresses guessing one account are slowed only by the per-pair limit; no second factor for the owner |
| S | Forged or replayed token | HS256 only with a ≥32-byte key; every token must match an open session of the same user and is checked on each request ([`security/SecurityConfig.java`](../src/main/java/com/araskos/ecommerce/security/SecurityConfig.java), [ADR 0002](adr/0002-jwt-with-server-side-sessions.md)) | A token taken from the browser is valid until its session is ended or expires (8 hours) |
| T | Cross-site scripting through stored names or notes | All dynamic text in the SPA goes through an HTML escaper (`esc` in [`app.js`](../src/main/resources/static/js/app.js)); CSP `script-src 'self'` without inline scripts, `object-src 'none'`, `base-uri 'self'` | Inline styles are still allowed; the token is in `localStorage`, so any future injection could read it |
| T | Cross-site request forgery | No cookies are used for authentication; the bearer token is sent explicitly | None while that holds; switching to cookies would require CSRF protection |
| T | Clickjacking, MIME confusion | `frame-ancestors 'none'`, `X-Frame-Options: DENY`, `nosniff`, HSTS, strict referrer and permissions policies (`SecurityConfig`) | — |
| T | Spreadsheet formula injection in CSV exports | Server CSV ([`common/Csv.java`](../src/main/java/com/araskos/ecommerce/common/Csv.java)) and browser CSV prefix cells starting with `= + - @` | — |
| I | Error details revealing internals | `server.error.include-stacktrace=never`, `include-message=never`; problem responses with a reference id ([`common/GlobalExceptionHandler.java`](../src/main/java/com/araskos/ecommerce/common/GlobalExceptionHandler.java)) | — |
| I | Account enumeration through sign-in | One message and comparable timing for every failure reason | — |
| I | API description is public | Swagger UI and `/v3/api-docs` are `permitAll` | Reveals the endpoint list, not data; could be put behind a property |
| D | Request flooding | 300 `/api/` calls per address and minute, shared across instances ([`web/RateLimitFilter.java`](../src/main/java/com/araskos/ecommerce/web/RateLimitFilter.java)) | Depends on a correct client address (boundary 3); one batch per instance can exceed the limit |
| D | Locking a victim out by failing their sign-in | Lock is per email **and** address, so a victim signing in from another address is not locked by the per-pair counter | An attacker sharing the victim's address (office NAT) can still lock them for 15 minutes |
| D | Growing the sign-in history | Refused attempts during a lock are one counted row; anonymous failures kept 30 days, others 90 ([`session/SessionMaintenance.java`](../src/main/java/com/araskos/ecommerce/session/SessionMaintenance.java)) | — |

### 2. API ↔ PostgreSQL

| | Threat | Controls | Residual |
|---|---|---|---|
| T | SQL injection | JPA and Spring Data with bound parameters; sort fields go through an allow list ([`common/Paging.java`](../src/main/java/com/araskos/ecommerce/common/Paging.java)); the few JDBC statements use placeholders and fixed table names | — |
| T | Lost updates and races on stock, orders, products, accounts and approvals | `@Version` columns, conditional updates, targeted row locks for the last owner and category moves ([ADR 0004](adr/0004-optimistic-locking.md)); check constraints (stock ≥ 0) and the partial unique index for pending approvals | Conflicts surface as 409 and need a reload |
| T | Schema drift | Flyway is the only writer of the schema; Hibernate validates at startup ([ADR 0003](adr/0003-flyway-owns-the-schema.md)) | — |
| R | Audit rows altered or deleted | No application path updates or deletes `audit_logs`; the actor's role is read from the database when the row is written ([`audit/AuditService.java`](../src/main/java/com/araskos/ecommerce/audit/AuditService.java)) | Anyone with direct database access can change rows; there is no hash chain or write-once storage |
| I | Credential exposure | Database password and `JWT_SECRET` come from the environment or a git-ignored local file; the hosting blueprint generates the secret ([`render.yaml`](../render.yaml)) | The application uses one database role that owns the schema; a read-only or least-privilege runtime role is not set up |
| D | Database unavailable | The request limit falls back to local counting; the health check reports the failure | The free database plan expires and has no backups configured |

### 3. Deployment proxy

| | Threat | Controls | Residual |
|---|---|---|---|
| S | Spoofing the client address with `X-Forwarded-For` | Header trusted only from `INTERNAL_PROXIES`; the setting in effect is logged at startup ([`config/ClientAddressConfig.java`](../src/main/java/com/araskos/ecommerce/config/ClientAddressConfig.java), [ADR 0006](adr/0006-client-address-and-proxy-trust.md)) | The default trusts every private network; it has not yet been verified on the host which range the platform proxy uses (open item) |
| D | All visitors sharing the proxy's address | Same setting; tests cover trusted and untrusted proxies | If the proxy is not trusted, the request limit and the address lock become global |
| I | Plain HTTP | TLS ends at the platform proxy; HSTS is sent on HTTPS responses | Traffic between proxy and container is the platform's internal network |

### 4. CI and release supply chain

| | Threat | Controls | Residual |
|---|---|---|---|
| T | Malicious or vulnerable dependency | Dependabot for Maven, Actions and Docker ([`.github/dependabot.yml`](../.github/dependabot.yml)); dependency scan that fails on high or critical findings and container image scan in CI ([`.github/workflows/ci.yml`](../.github/workflows/ci.yml)); SBOM (CycloneDX) built and attached to releases | Scans see only known vulnerabilities |
| T | Compromised or moved third-party action | Every action pinned to a full commit hash | Pins must be refreshed through Dependabot |
| T | Fork pull request abusing CI | Pull-request workflows run with read-only repository contents (code scanning may only upload its results); no `pull_request_target` triggers; the only write token is used by the tag-triggered release | — |
| T | Tampered release image | Images are built from a `v*` tag by the release workflow with the repository token and published with the SBOM ([`.github/workflows/release.yml`](../.github/workflows/release.yml)) | Base images are referenced by tag, not digest; images are not signed and have no provenance attestation |
| E | Container breakout impact | Runtime image contains only the JRE and the jar and runs as a non-root user ([`Dockerfile`](../Dockerfile)) | — |
| — | Code-level defects | Static analysis on pushes to `main`, on pull requests and weekly ([`.github/workflows/codeql.yml`](../.github/workflows/codeql.yml)); coverage gate; nightly mutation tests; passive web scan against the running stack on pull requests ([`.github/workflows/zap.yml`](../.github/workflows/zap.yml)) | The web scan reports but does not fail the build |

### 5. File uploads

| | Threat | Controls | Residual |
|---|---|---|---|
| T | Uploading a script or HTML disguised as an image | Type decided by the file signature (JPEG, PNG, WebP only), 3 MB limit, request limit 4 MB ([`file/ImageStorageService.java`](../src/main/java/com/araskos/ecommerce/file/ImageStorageService.java)); `nosniff` on every response | A valid image can carry extra data; images are not re-encoded |
| T | Path traversal on write or delete | File names are generated (`<productId>-<random>.<ext>`); deletes are confined to the upload root after normalisation | — |
| E | Uploading without permission | `PRODUCTS_MANAGE` (owner and manager) on the upload endpoints ([`product/ProductController.java`](../src/main/java/com/araskos/ecommerce/product/ProductController.java)) | — |
| I | Reading uploaded files | `/uploads/**` is public by design: product photos are not confidential | Do not use the upload folder for anything else |
| D | Filling the disk | Size limit per file; only managers can upload | No total quota; files live on the container disk and are lost on redeploy (no durable storage yet) |

### 6. Staff roles and the approval chain

| | Threat | Controls | Residual |
|---|---|---|---|
| E | Lower role reaching owner functions | Fixed role-permission table ([`user/Role.java`](../src/main/java/com/araskos/ecommerce/user/Role.java)); `@PreAuthorize` on every endpoint; role re-read from the database on each request; only the owner manages staff ([`staff/StaffController.java`](../src/main/java/com/araskos/ecommerce/staff/StaffController.java)); customer endpoints force the `CUSTOMER` role ([`user/UserService.java`](../src/main/java/com/araskos/ecommerce/user/UserService.java)) | — |
| E | Approving one's own request | Four-eyes check by user id at decision time; one decision per request through the row version ([`approval/ApprovalDecisionService.java`](../src/main/java/com/araskos/ecommerce/approval/ApprovalDecisionService.java)) | An owner creating a second account for the same person is outside what the system can see |
| T | Staying under the approval thresholds | Thresholds on purchase value, purchase quantity per product (lines for one product are added up) and stock adjustment size; cancellations by non-managers need approval ([`settings/ApprovalRules.java`](../src/main/java/com/araskos/ecommerce/settings/ApprovalRules.java), [`purchase/PurchaseService.java`](../src/main/java/com/araskos/ecommerce/purchase/PurchaseService.java), [`stock/StockService.java`](../src/main/java/com/araskos/ecommerce/stock/StockService.java)); by default each person's adjustments of one product and purchases from one supplier in the last 24 hours, waiting requests included, are added to the new action, under a per-person lock ([ADR 0009](adr/0009-cumulative-approval-thresholds.md)) | Supplier names that differ in words, not only in case, spacing, punctuation or look-alike letters, are separate suppliers; the owner can switch the 24-hour totals off |
| T | Approved action differing from the request | Purchases and orders have no update endpoint; the adjustment quantity is stored on the request and applied from it | Thresholds are read at request time; changing the rules later does not re-evaluate pending requests |
| T | Owner and manager actions | Audited; managers and owners act without approval by design | No second pair of eyes for manager or owner actions above a higher limit |
| R | Denying an action | Audit row for every business change, with actor id, name and current role; sign-in attempts with address and device | See boundary 2 for database-level tampering |
| D | Removing the last owner | Last-owner check under a lock on the owner rows ([`staff/StaffService.java`](../src/main/java/com/araskos/ecommerce/staff/StaffService.java)); nobody can demote or deactivate themselves | — |
| D | Blocking work with pending requests | One pending request per action and record | A pending request blocks other large adjustments of that product, or completion of that order, until someone decides it |
| I | Roles seeing data outside their permission | Search results gated per group; approval list limited to one's own requests for non-deciders; notifications bound to the recipient; the overview leaves out money figures without report access and customer contact data without customer access ([`dashboard/DashboardService.java`](../src/main/java/com/araskos/ecommerce/dashboard/DashboardService.java)) | Stock movement references can name suppliers to roles without purchase access (open item) |
| E | Code running without a signed-in user treated as system | `/api/**` requires authentication, so every request has a user; acting as the system is explicit and limited to demo seeding and the nightly clean-up, and code without a user gets no permission ([`security/Actor.java`](../src/main/java/com/araskos/ecommerce/security/Actor.java)) | Asynchronous work must carry the caller's identity explicitly |
| I | Public demo | Demo accounts are locked against changes ([`config/DemoGuard.java`](../src/main/java/com/araskos/ecommerce/config/DemoGuard.java)) | With the published owner password, any demo visitor can read other visitors' sign-in addresses and devices and change settings; the demo must never hold real data |

## Residual risks and open items

1. **Cumulative approval thresholds (resolved).** Limits now also apply to one person's rolling 24-hour
   totals per product (adjustments) and per supplier (purchases), with waiting requests counted and a lock
   against parallel splits ([ADR 0009](adr/0009-cumulative-approval-thresholds.md)). Kept here so the
   numbering of the other items stays stable.
2. **Proxy range verification on the host.** The trusted proxy list defaults to all private networks.
   The platform's real proxy range must be verified on a staging service and `INTERNAL_PROXIES` narrowed to
   it, following [ADR 0006](adr/0006-client-address-and-proxy-trust.md).
3. **Assistant provider data flow.** The optional assistant ([ADR 0007](adr/0007-provider-agnostic-assistant.md))
   exists only when a model provider is configured and never with `DEMO_MODE=true`. It sends the question,
   recent panel messages and the results of eight read-only lookups to that provider; each lookup is checked
   against the asking person's permissions captured with the question and fails closed without them.
   Results are wrapped as untrusted data, cut in size, and carry no customer email, phone or address
   (contact details typed into free text are replaced); no tool can write, so stored text cannot steer an
   action. Misuse for other jobs (code, general chat, prompt or key extraction) meets a fixed scope in the
   system prompt, a local input check on normalised text, a classifier check of every question and of every
   finished answer (fail closed), answers that are only sent after all checks (so they appear once complete),
   a deterministic check that withholds code, encoded text, prompt quotes, tool names and keys, a context of
   the person's own questions only, a pause after repeated refusals and budgets reserved before each call. Keys stay in the environment; the server keeps token counts and one
   audit entry per question, no text. Remaining: retention at a hosted provider follows that provider's terms, so check them (or use
   Ollama or a server on your own network) before enabling it.
4. **Token storage in the browser.** Tokens live in `localStorage` for eight hours. Planned hardening: a
   short-lived access token in memory with a rotating HttpOnly refresh cookie bound to the session row,
   and a second factor for owners.
5. **Audit log integrity at the database level.** Append-only is enforced by the application only.
6. **Supplier names in stock movement references** are visible to roles without purchase permissions;
   pending an owner decision.
7. **Supply chain.** Pin base images by digest, sign release images and publish provenance.
8. **Operations.** No database backups or durable upload storage on the free plan.
9. **Startup without `JWT_SECRET`** only logs a warning; outside the demo it should fail.

Changes to authentication, roles, approvals, uploads, the deployment or the build pipeline should update
this document in the same pull request.
