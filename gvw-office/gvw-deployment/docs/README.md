# gvw-deployment Documentation

`gvw-deployment` is a Go service that orchestrates the GVW release lifecycle on the production server: it builds the frontend and backend from a git commit, generates a JSON schema of the Java data models, runs CouchDB document migrations, and performs a zero-downtime-ish deployment with automatic rollback.

It exposes a small localhost-only HTTP API that the Java backend calls to trigger builds, migration dry-runs, and deployments, and reports status back to the Java backend via `PATCH /internal/deployment/{id}/status`.

## Table of Contents

- [Architecture Overview](#architecture-overview)
- [Quick Start](#quick-start)
- [Configuration](#configuration)
  - [config.json reference](docs/config.md)
- [HTTP API](docs/api.md)
  - [Endpoints](docs/api.md#endpoints)
  - [Middleware & security](docs/api.md#middleware--security)
  - [Outbound clients](docs/api.md#outbound-clients)
- [Build System](docs/build.md)
  - [Pipeline](docs/build.md#pipeline)
  - [Git clone strategy](docs/build.md#git-clone-strategy)
  - [Model schema generation](docs/build.md#model-schema-generation)
- [Migration System](docs/migration.md)
  - [Migration model & actions](docs/migration.md#migration-model--actions)
  - [Field path syntax](docs/migration.md#field-path-syntax)
  - [Dry run vs. real run](docs/migration.md#dry-run-vs-real-run)
  - [Backup & restore](docs/migration.md#backup--restore)
- [Deployment Pipeline](docs/deployment.md)
  - [Pipeline stages](docs/deployment.md#pipeline-stages)
  - [Rollback](docs/deployment.md#rollback)
  - [Recovery state machine](docs/deployment.md#recovery-state-machine)
  - [Systemd & nginx integration](docs/deployment.md#systemd--nginx-integration)
- [Utilities](docs/utils.md)
  - [Command executor](docs/utils.md#command-executor)
  - [Filesystem wrapper](docs/utils.md#filesystem-wrapper)
  - [Logger](docs/utils.md#logger)
  - [Error codes](docs/utils.md#error-codes)
- [Known Quirks & Gotchas](#known-quirks--gotchas)

## Architecture Overview

```
┌────────────┐   HTTP (localhost only)    ┌─────────────────────┐
│ Java       │ ─────────────────────────► │  gvw-deployment     │
│ backend    │ ◄── status callbacks ────── │  (this service)     │
└────────────┘                            └────────┬────────────┘
                                                  │
        ┌─────────────────────────────────────────┼──────────────────────────┐
        ▼                    ▼                    ▼                          ▼
   git clone          npm / mvnw              CouchDB (HTTP)          systemctl / nginx
   (GitHub)           build & test            _find/_bulk_docs/        flag file / SMTP
```

Key packages under `internal/`:

| Package | Responsibility |
|---|---|
| `api/handler` | HTTP route handlers (build, migration test, deploy, config reload) |
| `api/middleware` | localhost-only guard + request logging |
| `api/client` | outbound HTTP clients: Java backend API, CouchDB |
| `build` | git clone, frontend/backend build, schema.json generation |
| `migration` | migration validation, planning, execution, DB backup/restore |
| `deploy` | deployment pipeline, rollback, systemd, nginx flag, email notify |
| `config` | `config.json` loading & validation |
| `utils` | command executor, filesystem wrapper, logger, error codes |

## Quick Start

```bash
# from gvw-deployment/
task build     # go build -o bin/gvw-deployment ./cmd/server
task run       # build + run (requires ./config.json)
task test      # go test ./...
task test-verbose
```

The server reads `./config.json` (relative to the working directory) at startup. See [config.md](docs/config.md) for every field. The HTTP server binds to `127.0.0.1:<port>` — it is **not** reachable from the network.

## Known Quirks & Gotchas

A cross-cutting list; each topic doc has its own "Quirks" section with details.

- **`TriggerBuild`'s `returnError` flag is effectively dead** — the pipeline always runs in a goroutine, so the returned `error` is always `nil`. Callers that need the result must rely on the Java-side status callback instead.
- **Build retries are all-or-nothing** — `executeBuilds` retries the *entire* frontend+backend+extract sequence up to 3 times on any failure.
- **Backend test detection is string-based** — `mvnw test` is considered successful only if the combined output literally contains `BUILD SUCCESS`, even if the exit code is 0.
- **Java model parsing is line-based regex-ish parsing** — the schema generator does not compile Java; exotic syntax (annotations on fields spanning lines, generics with nested `>>`, records, etc.) can silently produce wrong schemas.
- **Only enums from subdirectories are collected** — `collectModels` skips non-enum entries found in subdirectories of the model dir.
- **Real migrations are uncancellable** — `executeMigrationPipeline` deliberately uses `context.Background()` so a half-migrated database is never left behind.
- **Restore does not delete new documents** — `RestoreDatabaseFromBackup` rewrites changed docs but documents *created* after the backup are left in place.
- **Pre-existing `<db>_backup` databases block migrations** — `CreateBackupOfDatabase` refuses to overwrite an existing backup DB (412 → error). Leftovers must be deleted manually.
- **Deployment state file gates everything** — `./deployment-state.json` with `IN_PROGRESS` or `RECOVERY_REQUIRED` blocks all new deployments until `GET /deploy/clear/recovery` is called after manual fixes.
- **SMTP requires implicit TLS (SMTPS)** — `Notifyer` dials TLS directly; plain SMTP on port 25/587 STARTTLS will not work.
- **`parentPath`/`leafOf` don't respect `\.` escapes** — `splitPath` handles escaped dots, but `parentPath` and `leafOf` use `strings.LastIndex(".")`, so paths with escaped dots in member names misbehave in rename/conditional handling.
- **Config validation rejects zero values** — every field in `Config` must be non-zero (reflection-based `IsZero` check), including ints like `startup_delay`. There is no way to configure a legitimate `0`.
