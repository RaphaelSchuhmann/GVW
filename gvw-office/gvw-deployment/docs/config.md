# Configuration

Configuration lives in `./config.json` (path hardcoded in `cmd/server/main.go`), loaded by `ConfigManager` (`internal/config/configManager.go`) into the `Config` struct. `config.json` is gitignored — it contains secrets (DB password, SMTP password, internal token).

## Loading & Validation

`LoadConfig(revertOnError bool)`:

1. `ReadFile` → `json.Unmarshal` into `Config`.
2. `ValidateConfig` — reflection-based:
   - **Every field must be non-zero** (`IsConfigValueInvalid` → `member.IsZero()`). Strings can't be `""`, ints can't be `0`, the map can't be empty/nil. There is **no way to legitimately configure `0` or `""`** — e.g. `startup_delay: 0` or `git_deepen_step: 0` makes the whole config invalid.
   - `model_db_map` must be non-empty and every key *and* value must be non-blank.
   - `frontend_backup_dir`, `frontend_dir`, `backend_dir` must be **pairwise distinct** (`CodeOverlappingPaths`) — exact string comparison only, so `./foo` vs `foo/` vs `/abs/foo` are considered different even if they resolve to the same directory.
3. On any failure with `revertOnError=true`, the previous in-memory config is restored (used by `GET /config/reload`). At startup `revertOnError=false` — a bad config is fatal (`logger.Fatalf`).

`ConfigManager` holds `sync.RWMutex` but `Config` is a plain struct field read without locking throughout the codebase — reloads race with readers in practice (harmless-ish for strings, but `Config` is swapped wholesale so a reader could see a torn mix... actually the struct is assigned atomically-ish under lock but read without lock — technically a data race).

## Field Reference

| JSON key | Go field | Type | Used by | Notes |
|---|---|---|---|---|
| `port` | `Port` | string | `app.go` | Bound as `127.0.0.1:<port>` |
| `internal_token` | `InternalToken` | string | `javaClient` | Sent as `X-Internal-Auth` header to Java backend |
| `java_base_url` | `JavaBaseURL` | string | `javaClient` | Base for `/internal/deployment/...` and `/internal/health` |
| `github_repo_url` | `GithubRepoURL` | string | `buildManager.cloneRepo` | `git remote add origin` URL |
| `git_branch` | `GitBranch` | string | `cloneRepo` | Branch fetched & checked for commit ancestry |
| `git_initial_fetch_depth` | `GitIntialFetchDepth` | int | `cloneRepo` | `--depth` for first fetch (note typo: "Intial") |
| `git_deepen_step` | `GitDeepenStep` | int | `cloneRepo` | `--deepen` increment per attempt |
| `git_max_deepen_attempts` | `GitMaxDeepenAttempts` | int | `cloneRepo` | Max deepen iterations |
| `model_db_map` | `ModelDatabaseMap` | `map[string]string` | migration | **Model name → CouchDB database name**. Keys matched case-insensitively against schema (`Schema.lookup`); values compared exactly. Must cover every DB touched by migrations. |
| `database_url` | `DatabaseURL` | string | `dbClient` | CouchDB base URL, e.g. `http://host:5984` |
| `database_username` / `database_password` | — | string | `dbClient` | HTTP Basic auth on every CouchDB request |
| `shutdown_timeout_s` | `ShutdownTimeout` | int | `serviceManager` | `systemctl stop` context timeout, seconds |
| `startup_timeout_s` | `StartupTimeout` | int | `serviceManager` | `systemctl start` context timeout, seconds |
| `startup_delay` | `StartupDelay` | int | `serviceManager` | `time.Sleep` after successful backend start, **seconds** |
| `maintenance_flag_dir` | `MaintenanceFlagDir` | string | `nginxController` | **Must be absolute** — file whose existence = maintenance mode |
| `backend_dir` | `BackendDir` | string | `deploymentManager` | Root for versioned jar dirs `<backend_dir>/<version>/` |
| `backend_env` | `BackendEnv` | string | `switchBackend` | Env file containing `BACKEND_JAR=` line read by systemd |
| `frontend_dir` | `FrontendDir` | string | `installArtifacts` | Live frontend static dir (emptied + refilled each deploy) |
| `frontend_backup_dir` | `FrontendBackupDir` | string | `backupFrontend` | Rollback copy of frontend; emptied & refreshed each deploy |
| `frontend_api_url` | `FrontendApiUrl` | string | `buildManager` | Written as `VITE_API_URL=` into `.env.production` |
| `smtpHost` / `smtpPort` | — | string | `notifyer` | **camelCase JSON keys** — inconsistent with the snake_case used everywhere else |
| `senderEmail` / `senderPassword` | — | string | `notifyer` | SMTP auth (PlainAuth) |
| `notificationRecipient` | — | string | `notifyer` | Single recipient email |
| `log_dir` | `LogDir` | string | `main.go` | Directory for `gvw-deployment.log` (created if missing) |

## Quirks

- **Mixed JSON naming conventions**: most keys are `snake_case`, but the SMTP block uses `camelCase` (`smtpHost`, `senderEmail`, `notificationRecipient`). Copy-pasting conventions will silently produce zero-values → validation failure.
- **`LoadConfig` replaces `Config` wholesale** — a reload with a partially-valid file either fully succeeds or fully reverts; there's no partial update.
- **`revertOnError` only protects the in-memory struct**, not the file — a bad `config.json` on disk stays bad; the running config just doesn't change.
- **No env-var or flag overrides** — everything comes from the one JSON file.
- **`ValidateConfig` uses `reflect` `IsZero`** — a `map[string]string` with entries passes the per-field check, then `isModelToDbMapValid` re-checks it specifically. Nested structs would be recursively checked, but `Config` is flat.
- **Path overlap check is literal string equality** — `frontend_dir: /var/www` and `frontend_backup_dir: /var/www/` (trailing slash) pass validation but are the same directory → `backupFrontend` would empty the live dir into itself. `CopyDirContents(src==dst)` reads entries then copies each onto itself (truncate + copy = data loss). Keep paths clean.
- **`git_initial_fetch_depth` etc. must be ≥1 in practice** — `0` fails validation anyway, but tiny values just mean more deepen rounds.
- **`startup_delay` is in seconds** while the timeout fields are suffixed `_s` — `startup_delay` has no suffix but is also seconds.
