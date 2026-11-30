# Operations runbook

## Deploy and configure

Build and test with Java 21 and Maven (`./mvnw verify`), then build the Dockerfile and deploy the image to Render or another container host. Keep `DEMO_MODE=false` and normally `DEMO_DATA=false` in production. Provision PostgreSQL, set `DB_URL` (a JDBC PostgreSQL URL), `DB_USERNAME`, `DB_PASSWORD` a stable, random `JWT_SECRET` and `TOTP_ENCRYPTION_KEY` of at least 32 characters each; outside demo mode the application refuses to start without them. Leave `API_DOCS_ENABLED` unset unless the API description should be public. Store credentials in the host's secret settings. Flyway migrates the `depotly` schema at startup; Hibernate validates it. Take a backup before migrations and confirm database connectivity and the current schema version before promoting a release.

Render routes the public listener through `PORT`. Keep its health check at `/api/health`; that endpoint is unchanged. If using local photos, attach persistent storage at `UPLOAD_DIR`. Container filesystems are otherwise disposable. Multi-instance deployments should use the shared S3 image backend. Keep the management listener internal: Render's public web routing must point only to `PORT`. If a private metrics collector cannot reach a second port, leave management HTTP disabled and use the public health check plus logs. Never add a public management route as a workaround.

Operational defaults live in `src/main/resources/operability.properties`, loaded by `OperabilityConfig`. Application properties and environment overrides take precedence.

| Variable | Default | Meaning |
|---|---|---|
| `MANAGEMENT_PORT` | `-1` | Disable management HTTP; set a distinct port to enable it |
| `BACKUP_CRON` | `0 17 3 * * *` | Six-field Spring cron, UTC; daily 03:17 |
| `BACKUP_RETENTION_DAYS` | `30` | Positive number of days; prune only older dumps after a successful upload |
| `BACKUP_PG_DUMP_PATH` | `/usr/bin/pg_dump` | Absolute path of the pg_dump executable in the image |
| `BACKUP_S3_BUCKET` | empty | Backup destination bucket |
| `BACKUP_S3_ENDPOINT` | empty | Optional S3-compatible endpoint; empty uses AWS |
| `BACKUP_S3_REGION` | `us-east-1` | Signing region; use the provider's required value, e.g. `auto` for R2 |
| `BACKUP_S3_ACCESS_KEY`, `BACKUP_S3_SECRET_KEY` | empty | Dedicated backup credentials |
| `BACKUP_S3_PATH_STYLE` | `true` | Path-style addressing, suitable for MinIO; change if the provider requires it |
| `UPLOAD_S3_BUCKET` | empty | Empty selects local disk; nonempty selects S3 |
| `UPLOAD_S3_ENDPOINT` | empty | Optional upload storage endpoint |
| `UPLOAD_S3_REGION` | `us-east-1` | Upload signing region |
| `UPLOAD_S3_ACCESS_KEY`, `UPLOAD_S3_SECRET_KEY` | empty | Separate upload credentials |
| `UPLOAD_S3_PATH_STYLE` | `true` | Upload path-style addressing |

## Health and metrics

Management HTTP is closed by default (`management.server.port=-1`). Once `MANAGEMENT_PORT` is set, only `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/info` and `/actuator/prometheus` are exposed on that separate listener. Startup rejects a management port equal to the public port. Liveness checks the process state; readiness includes the database and returns 503 when it is unavailable. Details are hidden. No additional `/livez` or `/readyz` paths are published on the public listener. JMX endpoint exposure is disabled, and every other endpoint (heapdump, env, configprops, loggers, threaddump and the rest) is switched off entirely.

Restrict the second port at the network boundary to the metrics collector and operational probes; the endpoints do not require a login. For host-local scraping, override `management.server.address=127.0.0.1` in deployment properties. Otherwise use a private network and firewall rules. The `info` response is empty unless explicit safe application information is supplied. Do not enable environment or build-secret information.

Prometheus includes standard JVM/HTTP metrics and these application metrics (counters acquire `_total` in the scrape):

| Micrometer name | Prometheus name | Meaning |
|---|---|---|
| `depotly.approvals.pending` | `depotly_approvals_pending` | Current pending approvals; queried at scrape time |
| `depotly.signins.refused` | `depotly_signins_refused_total` | Refused sign-ins by `reason`: `unknown_account`, `wrong_password`, `not_staff`, `locked` |
| `depotly.http.conflicts` | `depotly_http_conflicts_total` | 409 responses produced by the common exception handler |
| `depotly.assistant.calls` | `depotly_assistant_calls_total` | Product assistant answer requests started |
| `depotly.assistant.refusals` | `depotly_assistant_refusals_total` | Product assistant refusals that count toward strikes, by `reason` (`out_of_scope`, `blocked`) |

Counters reset on process restart; use rates/increases across instances. No metric labels contain email addresses, user IDs, questions or credentials. Provider outages do not count as assistant strikes/refusals.

## Backups

Backups require a bucket, region, access key and secret key. Without that configuration the job is absent, emits one startup info message, and performs no dump, S3 or ShedLock work. A custom endpoint is optional for AWS. Use a private bucket, encrypted storage and TLS for remote endpoints. Grant the backup identity only put/list/delete permissions for `depotly-backups/` in its dedicated bucket. Versioned buckets require a separate lifecycle policy for noncurrent versions: deleting a current object does not erase previous versions.

The daily job uses the existing database ShedLock (`databaseBackup`, maximum two hours, minimum one minute). It runs `pg_dump --format=custom` against the configured datasource and uploads `depotly-backups/<UTC timestamp>-<unique id>.dump`. Only after upload succeeds does it paginate and delete `.dump` objects in that prefix whose last-modified time is older than retention. Other objects and buckets are untouched. Do not share this prefix across unrelated databases. Retention runs only with successful backups; configure bucket lifecycle rules as an additional safeguard.

The dump process has a 45-minute limit, storage calls have timeouts, and pruning has a bounded time budget. Dumps use a temporary file that is removed in a finally block. Provision enough temporary disk space for a complete database dump and keep it private. `PGPASSWORD` is passed through the child environment, never command arguments. Process diagnostics and storage exception messages are not logged. Monitor the fixed success/failure messages and independently alert when the newest object is older than 26 hours. The job does not replay missed schedules when the host was asleep or down.

The runtime image now installs `postgresql-client`; this increases image size (the exact increase depends on the base image and package repository). Confirm `pg_dump --version` in the built image and ensure it is at least the server's major version; package defaults may lag a newer managed PostgreSQL server. Pin/install a matching client before deploying against such a server. This job supports host-based `jdbc:postgresql://host:port/database` URLs, datasource username/password, and `sslmode`, `sslrootcert`, `sslcert`, `sslkey` query parameters. `currentSchema` is ignored so the entire database, including Flyway and ShedLock, is backed up. Other JDBC options and multi-host URLs require adaptation; they fail the backup rather than silently changing connection behavior. Explicitly set `sslmode=require` or `verify-full` as appropriate for the database service.

Database dumps contain business and account data. Restrict bucket access and download access, and test restore access separately. Photo objects are separate from database backups: enable bucket versioning/replication or back up local `UPLOAD_DIR` separately. Database backups alone cannot restore photos.

## Restore drill

Run this drill regularly and after changing backup storage or PostgreSQL versions. Use an isolated PostgreSQL instance and a client version compatible with both the dump and target. Never point the drill at production. Download a recent dump with the storage provider's CLI using a restricted recovery identity; keep its credentials outside shell history. For S3-compatible storage, set its endpoint and region in the CLI configuration. Save the object as `backup.dump`.

```sh
# Set PGHOST, PGPORT, PGUSER and PGPASSWORD securely for the isolated server.
pg_restore --list backup.dump > restore-manifest.txt
createdb depotly_restore_drill
pg_restore --exit-on-error --single-transaction --no-owner --no-privileges \
  --dbname=depotly_restore_drill backup.dump
psql --dbname=depotly_restore_drill -c 'SELECT version, success FROM depotly.flyway_schema_history ORDER BY installed_rank;'
```

Check the command exit codes, schema, representative row counts and business totals. Point an isolated deployment of the matching release at `depotly_restore_drill`; disable backups (`BACKUP_S3_BUCKET` empty), demo seeding and external integrations, and use a separate upload bucket or read-only copy. Verify `/api/health`, readiness, a staff sign-in, products, orders and photo URLs. Confirm migrations validate before upgrading the restored deployment. Restored ShedLock rows may still have future lock expiry times; allow those to expire before validating schedules. Record the dump timestamp, restore duration, checks performed, recovery-point gap and any missing images. Destroy the drill database and local dump afterward according to the data-retention policy.

For a real recovery, stop writes, preserve the damaged database for investigation, restore into a new empty database, verify it, update datasource settings, and restart all instances together. Avoid restoring over a live application database. Keep the previous database until recovery is accepted.

## Rotate JWT_SECRET

Generate a new cryptographically random secret of at least 32 characters, save it in the deployment's secret store, and restart/redeploy every instance together. The application uses one signing key; rotation invalidates the existing 15-minute access tokens. Browsers renew them with their refresh cookie (refresh tokens are random values stored as hashes, not signed with this key), so open sessions continue; to force everyone to sign in again, end the sessions on the owner's Security page as well. Mixed old/new keys across instances cause intermittent 401 responses, so use a coordinated cutover or maintenance window. Verify a fresh sign-in works and an old token fails. Remove the previous key from deployment settings and do not print either key in logs or tickets.

## TOTP_ENCRYPTION_KEY

This key encrypts the stored authenticator secrets of two-step sign-in. Keep it as stable as the database: after a change no existing authenticator code can be checked. People with two-step sign-in then sign in with one of their recovery codes, and an owner resets the authenticator of anyone who has none left (Team & roles, Two-step sign-in, Reset); the next sign-in of an owner sets up a new one. If the only owner has no recovery code left, put the previous key back. Never print the key in logs or tickets.

## Product assistant kill switch

Set `ASSISTANT_ENABLED=false` and restart every instance. Check the assistant availability response and confirm new questions cannot run. `DEMO_MODE=true` also disables the feature, but use the explicit kill switch for production incidents. For provider incidents, check timeouts, quotas, token budgets and provider availability; avoid logging questions, answers or API keys. Restore service by setting `ASSISTANT_ENABLED=true` and redeploying after the cause is resolved.

## When an alert fires

- **Readiness down:** database reachability/TLS/credentials, connection pool saturation, migration errors and database capacity. Use liveness to distinguish a process failure; avoid restart loops during database outages.
- **High latency or 5xx:** request IDs in access/error logs, recent releases, JVM heap/GC, threads, CPU, connection pool and database locks. Correlate with infrastructure events.
- **Sign-in refusals:** compare reason rates and the security page's attempts. Check credential attacks, shared-IP lockouts and unexpected account changes; do not put addresses or passwords into metric labels.
- **409 surge:** inspect affected operations, optimistic locking, duplicate submissions and concurrent edits. Do not disable integrity checks to suppress an alert.
- **Pending approvals growing:** verify manager coverage and stuck approval workflows, then compare backlog age with normal traffic.
- **Assistant refusals/failures:** check scope violations, pause limits, kill-switch state, provider health and token budgets. Provider outages are separate from scope strikes.
- **Backup missing/failing:** inspect newest object time, startup skip message, UTC schedule, host uptime, ShedLock expiry, `pg_dump` version, disk space, datasource TLS and bucket permissions/connectivity. Confirm recovery with a restore drill after fixing it.
- **Photos unavailable:** verify selected backend, persistent volume or bucket/key existence, private-bucket read permissions, signing region, endpoint and content type. S3 photos are streamed through `/uploads/products/...`; public bucket access is unnecessary. Switching an existing deployment from local disk to S3 requires copying existing `products/` keys before cutover; switching back requires copying them to `UPLOAD_DIR`.

Framework references: [Spring Boot management HTTP configuration](https://docs.spring.io/spring-boot/reference/actuator/monitoring.html) and [AWS SDK v2 endpoint configuration](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/endpoint-config.html). Actuator and Micrometer versions are managed by the existing Boot 4.2.0 parent; S3 is pinned to AWS SDK v2 2.55.12. The management property names were checked against cached Boot 4.2.0 configuration metadata. Dependency resolution, compilation and runtime behavior still require the Maven/HTTP checks described above.
