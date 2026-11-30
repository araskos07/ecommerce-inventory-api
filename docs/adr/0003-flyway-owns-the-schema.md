# 3. Flyway owns the schema, Hibernate only validates it

Date: 2026-11-30 · Status: accepted

## Context

The schema carries rules that JPA annotations cannot express or that Hibernate would not generate the same
way: check constraints (stock never negative), partial unique indexes (one pending approval per action and
record), a dedicated schema name, indexes for the sign-in history, and data changes such as adding version
columns with a default to existing rows. Letting Hibernate create or update tables (`ddl-auto=update`)
silently skips such details, cannot drop or rename anything safely and leaves no record of what changed
when. The production database is a managed PostgreSQL that is upgraded in place on every deploy.

## Decision

- **Versioned SQL migrations are the only way the schema changes.** They live in
  [`src/main/resources/db/migration`](../../src/main/resources/db/migration) (`V1__initial_schema.sql` to
  `V8__persistent_throttling.sql`), run by Flyway at startup into the `depotly` schema
  (`spring.flyway.schemas=depotly`). A released migration is never edited; every change is a new file.
- **Hibernate validates.** `spring.jpa.hibernate.ddl-auto=validate` and
  `hibernate.default_schema=depotly` in
  [`application.properties`](../../src/main/resources/application.properties): the application refuses to
  start if an entity and the schema disagree, instead of altering the database.
- `spring.jpa.open-in-view=false`, so no lazy loading happens outside a service transaction.
- Code that needs SQL Hibernate cannot produce (`INSERT ... ON CONFLICT DO NOTHING`,
  `SELECT ... FOR UPDATE` on counters) uses plain JDBC against the same tables and keeps to SQL that both
  PostgreSQL and the H2 test database understand
  ([`DatabaseCounterStore`](../../src/main/java/com/araskos/ecommerce/throttle/DatabaseCounterStore.java)).

## Consequences

- The schema history is reviewable in pull requests and identical on every environment.
- A schema change is two edits (migration and entity) and both must agree, or startup fails early.
- The fast test suite runs on in-memory H2 with `ddl-auto=create-drop` and Flyway off
  ([`src/test/resources/application.properties`](../../src/test/resources/application.properties)), so it
  does not prove the migrations. [`PostgresIntegrationTests`](../../src/test/java/com/araskos/ecommerce/PostgresIntegrationTests.java)
  starts a real PostgreSQL in a container, runs every migration and starts the application with
  `ddl-auto=validate`, exactly as in production; that test is the gate for migration changes.
- Constraints in SQL (checks, partial unique indexes) back up the service rules: a bug or race in Java
  hits a database error instead of corrupting data.
- Rolling back a release does not roll back its migrations. Migrations are written to be backward
  compatible with the previous release where possible (new columns get defaults, nothing is dropped in the
  same release that stops using it).

## Alternatives considered

- **`ddl-auto=update`.** Rejected: no history, no review, no way to express partial indexes or checks, and
  unsafe for renames and drops.
- **Liquibase.** Equivalent capability; Flyway's plain SQL files are simpler to read and review for a
  single-database project.
- **Running the H2 suite with Flyway.** Rejected for the fast suite: the migrations use PostgreSQL-specific
  SQL, and keeping them H2-compatible would limit what the production schema can use. The PostgreSQL
  container test covers them instead.
