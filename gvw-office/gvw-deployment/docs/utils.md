# Utilities

Shared infrastructure under `internal/utils/`. Everything is deliberately thin — wrappers exist mainly for testability (interfaces) and consistent error tagging.

## Command Executor (`commandExecutor`)

`RunCommand(ctx, workDir, name, args...) (string, error)` — the only way the service shells out (`git`, `npm`, `mvnw`, `systemctl`).

```go
cmd := exec.CommandContext(ctx, name, args...)
cmd.Env = os.Environ()
cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
cmd.Cancel = func() error { return syscall.Kill(-cmd.Process.Pid, syscall.SIGKILL) }
cmd.WaitDelay = 5 * time.Second
```

- **Process-group kill**: `Setpgid` puts the child in its own process group; on ctx cancel the *whole group* gets `SIGKILL` — necessary because `npm`/`mvnw` spawn grandchildren that would otherwise survive.
- **`WaitDelay = 5s`**: if the process doesn't exit promptly after cancel/kill, Go kills it and waits max 5s for I/O pipes to close before returning anyway.
- **`CombinedOutput`**: stdout+stderr merged into one string — that's why `buildBackend` can grep for `BUILD SUCCESS`.
- **Error mapping**: if `ctx.Err() != nil` after failure → `CodeCommandExecutionErrorCancelledOrTimedout` (checked first, so a command that fails *because* it was killed reports cancellation, not command failure); otherwise `CodeCommandExecutionErrorCommandFailed`.
- `workDir == ""` → runs in the server's cwd (used by `systemctl`).
- Quirk: `cmd.Cancel` assumes `cmd.Process` is non-nil — true in practice since Cancel only fires after Start.

## Filesystem Wrapper (`filesystem`)

`FileSystemWrapper` interface + `FileSystem` impl — thin `os`/`filepath` wrappers, all errors wrapped in `CodeFileSystemError` (or `CodeFileSystemErrorFileNotFound`).

| Method | Behavior | Quirks |
|---|---|---|
| `DirOrFileExists` | `os.Stat`, `err == nil` | Returns false on *any* error (permission denied → "doesn't exist") |
| `CreateDir` | `os.MkdirAll(path, perm)` | `perm` only applies to newly created dirs |
| `CleanDir` | `os.RemoveAll(path)` | **Logs but swallows errors** — returns nothing. Callers can't detect failure. |
| `WriteToFile` | `os.WriteFile(path, content, 0644)` | Not atomic (no temp+rename) — unlike `writeState` in deploy |
| `ReadFile` | `os.ReadFile` | Typo in log: "Faield" |
| `CopyFile` | open→create→`io.Copy`→`Sync` | Creates dest dir first; `Sync` only on file, not dir |
| `ListDir` | `os.ReadDir` | Sorted by filename (os.ReadDir guarantee) |
| `CopyDirContents` | recursive copy of *contents* (not the dir itself) | **If `srcDir == dstDir`, each file is opened for read then truncated for write → data loss.** Config validation tries to prevent overlapping dirs but only via literal string compare. |
| `GetFileByPattern` | `filepath.Glob(dir/pattern)`, returns `matches[0]` | Multiple matches → arbitrary first (sorted) match; none → `FileNotFound` |
| `RemoveFile` | `os.Remove` | Fails on non-empty dirs (use CleanDir) |
| `EmptyDir` | removes all children, keeps dir | Missing dir → nil (already "empty"); **does not remove hidden files? — it does, `ReadDir` includes dotfiles** |

## Logger (`log`)

`Logger` wraps `log.Logger` + optional `lumberjack` rotation.

- `NewLogger()` → stdout only, prefix `[GVW-DEPLOYMENT] `, flags `Ldate|Ltime|Lmicroseconds|Lshortfile`.
- `SetLogFile(dir)` (called once from `main` after config load): `MkdirAll(dir)`, pre-creates `gvw-deployment.log` (so permission errors surface at startup — lumberjack only fails lazily at write time and `Output` swallows errors), then `io.MultiWriter(stdout, lumberjack)`.
- Rotation: `MaxSize: 10MB`, `MaxBackups: 3`, `MaxAge: 28 days`, `Compress: true`.
- `Println`/`Printf` use `Output(2, ...)` for correct caller file/line.
- `Fatal`/`Fatalf` delegate to `log.Logger.Fatal*` → `os.Exit(1)` after printing.
- Quirk: `SetLogFile` can be called twice safely (closes old lumberjack), but nothing ever calls it twice.
- Quirk: pre-creating the file with `os.OpenFile` then handing the path to lumberjack means lumberjack re-opens it — fine, just slightly roundabout.

## Error Codes (`errors`)

Two distinct error-code systems — don't confuse them:

### `Code` (string) — internal errors

`AppError{Code, Err}` with `NewError`/`Wrap`. `Is` compares only `Code`, so `errors.Is(err, &AppError{Code: X})` and the helper `HasCode(err, code)` work through wrap chains. `Unwrap` exposes the cause.

Special error types:

- `StatusError{StatusCode, Body}` — HTTP non-2xx from Java/CouchDB clients (body truncated to 4 KiB).
- `MigrationError{Err, DocumentId}` — annotates migration failures with the CouchDB doc ID; `Unwrap` → inner error.

`Code` constants are namespaced by subsystem (`CodeDb*`, `CodeBuildError*`, `CodeMigrationEngine*`, `CodeNginx*`, `CodeServiceManager*`, `CodeDeploymentManager*`, `CodeModelLoader*`, `CodeFileSystem*`, `CodeCommandExecution*`, `CodeNotify*`, `CodeConfig*`, `CodeHttp*`, plus general `CodeCancelledError`/`CodeTimeoutError`).

### `ErrorCode` (uint32 bitmask) — reported to Java

Single-bit flags sent in the deployment status callback:

- `BUILD_Code*` — bits 1–6 (success, failed, commit invalid, test failed, binary extraction, schema gen)
- `MIGRATION_Code*` — bits 7–11
- `DEPLOY_Code*` — bits 12–22
- `UNKOWN = 1` — fallback for unmapped errors (typo preserved)

Helpers: `CombineErrors` (bitwise OR — used to merge nginx-failure + original deploy error), `MapErrorsToCode` (build errors → BUILD codes; **only distinguishes `CodeBuildErrorBuildFailed` vs `CodeBuildErrorTestFailed`, everything else → `UNKOWN`** — clone failures reported via build pipeline actually map to `BUILD_CodeCommitInvalid` earlier, but extraction/schema errors during `executeBuilds` collapse to `UNKOWN` or the generic build-failed).

### Quirks

- `MapErrorsToCode` is lossy — most build failures report `UNKOWN` to Java.
- `HasCode` relies on `AppError.Is` — works only if every layer uses `Wrap`/`NewError` (raw `fmt.Errorf` chains break code detection unless wrapped at some point).
- `ErrorCode` bit values are persisted/sent over the wire — **never renumber**, only append.
