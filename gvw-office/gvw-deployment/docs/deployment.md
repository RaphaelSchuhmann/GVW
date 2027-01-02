# Deployment Pipeline

`DeploymentManager.StartDeploymentPipeline(deploymentId, commit, appVersion, migrations)` runs the full release synchronously in the HTTP handler's goroutine. It is the only consumer of the build, migration, service, nginx, and notify subsystems.

## Concurrency & State Gate

- **`runMu sync.Mutex` + `TryLock`** — only one pipeline at a time. A second request gets `StatusCancelled` + `DEPLOY_CodeDeploymentInProgress`, *unless* it's a duplicate for the currently-running deploymentId (tracked via `activeId sync.Map`), which is silently ignored so it doesn't overwrite the running deployment's status.
- **`./deployment-state.json`** — persisted pipeline state, written atomically (temp file + rename):
  - `IN_PROGRESS` — written when a pipeline starts, deleted on clean finish.
  - `RECOVERY_REQUIRED` — written when rollback fails, a panic occurs, or state can't be persisted.
- On startup of each pipeline, `readState()` gates everything: any existing state file (including a leftover `IN_PROGRESS` from a crash, or an **unreadable/corrupt** file) rejects the deployment with `DEPLOY_CodeRecoveryRequired`.
- Recovery is cleared manually via `GET /deploy/clear/recovery` → `ClearRecoveryRequired()` (refuses while a pipeline holds the lock).
- `finalizeState` (deferred) maps the outcome: `recoveryRequired` → persist `RECOVERY_REQUIRED`; otherwise delete the file. A panic marks recovery required, persists, then **re-panics**.

## Pipeline Stages

```
ensureBuild → nginx flag ON → stop backend → install artifacts
            → migrate (+DB backups) → switch BACKEND_JAR → start backend
            → health check → clear DB backups → nginx flag OFF → SUCCESS
```

Each completed stage advances `rs.reached` (a `stage` enum) so rollback knows how far to undo.

### 1. `ensureBuild`

If `./builds/<id>/` with `schema.json` exists → reuse. Otherwise calls `buildManager.TriggerBuild(id, commit, true)` and re-checks `buildExists`. Failure → `DEPLOY_CodeNoBuildFound` or mapped build error.

**Quirk — the fallback build is fire-and-forget**: `TriggerBuild` always runs the pipeline in a goroutine and returns `nil` immediately, so `buildExists` is re-checked microseconds later, long before `schema.json` could exist. In practice the fallback **always** fails with `DEPLOY_CodeNoBuildFound` (the orphaned build keeps running in the background and may even succeed afterwards, leaving artifacts for a *future* deploy of the same id). Operators must run `POST /build/{deploymentId}/{commitHash}` and wait for the `SUCCESSFUL` status callback **before** deploying — do not rely on the deploy endpoint to build for you.

### 2. Maintenance flag

`NginxMaintenanceController.EnableFlag()` creates the file at `config.maintenance_flag_dir` (must be an **absolute path** — validated in `getFlagPath`). Nginx is expected to serve the `maintenance/` static page while this file exists (see repo-root `maintenance/`). Failure → `StatusFailed` + `DEPLOY_CodeNginxMaintenanceFailed` (no rollback needed yet, but flag may be half-set — `EnableFlag` is idempotent).

### 3. Stop backend

`ServiceManager.StopService("gvw-backend.service", shutdown_timeout_s)` → `systemctl stop` wrapped in a context timeout (`shutdown_timeout_s` seconds; falls back to config value when arg ≤ 0 — note the arg and config are the same value here). Failure → rollback + `DEPLOY_CodeStopBackendFailed`.

### 4. Install artifacts (`installArtifacts`)

- Backend: `mkdir -p <backend_dir>/<appVersion>/` + copy `builds/<id>/bin/gvw-backend.jar` there. Versioned dirs accumulate — old jars are never cleaned up.
- **`appVersion` must resolve to a directory distinct from the currently active version.** There is no check: if `appVersion` equals the version `BACKEND_JAR` currently points to, `CopyFile` truncates the live jar in place (`os.Create` → `io.Copy`). A failed or interrupted copy then leaves the *active* backend pointing at a partial/corrupt jar — and rollback can't help, since `prevJarPath` is that same file. Always deploy with a fresh version string.
- Frontend: `backupFrontend()` empties `<frontend_backup_dir>` then copies current `<frontend_dir>` into it (fresh backup every deploy, never merged). Then `EmptyDir(<frontend_dir>)` + `CopyDirContents(builds/<id>/bin/frontend → <frontend_dir>)`.
- If the frontend install fails, it **immediately tries `restoreFrontend()`**; only if that also fails is `CodeDeploymentManagerFatalError` returned → `RECOVERY_REQUIRED` + email.

### 5. Migrations

`migrationManager.StartMigration(id, migrations)` — see [migration.md](migration.md). Returns `backupDbs` map kept in `rs.restoreDBs` for rollback. On failure the migration manager already restored DBs itself; deployment then rolls back artifacts. Special case: `CodeMigrationEngineDbRestoreFailed` → fatal, `RECOVERY_REQUIRED` + email.

### 6. Switch backend (`switchBackend`)

Edits `config.backend_env` (an env file read by systemd): finds the line starting with `BACKEND_JAR=` (after `TrimSpace`, so leading whitespace tolerated; value's surrounding `"` stripped when read) and replaces it, or **appends** `BACKEND_JAR=<backend_dir>/<version>/gvw-backend.jar` if absent. Returns the previous path for rollback. Any error here is treated as **fatal** → `RECOVERY_REQUIRED` (the env file may be half-written — actually `WriteToFile` is a single `os.WriteFile` so it's atomic-ish, but the code conservatively assumes fatal).

### 7. Start backend + health check

- `systemctl start gvw-backend.service` with `startup_timeout_s` context timeout. On success for the backend service, `ServiceManager` sleeps `startup_delay` **seconds** (hardcoded `time.Sleep`, not context-aware).
- `isApplicationHealthy()` → `GET <java_base_url>/internal/health` with `X-Internal-Auth` header. Healthy = HTTP 200 (body has `app`/`database` health fields, logged on failure). Any non-200 or transport error → rollback + `DEPLOY_CodeAppUnhealthy`.

### 8. Cleanup & success

- `ClearDatabaseBackups` — failure only logged (cleanup problem, not deployment failure).
- `DisableFlag()` removes the maintenance file. **If this fails after an otherwise successful deploy** → `RECOVERY_REQUIRED` + email + `StatusFailed` (site stays in maintenance — deliberate, since serving mixed versions is worse).
- `StatusSuccess` + `DEPLOY_CodeDeploymentSuccesful` reported to Java.

## Rollback

`rollbackAndAbort` → `rollback(rs)` undoes stages in **reverse order of achievement**:

| `rs.reached` ≥ | Action |
|---|---|
| `stageBackendSwitched` | stop backend service; restore DBs from `rs.restoreDBs`; `restoreFrontend()` (backup → live); `switchBackend(rs.prevJarPath)`; start backend |
| `stageMigrated` | restore DBs |
| `stageArtifactsInstalled` | `restoreFrontend()` |
| `stageBackendStopped` | start backend service |

Then `rollbackAndAbort` disables the nginx flag and reports `StatusFailed` + the original error code. If `disableNginxFlag` fails during rollback → combined error code (`CombineErrors`) and `RECOVERY_REQUIRED`.

If `rollback` itself returns false at any step → maintenance flag **stays enabled**, `RECOVERY_REQUIRED` is persisted, email sent — and `rollbackAndAbort` returns **without calling `updateDeployment`**, so Java never receives a `StatusFailed` callback on this path (the deployment will appear stuck/in-progress on the Java side until the state is cleared manually). First `markRecoveryRequired` reason wins.

### Quirks

- **Rollback order**: when `rs.reached >= stageBackendSwitched`, the sequence is: stop backend → restore DBs from backup → restore frontend from backup → switch `BACKEND_JAR` back → start backend. Database restoration happens **before** frontend artifact restoration — a failure at any step leaves a partial rollback (e.g. DBs restored but frontend still new, or frontend restored but old backend not yet started), which is why each step aborts the whole rollback and flags `RECOVERY_REQUIRED`.
- **`stageBackendSwitched` requires `prevJarPath != ""`** — if the env file had no `BACKEND_JAR` line (first-ever deploy), rollback can't switch back and fails → recovery required. First deploys have no rollback target by design.
- **Rollback doesn't re-verify health** — it starts the old backend and trusts `systemctl start` + the startup delay; no health check on the way back.
- **`rs.restoreDBs` uses `context.Background()`** — rollback DB restores are also uncancellable.
- **Build dir and versioned jars are never cleaned** — `builds/` and `<backend_dir>/<version>/` grow forever.
- **`installArtifacts` backend step has no rollback of its own** — a half-copied jar in `<backend_dir>/<version>/` is harmless because `switchBackend` never pointed at it.

## Systemd & nginx Integration

- **Service**: hardcoded `gvw-backend.service`. `systemctl stop|start` run with `context.WithTimeout`; a timeout maps to `CodeServiceManagerJobTimedout`, other failures to `CodeServiceManagerJobFailed`.
- **Backend env file**: `BACKEND_JAR=` key is the single source of truth for which jar systemd launches. The deployment never restarts nginx — only the flag file toggles.
- **Maintenance flag**: file existence = maintenance mode. `EnableFlag` writes `"1"`, `DisableFlag` removes the file. Both are idempotent (check-then-act, not atomic — a concurrent enable/disable could race, but the single-pipeline lock prevents that).
- **Notifyer**: emails via **implicit TLS (SMTPS)** — `tls.Dialer` straight to `smtp_host:smtp_port`, `PlainAuth`, 10s dial + 30s deadline. Port 587 STARTTLS is **not** supported. Recipients/sender from config; body is a minimal HTML string. `client.Quit()` deferred; `auth != nil` check is dead code (`PlainAuth` never returns nil).

## Error Codes Reported to Java

`DEPLOY_Code*` bitmask: BadDeploymentId, NoBuildFound, NginxMaintenanceFailed, StopBackendFailed, StartBackendFailed (defined but **unused** — start failures map to `AppUnhealthy` via rollback), ArtifcatInstallFailed (sic — typo in the constant name), MigrationsFailed, AppUnhealthy, RecoveryRequired, DeploymentInProgress, DeploymentSuccesful (sic).
