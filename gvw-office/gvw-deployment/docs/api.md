# HTTP API

The service exposes a small REST API on `127.0.0.1:<config.port>` using Go 1.22+ `http.ServeMux` pattern routing. All routes are registered in `internal/app/app.go` via each handler's `RegisterRoutes`.

## Endpoints

| Method & Path | Handler | Body | Response | Effect |
|---|---|---|---|---|
| `POST /build/{deploymentId}/{commitHash}` | `BuildHandler.StartBuild` | — | `202 Accepted` / `400` | Triggers async build pipeline (`returnError=false` → reports status to Java) |
| `POST /migration/test/{deploymentId}` | `MigrationHandler.StartMigrationTest` | `{"migrations": [...]}` | `202` / `400` | Async **dry run** of migrations; result reported to Java |
| `POST /deploy/{deploymentId}/{commit}` | `DeploymentHandler.StartDeployment` | `{"migrations": [...], "version": "..."}` | `202` / `400` | Runs the **full deployment pipeline synchronously** in the request goroutine |
| `GET /deploy/clear/recovery` | `DeploymentHandler.DoClearRecoveryRequired` | — | `200` / `400` | Deletes `deployment-state.json` (manual recovery gate lift) |
| `GET /config/reload` | `ConfigHandler.ReloadConfig` | — | `200` / `400` | Re-reads `config.json` with `revertOnError=true` |

### Path parameter validation

- `deploymentIdPattern`: `^[A-Za-z0-9_-]{1,64}$` (build, migration test, deploy)
- `commitHashPattern`: `^[0-9a-fA-F]{7,64}$` (build, deploy)
- Deploy handler *additionally* relies on `isValidDeploymentId` inside the manager (rejects `"."`, `".."`, `/`, `\`) — defense in depth since the ID is used in filesystem paths.
- Migration/deploy bodies are capped at **2 MiB** via `http.MaxBytesReader`; decode failure → `400 INVALID_BODY`.

### Quirks

- **`POST /deploy/...` blocks until the whole deployment finishes** — builds (if needed), migrations over potentially millions of docs, service restarts. The Java caller must use a long timeout; there is no async option and no request-context cancellation wired into the pipeline.
- **All success responses are bare status codes** — no JSON bodies anywhere. Errors are equally terse (`400` with empty or `INVALID_BODY` text).
- **`GET` for mutations** — `/config/reload` and `/deploy/clear/recovery` are GETs that mutate state. Fine for localhost tooling, but they're CSRF-able if anything else ever shares the port (mitigated by localhost-only middleware).
- **`/migration/test` and `/build` return `202` immediately** — real results arrive later via the Java status callback, not the HTTP response.
- **Duplicate `deploymentIdPattern`** is declared in both `buildHandler.go` and `migrationHandler.go` (same package — actually one declaration is shared; it's defined once in `buildHandler.go` and used by all handlers in package `handler`).

## Middleware & Security

Chain (outermost last applied = first to run):

```
LocalhostOnlyMiddleware → LoggingMiddleware → ServeMux
```

Wait — actual wrapping order in `app.go`:

```go
handler = middleware.LoggingMiddleware(logger, handler)
handler = middleware.LocalhostOnlyMiddleware(logger, handler)
```

So **localhost check runs first**, then logging, then routes.

### `LocalhostOnlyMiddleware`

- Parses `r.RemoteAddr` host via `net.SplitHostPort`; parse failure → `403`.
- Requires `ip.IsLoopback()` — only `127.0.0.0/8` (and `::1`) pass.
- The server itself binds `127.0.0.1` only, so this is belt-and-suspenders on top of the bind address.
- **It does not protect against reverse proxies**: `RemoteAddr` is the direct peer's address, so a proxy running on localhost makes every forwarded request appear loopback. The deploy, build, and recovery routes (`POST /deploy/...`, `POST /build/...`, `GET /deploy/clear/recovery`) must never be exposed through a proxy without access control in front of them.
- Quirk: log message has a typo `"Faialed to parse RemoteAddr"`.

### `LoggingMiddleware`

- Wraps `ResponseWriter` to capture status (defaults `200` on first `Write`).
- Logs `method, path, status, durationMs` after the handler returns.
- Quirk: doesn't implement `http.Flusher`/`Hijacker`/`ReaderFrom` passthrough — irrelevant today (no streaming/SSE endpoints) but would break them if added.

### Authentication

**None inbound.** Security = loopback binding + loopback middleware. The `internal_token` config is only used *outbound* (Java client → Java backend).

## Outbound Clients (`internal/api/client`)

### `HttpJavaClient` → Java backend

- `PATCH <java_base_url>/internal/deployment/{id}/status` — body `{"status": "SUCCESSFUL|FAILED|CANCELLED", "reason": <ErrorCode uint32>}`, header `X-Internal-Auth: <internal_token>`, `Content-Type: application/json`. 10s timeout; non-2xx → `StatusError{code, body[:4KiB]}`.
- `GET <java_base_url>/internal/health` — same auth header. Returns `HealthCheckResponse{HttpStatusCode, Application, Database}` where app/db are `"HEALTHY"|"UNHEALTHY"`. JSON decode errors are returned raw (not wrapped).
- `deploymentId` is `url.PathEscape`d — safe.

### `DbClient` → CouchDB

- Base: `config.database_url` (e.g. `http://host:5984`), per-DB URL = `base + "/" + url.PathEscape(name)`.
- Auth: HTTP Basic `database_username`/`database_password` on **every** request.
- Default `http.Client` timeout **10s** — used for `_find`, `_bulk_docs`, single-doc GET/PUT/DELETE.
- `decoder.UseNumber()` — all JSON numbers decode as `json.Number` (preserves integer-ness for schema checks).
- Non-2xx → `StatusError` with up to 4 KiB of body.

#### `FindByQuery` / `FindEachByQuery`

- `POST /<db>/_find` with `selector`, `limit`, `bookmark`. Default selector `{"_id": {"$gt": null}}` injected if absent.
- `FindEachByQuery` returns a Go `iter.Seq2` — bookmark-paginated lazy stream; stops on empty page, missing bookmark, or repeated bookmark (loop guard).
- Page size is caller-chosen (migration uses 100).

#### `BulkUpdate`

- `POST /<db>/_bulk_docs` with `{"docs": [...]}` — each doc must carry `_id` + current `_rev`.
- **Quirk**: CouchDB returns `201` even when individual docs fail — the per-doc result array is inspected; any `error`/`!ok` entry → `BulkError{Failed: [...]}` wrapped in `CodeBulkUpdateContainedError`. `MigrationError.DocumentId` is populated from `Failed[0].ID`.

#### Backup/restore methods (`dbClientBackup.go`)

- `longRunningClient = &http.Client{}` — **no timeout** — used for `_replicate` and `_all_docs` paging during restore.
- See [migration.md](migration.md#backup--restore) for the full backup/restore algorithm and quirks.
