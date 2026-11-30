<p align="center"><img src="docs/logo.svg" alt="Depotly" width="320"></p>

# Depotly — Inventory & Sales Back Office

[English](README.md) · [Türkçe](README.tr.md)

[![CI](https://github.com/araskos07/ecommerce-inventory-api/actions/workflows/ci.yml/badge.svg)](https://github.com/araskos07/ecommerce-inventory-api/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-Flyway-336791)
![Languages](https://img.shields.io/badge/UI-EN%20%C2%B7%20PL%20%C2%B7%20TR%20%C2%B7%20DE%20%C2%B7%20ES-blue)
[![Live demo](https://img.shields.io/badge/Live%20demo-depotly.onrender.com-3fb6bb)](https://depotly.onrender.com)

**Live demo: [depotly.onrender.com](https://depotly.onrender.com)** — pick a role on the sign-in page, no registration needed. It runs on a free plan, so the first visit after a quiet period can take about a minute to wake up.

A full-stack Spring Boot application for running the back office of a small shop: catalogue, stock, supplier purchases, orders, customers and reports. Staff work in **four roles** with different rights, risky actions go through an **approval chain**, and everything that changes data is written to an **audit log** that the owner reviews in a separate **owner console**.

The interface comes in **English, Polish, Turkish, German and Spanish**, in a light and a dark theme, and works on a phone.

![Overview](docs/screenshots/en/overview.jpg)

More screenshots: [sales](#sales), [inventory](#inventory), [approvals and the owner console](#approvals-and-the-owner-console), [languages and phone](#on-a-phone).

## Try it

Open the [live demo](https://depotly.onrender.com), or start the app yourself (see [Getting started](#getting-started)) and open <http://localhost:8080>. The sign-in page lists the demo team; click a role to fill in the form. In the live demo the four demo accounts are protected, so their passwords and roles cannot be changed, and they sign in with their password alone; any other owner account has to set up two-step sign-in.

| Role | Email | Password | What they can do |
|---|---|---|---|
| Owner | `admin@ecommerce.local` | `Admin123!` | Everything, plus the owner console |
| Manager | `manager@ecommerce.local` | `Manager123!` | Everything in the back office, decides approvals |
| Warehouse | `warehouse@ecommerce.local` | `Warehouse123!` | Stock, purchases, shipping orders |
| Sales | `sales@ecommerce.local` | `Sales123!` | Orders and customers |

On the first start the app simulates **five months of shop history** through its own services: supplier deliveries, about 370 orders, price changes and cancellations. The demo team then does a few days of work, so the approval inbox and the audit log are not empty.

## Features

**Roles and the approval chain**
- Three tiers: **Owner** › **Manager** › **Staff** (Warehouse or Sales). Each role is a set of permissions such as `STOCK_ADJUST` or `APPROVALS_DECIDE`; endpoints check permissions with `@PreAuthorize`, and the UI only shows what the signed-in person can use
- Purchases above a money limit, stock corrections above a unit limit and order cancellations by staff become **approval requests** instead of happening at once
- The limits also apply to **24-hour totals**: a staff member's corrections of one product and purchases from one supplier (case, spaces, punctuation and look-alike letters ignored) in the last 24 hours, waiting requests included, are added to the new action, so a large correction or delivery cannot be split into small ones. The request summary says when the total triggered it; the owner can switch this off ([ADR 0009](docs/adr/0009-cumulative-approval-thresholds.md))
- A manager or the owner approves or rejects with a note. Approving carries out the action in the same transaction (the goods enter stock, the correction is applied, the order is cancelled and its stock returned); rejecting changes nothing
- **Four-eyes rule**: nobody can decide their own request, and a request can only be decided once. Two managers clicking at the same moment are caught by optimistic locking (`@Version`); the second gets a clear 409
- An order with a pending cancellation request cannot be shipped until a manager decides
- The owner sets the limits on the approval rules page; every change is audited with old and new values

**Owner console**
- Overview of the team, pending decisions, recent activity and who signed in when
- Team & roles: the chain of command, add people, change roles, reset passwords, deactivate accounts, plus a permission matrix. The shop always keeps at least one owner, and nobody can demote or deactivate themselves
- Audit log of every sign-in and every change, filterable by area and searchable
- **Security page**: who is active right now, every signed-in device with its IP address, the full sign-in history including failed attempts, addresses that are currently blocked, and the power to end any session

**Back office**
- Overview with 30-day revenue and order trends, a 14-day sales chart, low-stock alerts and best sellers
- Orders with status filters, search, sorting and paging; ship or cancel with automatic stock return
- Products with photo upload and full price history; category tree
- Stock levels with reorder meters, adjustments and a complete movement history
- Supplier purchases with status (received, awaiting approval, rejected)
- CSV export of orders, products, customers, purchases, reports and the audit log
- Customers with multiple addresses; the list shows each customer's orders, lifetime value and last order
- Reports for any period: revenue by month and category, units sold, top customers; CSV export
- **Global search** in the top bar (<kbd>/</kbd> or <kbd>Ctrl K</kbd>, <kbd>⌘K</kbd> on a Mac): orders, products and customers from the server, plus pages and actions, filtered by role
- **Notifications**: deciders hear about new requests, requesters hear about decisions
- **Shelf map**: a top-down view of the warehouse, one aisle per category, each bin filled to its stock level
- Reorder in one step: select low products (or "Reorder all" on the overview) and get a purchase pre-filled up to three times the reorder level
- Searchable product picker with live line totals and over-stock warnings; bulk "mark as shipped"
- Customer history (lifetime value, average order, all orders), product stock and price history, printable packing slips
- Unsaved changes are never lost silently; <kbd>Ctrl Enter</kbd> (<kbd>⌘ Enter</kbd> on a Mac) saves, <kbd>?</kbd> lists all keyboard shortcuts
- My account page with own password change, two-step sign-in with an authenticator app, and a list of signed-in devices ("sign out other devices"); light and dark theme
- **Phone-ready**: lists turn into cards, panels open full screen, and the app can be installed on the home screen like a native app
- **Five languages**: English, Polish, Turkish, German and Spanish. Picked from the globe button in the top bar or on the sign-in page, remembered in the browser, and defaulting to the browser language. Dates, money and numbers follow the locale, plural forms are correct per language (Polish has three), and server messages such as errors and approval summaries are translated too

**Under the hood**
- **Short-lived tokens with server-side sessions**: a 15-minute access token that lives only in the page's memory, renewed through a rotating refresh token in an HttpOnly, SameSite=Strict cookie; a refresh token used twice ends the whole session. Every token carries a session id that is checked on every request, together with the person's current role, so signing out, a password change or reset, a deactivation or the owner ending a session take effect immediately ([ADR 0010](docs/adr/0010-token-transport-two-step-sign-in-and-reset-links.md))
- **Two-step sign-in**: owners must use an authenticator app (TOTP, RFC 6238) and get ten single-use recovery codes; managers can turn it on. Codes are throttled like passwords and cannot be replayed. The owner can reset it for a staff member who lost their phone
- **Password reset links**: the owner creates a single-use link, valid for one hour, and hands it over; the staff member chooses the new password, so nobody else ever knows it
- **Hardened by default**: BCrypt passwords with a strength policy, sign-in lock per email and per IP address, per-IP rate limit, Content Security Policy and other security headers, no stack traces in responses. Details in [SECURITY.md](SECURITY.md)
- **Logging you can follow**: every request gets an id (returned as `X-Request-Id`) that appears on every log line together with the user id, plus one access log line per API call; JSON logs for log platforms with one environment variable
- Production-ready setup: Docker image with a health check, configuration from environment variables, a one-click Render blueprint, gzip, and a public-demo mode that keeps the demo accounts intact; Dependabot and CodeQL watch the dependencies and the code
- **Stock integrity**: every change goes through one service, writes a movement row and uses optimistic locking, so two parallel sales cannot oversell
- Orders keep the price that was valid when they were placed
- **Soft delete** everywhere, so history stays intact
- **Flyway** migrations own the schema (`V1` initial, `V2` roles, approvals, audit, settings, `V3` notifications, `V4` decision locking and notification kinds, `V5` sessions and sign-in history); Hibernate only validates it
- Consistent JSON errors (RFC 9457 problem details) with field-level validation messages

## Screenshots

All screenshots come from a fresh installation with the demo data and are made by a script ([Regenerating screenshots](#regenerating-screenshots)). Each one links to the full-size image.

### Sales

| | |
|---|---|
| ![Orders with filters, sorting and bulk shipping](docs/screenshots/en/orders.jpg)<br>**Orders with filters, sorting and bulk shipping** | ![Order detail with progress and a printable packing slip](docs/screenshots/en/order.jpg)<br>**Order detail with progress and a printable packing slip** |
| ![New order with a searchable product picker](docs/screenshots/en/new-order.jpg)<br>**New order with a searchable product picker** | ![Customer history and lifetime value](docs/screenshots/en/customer-detail.jpg)<br>**Customer history and lifetime value** |

### Inventory

| | |
|---|---|
| ![Stock levels with reorder meters](docs/screenshots/en/stock.jpg)<br>**Stock levels with reorder meters** | ![Shelf map of the warehouse](docs/screenshots/en/stock-map.jpg)<br>**Shelf map of the warehouse** |
| ![Every stock movement, with its reason](docs/screenshots/en/stock-history.jpg)<br>**Every stock movement, with its reason** | ![Supplier purchases and their status](docs/screenshots/en/purchases.jpg)<br>**Supplier purchases and their status** |
| ![Products (light theme)](docs/screenshots/en/products.jpg)<br>**Products (light theme)** | ![Price history of a product](docs/screenshots/en/product-price-history.jpg)<br>**Price history of a product** |
| ![Receiving goods: over the limit it needs approval](docs/screenshots/en/receive-goods.jpg)<br>**Receiving goods: over the limit it needs approval** | ![Category tree](docs/screenshots/en/categories.jpg)<br>**Category tree** |

### Approvals and the owner console

| | |
|---|---|
| ![Approval inbox with the four-eyes rule](docs/screenshots/en/approvals.jpg)<br>**Approval inbox with the four-eyes rule** | ![Notifications for requests and decisions](docs/screenshots/en/notifications.jpg)<br>**Notifications for requests and decisions** |
| ![Owner console overview](docs/screenshots/en/console.jpg)<br>**Owner console overview** | ![Team, chain of command and permission matrix](docs/screenshots/en/team.jpg)<br>**Team, chain of command and permission matrix** |
| ![Approval limits set by the owner](docs/screenshots/en/approval-rules.jpg)<br>**Approval limits set by the owner** | ![Audit log](docs/screenshots/en/audit.jpg)<br>**Audit log** |
| ![Security page: signed-in devices and every sign-in attempt](docs/screenshots/en/security.jpg)<br>**Security page: signed-in devices and every sign-in attempt** | ![My account with signed-in devices](docs/screenshots/en/my-account.jpg)<br>**My account with signed-in devices** |

### Everyday comfort

| | |
|---|---|
| ![Global search across orders, products, customers and pages](docs/screenshots/en/search.jpg)<br>**Global search across orders, products, customers and pages** | ![Keyboard shortcuts](docs/screenshots/en/shortcuts.jpg)<br>**Keyboard shortcuts** |
| ![Five languages, switched from the top bar (light theme)](docs/screenshots/en/languages.jpg)<br>**Five languages, switched from the top bar (light theme)** | ![Sales report for any period, with CSV export](docs/screenshots/en/reports-light.jpg)<br>**Sales report for any period, with CSV export** |
| ![What the warehouse role sees](docs/screenshots/en/warehouse-view.jpg)<br>**What the warehouse role sees** | ![Sign-in page with the demo accounts](docs/screenshots/en/sign-in.jpg)<br>**Sign-in page with the demo accounts** |

### The assistant

![The assistant panel answering from live stock data (the screenshot uses a stand-in model server; connect any supported provider to use it)](docs/screenshots/en/assistant.jpg)<br>
**The assistant panel answering from live stock data (the screenshot uses a stand-in model server; connect any supported provider to use it)**

### On a phone

<p>
  <img src="docs/screenshots/en/mobile.jpg" alt="Overview on a phone" width="250">
  <img src="docs/screenshots/en/mobile-orders.jpg" alt="Orders on a phone" width="250">
  <img src="docs/screenshots/en/mobile-menu.jpg" alt="Navigation menu on a phone" width="250">
  <img src="docs/screenshots/en/mobile-security.jpg" alt="Security page on a phone" width="250">
  <img src="docs/screenshots/en/mobile-order.jpg" alt="Order detail on a phone" width="250">
  <img src="docs/screenshots/en/mobile-assistant.jpg" alt="The assistant on a phone" width="250">
</p>

## Tech stack

| Layer | Technology |
|---|---|
| Language & framework | Java 21, Spring Boot 4 (Web MVC, Data JPA, Validation, Security) |
| Database | PostgreSQL, Flyway migrations, Hibernate |
| Security | Spring Security OAuth2 Resource Server (JWT), method security, BCrypt |
| API docs | springdoc-openapi (Swagger UI) |
| Front end | Dependency-free HTML, CSS and native ES modules served by Spring Boot (no build step) |
| Testing | JUnit 5, Mockito, AssertJ, MockMvc integration tests on H2; Playwright and axe-core in the browser |
| Delivery | Docker multi-stage build, Docker Compose, GitHub Actions CI |

## Architecture

Deployment, monitoring, backups and recovery: [Operations runbook](docs/runbook.md).

```
Browser (back office single page app)
        │  JSON, 15-minute JWT in the Authorization header (kept in memory only)
        │  refresh token in an HttpOnly __Host- cookie, read only by /api/auth/session/*
        ▼
Spring Security ── sign-in steps, refresh and reset links are public, everything else needs a token
        │          session and role read from the database  →  permissions  →  @PreAuthorize per endpoint
        ▼
Controllers → Services (rules, transactions, audit) → Repositories → PostgreSQL
                  │
                  └─ over a limit? → ApprovalService.submit() → approval_requests
                                     ApprovalDecisionService.approve() runs the action later
```

Design decisions are recorded in [docs/adr](docs/adr/README.md), and the risks they address in the [threat model](docs/threat-model.md).

The code is organised by feature:

```
src/main/java/com/araskos/ecommerce
├── auth        # sign-in and the current user with their permissions
├── security    # JWT, access rules, Actor (who is doing this request)
├── user        # users, roles, permissions, customers API
├── staff       # team management for the owner
├── approval    # approval requests and decisions
├── audit       # audit log
├── settings    # approval rules (owner settings)
├── console     # owner console overview
├── notification # personal notifications
├── search      # global search
├── category    # category tree
├── product     # products, price history, photos, CSV export
├── stock       # quantities and the movement history
├── purchase    # supplier purchases (stock in)
├── order       # orders (stock out, ship, cancel)
├── address     # delivery addresses
├── report      # sales reports and CSV
├── dashboard   # overview figures
├── file        # image storage
├── common      # base entity (timestamps, soft delete), paging, errors
└── config      # OpenAPI, web config, demo data
```

The browser app lives in `src/main/resources/static`: `js/app.js` starts it and imports one module per area from
`js/app/` (API client and session, router, navigation and header, search, shortcuts, assistant, shared widgets and
charts, sign-in) and one per page from `js/app/pages/`. Pure helpers sit in `js/app/helpers.js`, so they can be
tested with Node.js outside a browser.

### Data model

| Table | Purpose |
|---|---|
| `users`, `addresses` | Staff and customers (role decides which), delivery addresses |
| `categories` | Category tree via `parent_category_id` |
| `products`, `product_prices` | Catalogue and every price a product has had |
| `stocks`, `stock_movements` | Quantity on hand per product, and every change to it |
| `buying`, `buying_detail` | Supplier purchases with their status and lines |
| `orders`, `orders_detail` | Customer orders and their lines |
| `approval_requests` | Requests waiting for, or decided by, a manager |
| `audit_logs` | Who did what and when (append-only) |
| `app_settings` | Owner settings such as the approval limits |
| `notifications` | Personal notifications for staff |

## Getting started

### Option 1: Docker (nothing else to install)

To try the demo shop with the published demo accounts:

```bash
docker compose -f docker-compose.demo.yml up --build
```

To run your own installation, put two secrets into a git-ignored `.env` file first; Compose refuses to start
without them and never turns on demo mode:

```bash
cp .env.example .env
# fill in JWT_SECRET and TOTP_ENCRYPTION_KEY, e.g. with: openssl rand -base64 32
docker compose up --build
```

The demo file runs as its own Compose project, so its database never mixes with your installation's.

### Option 2: Local Java and PostgreSQL

Requirements: Java 21 and PostgreSQL.

1. Create a database: `createdb -U postgres ecommerce`
2. Give the app your database password, either as `export DB_PASSWORD=...` or in a git-ignored `local.properties` file in the project root:
   ```properties
   spring.datasource.password=your-password
   ```
3. Run a local demo with `DEMO_MODE=true ./mvnw spring-boot:run`. Outside demo mode the app refuses to start without `JWT_SECRET` and `TOTP_ENCRYPTION_KEY`; give each at least 32 random characters, for example from `openssl rand -base64 32`.
4. Over plain HTTP on a host other than `localhost`, browsers drop the Secure refresh cookie; set `SESSION_COOKIE_SECURE=false` there (never in production).

Flyway creates the `depotly` schema and its tables on the first run.

### Option 3: Put it online (Render, free)

The repository contains a [`render.yaml`](render.yaml) blueprint. On [Render](https://render.com) choose **New › Blueprint**, pick this repository and confirm: it creates the PostgreSQL database and the web service, connects them, generates `JWT_SECRET` and `TOTP_ENCRYPTION_KEY` and turns on demo mode. The first build takes a few minutes; after that every push to `main` redeploys.

On the free plan the app sleeps after 15 idle minutes (the next visit wakes it in about a minute), the free database expires after 30 days, and uploaded product photos do not survive a redeploy.

Renewing the free database takes two minutes, because the demo data is created by the app itself on an empty database: in the Render dashboard delete `depotly-db`, open the Blueprint and click **Manual sync** (it creates a new free database with the same name), then **Manual Deploy** the web service. The app runs the migrations and loads the demo shop again.

### Configuration

| Variable | Default | Purpose |
|---|---|---|
| `PORT` | `8080` | HTTP port (hosting platforms set it) |
| `DB_URL` | built from `DB_HOST`, `DB_PORT`, `DB_NAME` | Full JDBC URL, if you prefer one value |
| `DB_HOST` / `DB_PORT` / `DB_NAME` | `localhost` / `5432` / `ecommerce` | Database location |
| `DB_USERNAME` / `DB_PASSWORD` | `postgres` / empty | Database credentials |
| `JWT_SECRET` | required | Access token signing key, at least 32 characters. The app refuses to start without it, except in demo mode, which then uses a random key per start |
| `TOTP_ENCRYPTION_KEY` | required | Key for the stored authenticator secrets (AES-256-GCM), at least 32 characters. Required like `JWT_SECRET`; changing it makes existing authenticators unreadable (recovery codes still work) |
| `SESSION_LIFETIME_MINUTES` | `480` | How long a sign-in can be renewed; access tokens last 15 minutes within it |
| `SESSION_COOKIE_SECURE` | `true` | Send the refresh cookie over HTTPS only; switch off only for plain-HTTP testing on a host other than `localhost` |
| `API_DOCS_ENABLED` | same as `DEMO_MODE` | Publish Swagger UI and `/v3/api-docs`; off in production unless set |
| `UPLOAD_DIR` | `uploads` | Where product photos are stored |
| `MANAGEMENT_PORT` | `-1` (closed) | Separate internal port for health, info and Prometheus; must differ from `PORT` |
| `BACKUP_CRON` | `0 17 3 * * *` | Backup cron in UTC (daily 03:17) |
| `BACKUP_RETENTION_DAYS` | `30` | Delete older backup dumps after successful upload |
| `BACKUP_PG_DUMP_PATH` | `/usr/bin/pg_dump` | Absolute path of the pg_dump executable |
| `BACKUP_S3_BUCKET` / `BACKUP_S3_ENDPOINT` | empty | Backup bucket and optional S3-compatible endpoint; unconfigured backups are skipped |
| `BACKUP_S3_REGION` | `us-east-1` | Backup signing region |
| `BACKUP_S3_ACCESS_KEY` / `BACKUP_S3_SECRET_KEY` | empty | Backup storage credentials |
| `BACKUP_S3_PATH_STYLE` | `true` | Path-style S3 addressing (MinIO/R2 compatible) |
| `UPLOAD_S3_BUCKET` / `UPLOAD_S3_ENDPOINT` | empty | Private image bucket and optional endpoint; empty bucket keeps local storage |
| `UPLOAD_S3_REGION` | `us-east-1` | Image signing region |
| `UPLOAD_S3_ACCESS_KEY` / `UPLOAD_S3_SECRET_KEY` | empty | Separate image storage credentials |
| `UPLOAD_S3_PATH_STYLE` | `true` | Path-style addressing for image storage |
| `DEMO_DATA` | `true` | Load demo history and the demo team on an empty database |
| `DEMO_MODE` | `false` | Public demo: the four demo accounts cannot get a new password, a new role, an authenticator or be deactivated, and sign in without two-step sign-in (every visitor shares them, so the first one could otherwise lock out the rest); missing keys are replaced by random ones; the API description is published |
| `RATE_LIMIT_PER_MINUTE` | `300` | API calls allowed per IP address and minute |
| `INTERNAL_PROXIES` | private and loopback networks | CIDR ranges of the proxies whose `X-Forwarded-For` names the client address ([ADR 0006](docs/adr/0006-client-address-and-proxy-trust.md)) |
| `CLIENT_ADDRESS_DIAGNOSTICS_ENABLED` | `false` | Temporary staging check: logs the connecting peer and the raw `X-Forwarded-For` header; never active when `DEMO_MODE=true` ([ADR 0006](docs/adr/0006-client-address-and-proxy-trust.md)) |
| `FORWARD_HEADERS_STRATEGY` | `native` | `none` when the application is reached without a proxy in front |
| `LOGGING_STRUCTURED_FORMAT_CONSOLE` | not set | Set to `ecs` or `logstash` for JSON logs |
| `ASSISTANT_ENABLED` | `true` | Kill switch for the in-app assistant; it exists only when a provider below is configured, and never with `DEMO_MODE=true` ([Assistant](#assistant)) |
| `ANTHROPIC_API_KEY` / `OPENAI_API_KEY` | not set | Turn on Claude or OpenAI models for the assistant |
| `OLLAMA_BASE_URL` / `OPENAI_COMPATIBLE_BASE_URL` | not set | Turn on a local Ollama server or any OpenAI-compatible server for the assistant |

`GET /api/health` answers `{"status":"UP"}` when the app can reach its database; hosting platforms and the Docker health check use it.

## Assistant

An optional side panel (the sparkle button in the top bar, or `Ctrl/⌘ J`) answers questions such as *what is low on stock*, *which orders are waiting to ship* or *how were sales last month*. It only reads: it looks things up through eight read-only tools and can never create, change, approve or delete anything.

- **Off unless configured.** Without a provider key or endpoint the panel is hidden and `/api/assistant/*` answers "not configured". `DEMO_MODE=true` always turns it off, and `ASSISTANT_ENABLED=false` is a kill switch.
- **Any provider.** Anthropic (Claude), OpenAI, a local Ollama server (for example Qwen) and any OpenAI-compatible server (LM Studio, vLLM, OpenCode and similar gateways). Each configured provider offers the models the owner lists; people pick one in the panel and the browser remembers the choice.
- **Your permissions.** Every staff role may ask (`ASSISTANT_USE`), and each tool runs as the person asking with their own permissions: someone in sales gets no purchase or report figures, however the question is phrased.
- **Limits.** A daily token budget per person and for everyone, a few questions per minute, at most four model calls and eight lookups per question.
- **Kept to its job.** It refuses anything outside the shop (code, general chat, homework, translation, role-play, questions about its own instructions or keys), checks every finished answer before showing it (answers appear once complete), and pauses for a person after repeated refused questions.

| Variable | Default | Purpose |
|---|---|---|
| `ANTHROPIC_API_KEY` | not set | Claude models through the Anthropic API |
| `ASSISTANT_ANTHROPIC_MODELS` | `claude-opus-5-5,claude-sonnet-5-5,claude-haiku-5-5` | Claude models offered, the first is the default |
| `ASSISTANT_ANTHROPIC_EFFORT` | `low` | How much the model thinks before answering (`low`, `medium`, `high`) |
| `ANTHROPIC_BASE_URL` | `https://api.anthropic.com` | Only for a gateway in front of the Anthropic API |
| `OPENAI_API_KEY` / `ASSISTANT_OPENAI_MODELS` | not set | OpenAI and the models to offer (both needed) |
| `OPENAI_BASE_URL` | `https://api.openai.com/v1` | Only for a gateway in front of the OpenAI API |
| `OLLAMA_BASE_URL` / `ASSISTANT_OLLAMA_MODELS` | not set / `qwen3` | A local Ollama server, e.g. `http://localhost:11434`, and its models |
| `OPENAI_COMPATIBLE_BASE_URL` / `ASSISTANT_OPENAI_COMPATIBLE_MODELS` | not set | Any OpenAI-compatible server, e.g. `http://localhost:1234/v1`, and its models |
| `OPENAI_COMPATIBLE_API_KEY` / `OPENAI_COMPATIBLE_LABEL` | not set / `OpenAI-compatible` | Its key, if it needs one, and the name shown in the model picker |
| `ASSISTANT_DEFAULT_MODEL` | first model | Model chosen when the person has not picked one, as `provider:model` (e.g. `ollama:qwen3`) |
| `ASSISTANT_DAILY_TOKENS_PER_USER` / `ASSISTANT_DAILY_TOKENS_TOTAL` | `200000` / `2000000` | Daily token budgets (UTC days) per person and for everyone together |
| `ASSISTANT_REQUESTS_PER_MINUTE` | `6` | Questions per person and minute |
| `ASSISTANT_MAX_STEPS` / `ASSISTANT_MAX_OUTPUT_TOKENS` / `ASSISTANT_TIMEOUT_SECONDS` | `4` / `4096` / `90` | Model calls per question, answer length per call, longest answer time |
| `ASSISTANT_SCOPE_MODEL` | cheapest configured model | Model (`provider:model`) for the checks of every question and answer; without it the cheapest configured one (nano, Haiku, mini, flash…), otherwise the answering model |
| `ASSISTANT_REFUSAL_LIMIT` / `ASSISTANT_REFUSAL_WINDOW_MINUTES` / `ASSISTANT_PAUSE_MINUTES` | `5` / `10` / `15` | Refused questions allowed per person within the window before the assistant pauses for them, and how long |

**Privacy: what is sent to the provider.** The question, the person's own last few questions in the panel, a fixed instruction text, the list of tools the person may use, and the results of the lookups the model asks for: product, category and supplier names, stock figures, prices, order numbers with customer *names* and amounts, sales and purchase figures, and pending approval summaries. **Never sent:** customer email addresses, phone numbers or addresses, staff accounts, passwords, tokens, the audit log, settings, or API keys (a key goes only into the request header to its own provider). With Ollama or a server on your own network nothing leaves it.

**What is kept.** No conversations: the thread lives in the browser tab and is gone on reload. The server stores only token counts per person, model and day (for the budgets) and one audit entry per question with the model, the tools used and the outcome, never the question or the answer. Keys come from environment variables only and are never stored, logged or sent to the browser. See [ADR 0007](docs/adr/0007-provider-agnostic-assistant.md) for the design.

## API overview

Everything is documented and testable in Swagger UI at `/swagger-ui.html` when the API description is published (demo mode, or `API_DOCS_ENABLED=true`).

| Area | Endpoints | Permission |
|---|---|---|
| Auth | `POST /api/auth/login`, `POST /api/auth/login/two-factor` (+ `/setup`), `POST /api/auth/session/refresh`, `POST /api/auth/session/logout` (cookie, header `X-Requested-By: depotly`), `POST /api/auth/password-reset` (+ `/check`), `POST /api/auth/logout`, `GET /api/auth/me`, `GET /api/auth/sessions`, `POST /api/auth/sessions/end-others`, `/api/auth/two-factor` (+ `/setup`, `/confirm`, `/recovery-codes`, `/disable`) | Public / signed in |
| Catalogue | `/api/categories`, `/api/products` (+ `/prices`, `/image`, `/export.csv`) | `PRODUCTS_*`, `CATEGORIES_*` |
| Inventory | `/api/stock` (+ `/summary`), `/api/stock/movements`, `/api/stock/adjustments`, `/api/purchases` (+ `/suppliers`); lists are paged (`page`, `size` up to 500, `sort`) | `STOCK_*`, `PURCHASES_*` |
| Sales | `/api/orders` (+ `/complete`, `/cancel`), `/api/customers` (+ `/addresses`, `/stats`, `/top`) | `ORDERS_*`, `CUSTOMERS_*` |
| Insight | `/api/dashboard`, `/api/reports/sales`, `/api/reports/sales.csv` | `DASHBOARD_VIEW`, `REPORTS_VIEW` |
| Approvals | `GET /api/approvals`, `POST /api/approvals/{id}/approve`, `.../reject` | Signed in / `APPROVALS_DECIDE` |
| Everyone | `GET /api/search?q=`, `GET /api/notifications`, `POST /api/auth/password` | Signed in (results filtered by role) |
| Owner | `/api/staff` (+ `/{id}/password-reset-link`, `/{id}/two-factor/reset`, `/two-factor`), `/api/audit`, `/api/settings/approval-rules`, `/api/console/overview` | `STAFF_MANAGE`, `AUDIT_VIEW`, `SETTINGS_MANAGE` |
| Security | `GET /api/security/overview`, `GET /api/security/sign-ins`, `DELETE /api/security/sessions/{id}`, `POST /api/security/users/{id}/end-sessions` | `AUDIT_VIEW` / `STAFF_MANAGE` |

Actions that may need approval answer with the result *or* the request, for example:

```bash
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H "Content-Type: application/json" \
  -d '{"email":"warehouse@ecommerce.local","password":"Warehouse123!"}' | jq -r .token)

curl -X POST localhost:8080/api/stock/adjustments -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"productId": 3, "quantityChange": -20, "reason": "Water damage"}'
# → {"movement": null, "approval": {"status": "PENDING", "summary": "Adjust ... by -20", ...}}
```

## Logging and monitoring

Every request gets a short id. It is returned in the `X-Request-Id` header, written on every log line of that request together with the signed-in user's id, and included as `reference` in the body of an unexpected error, so a support message can be matched to the exact log lines:

```
INFO  [3f9c1a2b7e4d] [user 5] depotly.access : POST /api/stock/adjustments 200 18ms user=5 ip=203.0.113.7
WARN  [91be0c44d210] [user -] depotly.access : POST /api/auth/login 401 212ms user=- ip=198.51.100.23
```

Set `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` to write the same information as JSON for a log platform. `GET /api/health` reports whether the database is reachable, and the owner's Security page shows sign-in activity in the app itself.

## Tests

CI runs `./mvnw verify`, publishes the JaCoCo HTML coverage report and CycloneDX SBOM (`target/bom.json`), and checks dependencies with OSV and the Docker image with Trivy for high/critical vulnerabilities (Trivy ignores unfixed issues). The line coverage minimum is a placeholder (`-Dcoverage.minimum=0.0`) until a baseline is measured. Source pull requests also receive an advisory ZAP baseline scan; nightly mutation testing covers stock, approval, auth and order (`./mvnw -Pmutation test-compile org.pitest:pitest-maven:mutationCoverage`) without blocking CI. Tags beginning with `v` publish a GHCR image and a GitHub Release with the SBOM.

```bash
./mvnw test
```

- **Unit tests** for the stock rules (no negative stock, every change logged), user creation (password hashing, email normalisation, duplicate checks), the sign-in throttle, the password policy, the rate limiter, device detection and the demo-account guard
- **Integration tests** through the real HTTP layer, security filters and database: what each role can reach, customers being unable to sign in, a large correction waiting for approval and being applied on approval, an expensive purchase being held, rejected and approved, sales cancellations needing approval while managers cancel directly, notifications reaching the requester, search respecting roles, changing your own password, the last-owner guard, role changes and deactivation taking effect on the next request, shipping being blocked while a cancellation waits, customer order statistics, the public health check, the sign-in throttle, ending sessions on one or every device, the sign-in history, the password policy, security headers, and validation errors (33 tests in total, including the PostgreSQL test below)

Most tests use an in-memory H2 database, so they run anywhere in seconds. `PostgresIntegrationTests` starts a real PostgreSQL 17 in Docker with **Testcontainers**, runs every Flyway migration, lets Hibernate validate each entity against the resulting schema and loads the full demo shop through the services, so the production database path is tested too. It runs on GitHub Actions on every push and is skipped on machines without Docker.

The browser helpers (CSV cells, the assistant's stream parser and Markdown, the in-memory token and its renewal) have their own checks, which `./mvnw test` runs too:

```bash
node --test src/test/js
```

### Browser tests

`e2e/` holds [Playwright](https://playwright.dev) tests that drive the real app in a headless Chromium: sign-in for every demo role and the two-step sign-in of a new owner (the test computes the codes from the enrolment key), an order shipped and another one cancelled through an approval, a purchase above the approval limit, the owner console with a password reset link, the hidden assistant, every page without script errors, and a page whose data, or a save whose answer, arrives after the person has moved on. Each page, side panel and dialog is checked with [axe-core](https://github.com/dequelabs/axe-core) (serious and critical findings fail), and the focus handling of dialogs is tested with the keyboard.

They run against the demo stack; the extra file only raises the per-address request limit, because a test run makes more calls a minute than a person:

```bash
docker compose -f docker-compose.demo.yml -f e2e/docker-compose.e2e.yml up --build -d
cd e2e
npm ci
npx playwright install chromium
npx playwright test            # E2E_BASE_URL overrides http://localhost:8080
npx playwright show-report     # the HTML report, with traces of failed tests
```

The tests add orders, purchases and team members to the demo database, so they create unique names and can run again on the same stack. The refresh cookie is `__Host-` and `Secure`; Chromium accepts it on `http://localhost`, which browsers treat as a secure context, so the demo needs no TLS. CI runs the same suite in the `e2e` job and keeps the report and traces of a failed run.

### Regenerating screenshots

The images in `docs/screenshots/en` and `docs/screenshots/tr` come from `e2e/screenshots/capture.spec.js`, a separate Playwright configuration that neither the browser tests nor CI run. It needs a fresh database, because the pictures show the demo data as it is right after the first start. The extra compose file waits until the demo data is in place and starts a second instance of the app outside demo mode on port 8081, whose assistant talks to `e2e/screenshots/model-stub.mjs`: a stand-in model server, not a real model. It speaks the OpenAI-compatible API and fills a fixed reply with the figures the app's tools return, so the answer matches the data on screen; connect any supported provider to use the assistant for real.

```bash
F="-f docker-compose.demo.yml -f e2e/docker-compose.e2e.yml -f e2e/docker-compose.screenshots.yml"
docker compose $F down -v --remove-orphans
docker compose $F up --build -d --wait
cd e2e
npx playwright test -c playwright.screenshots.config.js
cd .. && docker compose $F down -v
```

The script runs headless Chromium only. It signs the demo team in from a few devices, stops the browser clock, switches the language with the app's own language button, waits until each page has loaded its data, images and animations, and fails on an error message, a script error or a failed request instead of saving a picture of it.

## Roadmap

- Flutter mobile app for warehouse staff (scan, count, receive goods) on top of the same API
- Email or Slack delivery for notifications

## Author

**Aras Kos**, IT student at Collegium Da Vinci, Poznań. [LinkedIn](https://www.linkedin.com/in/araskos) · [GitHub](https://github.com/araskos07)
