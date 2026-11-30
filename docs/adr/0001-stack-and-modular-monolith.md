# 1. Stack and modular-monolith layout

Date: 2026-11-30 · Status: accepted

## Context

Depotly is a back office for one shop: products and prices, stock, supplier purchases, orders, customers,
approvals, an audit log, staff management and reports. It is run by a small team, hosted on a free or
low-cost platform, and should be easy to start locally with nothing but Docker. Most of its rules cross
feature lines: an order takes stock, a large stock change becomes an approval request, every change writes
an audit row. Those rules need one transaction around them, and the data is relational (orders have
lines, products have a price history, categories form a tree).

## Decision

- **One deployable application** (a modular monolith), Java 21 with Spring Boot 4 (Web MVC, Data JPA,
  Validation, Security), packaged as a single jar and a single Docker image
  ([`Dockerfile`](../../Dockerfile), [`docker-compose.yml`](../../docker-compose.yml)).
- **Organised by feature, not by layer.** Each package under
  [`src/main/java/com/araskos/ecommerce`](../../src/main/java/com/araskos/ecommerce) holds its own
  controller, service, repository, entities and DTOs: `product`, `stock`, `purchase`, `order`, `approval`,
  `audit`, `staff`, `session`, `throttle` and so on. Shared pieces live in `common` (base entity with
  timestamps and soft delete, paging, error handling), `security` (JWT, `Actor`) and `config`.
  Features call each other through services, never through another feature's repository; for example
  [`ApprovalDecisionService`](../../src/main/java/com/araskos/ecommerce/approval/ApprovalDecisionService.java)
  runs an approved action through `PurchaseService`, `StockService` or `OrderService`.
- **PostgreSQL** is the only stateful dependency. It holds the business data and also the shared
  counters and scheduler locks ([ADR 0005](0005-persistent-throttling.md)), so no cache or queue has to be
  run and secured next to it.
- **A dependency-free single-page app** in [`src/main/resources/static`](../../src/main/resources/static)
  (HTML, CSS and vanilla JavaScript), served by the same application. There is no build step, no
  `node_modules` and no second origin, so the Content Security Policy can stay at `'self'` and the API needs
  no CORS configuration.
- The API is documented with springdoc-openapi (Swagger UI) from the controllers themselves.

## Consequences

- One transaction covers a whole business action, including its approval request and audit row, so a
  failure leaves nothing half done.
- One process to deploy, monitor and back up; the free hosting plan runs it as a single container.
- Feature packages keep related code together, but the boundaries are a convention: nothing in the build
  stops one package from using another's internals. Reviews have to keep cross-feature calls going through
  services.
- The front end started as one large script. It is now split into native ES modules, one per area and page,
  loaded by [`app.js`](../../src/main/resources/static/js/app.js) without a build step. It still has no type
  checks; browser behaviour is covered by helper checks under Node.js and by Playwright tests in `e2e/`.
- Scaling out means running more identical instances; every piece of shared state is already in
  PostgreSQL, so that works without code changes.

## Alternatives considered

- **Microservices per feature.** Rejected: the features share transactions (order and stock, approval and
  action, any change and its audit row), and splitting them would need distributed transactions or
  compensation logic for a single-shop workload.
- **A layered layout** (`controllers`, `services`, `repositories`). Rejected: a change to one feature would
  touch many packages, and the feature boundaries would be invisible.
- **A front-end framework with a build pipeline** (React, Angular). Rejected for now: it adds a toolchain,
  a dependency tree to keep patched and a separate deployment for an interface that is mostly forms and
  tables. Splitting the single script into native ES modules was the expected next step and has since been done.
- **MySQL or a document store.** PostgreSQL was chosen for its transactional guarantees, partial unique
  indexes (used for "one pending request per target"), `ON CONFLICT` and row locks, and because the common
  hosting platforms offer it managed.
