# Build System

The build system (`internal/build/`) turns a git commit into deployable artifacts plus a `schema.json` describing the Java data models. It is driven by `BuildManager.TriggerBuild(deploymentId, commit, returnError)`.

## Pipeline

`runPipeline` executes these steps in order:

1. **Prepare directories** — `./builds/<deploymentId>/repo` is cleaned and recreated.
2. **Clone repo** — shallow clone of `config.git_branch` at the requested commit (see below).
3. **Execute builds** — frontend, backend, binary extraction. Retried up to **3 times** as a whole on any failure.
4. **Generate schema** — parse Java model files into `./builds/<deploymentId>/schema.json`.
5. **Report status** — `PATCH` the Java backend with `SUCCESSFUL` / `CANCELLED` + an `ErrorCode` bitmask.

Artifacts produced under `./builds/<deploymentId>/`:

```
builds/<deploymentId>/
├── repo/                  # cloned git working tree (detached HEAD)
│   └── gvw-office/
│       ├── frontend/      # npm project
│       └── gvw-backend/   # maven project
├── bin/
│   ├── frontend/          # contents of frontend/dist
│   └── gvw-backend.jar    # renamed from target/gvw-backend-*.jar
└── schema.json            # generated model schema
```

## Concurrency & Cancellation

`TriggerBuild` keeps a map of `activeBuilds` keyed by `deploymentId`. Triggering a build for a deployment that already has one **cancels the previous build** (via `context.CancelFunc`) and queues the new one behind it — the new goroutine waits on `previous.done` before starting, then re-checks it is still the current build.

All shell commands run through `commandExecutor.RunCommand`, which kills the whole process group (`Setpgid` + `SIGKILL` to `-pid`) on cancellation, so `npm`/`mvnw` child processes don't leak.

### Quirk: `returnError` is useless

```go
pipelineError := b.runPipeline(ctx, deploymentId, commit, !returnError)
if returnError {
    err = pipelineError
}
```

The pipeline runs in a goroutine and `err` is returned **before** the goroutine finishes — so `TriggerBuild` always returns `nil` regardless of `returnError`. The `returnError` parameter only controls whether the pipeline reports status back to the Java backend (`doUpdate = !returnError`). The deployment manager relies on this: it calls `TriggerBuild(..., true)` for its fallback build and then checks `buildExists()` on disk instead of trusting the return value.

## Git Clone Strategy

`cloneRepo` does **not** do a full `git clone`. It:

1. `git init` + `git remote add origin <github_repo_url>`
2. `git fetch --depth <git_initial_fetch_depth> origin +refs/heads/<branch>:refs/remotes/origin/<branch>`
3. Checks `git merge-base --is-ancestor <commit> refs/remotes/origin/<branch>`.
4. If the commit isn't in the shallow history, repeatedly `git fetch --deepen <git_deepen_step>` up to `git_max_deepen_attempts` times.
5. `git checkout --detach <commit>`.

This is a "fetch only what you need" strategy — fast for recent commits, but a commit older than `initialFetchDepth + maxDeepenAttempts * deepenStep` commits will fail with `BuildError_Clone_Repo` → `BUILD_CodeCommitInvalid`.

Note: `commitOnBranch` treats *any* non-zero exit of `merge-base` as "not ancestor" — including real git errors — which is deliberate but means genuine git failures during the check are indistinguishable from "commit not found yet".

## Build Steps

### Frontend (`buildFrontend`)

Working dir: `builds/<id>/repo/gvw-office/frontend`

1. `npm install`
2. Write `.env.production` containing `VITE_API_URL=<frontend_api_url>` (overwrites any committed file)
3. `npm run build` → produces `dist/`
4. `npm run test` — **test failure fails the build** (`BuildError_Test_Failed`)

### Backend (`buildBackend`)

Working dir: `builds/<id>/repo/gvw-office/gvw-backend`

1. `./mvnw test` — success requires **both** exit code 0 **and** the literal string `BUILD SUCCESS` in the combined output. A green exit code without that string is treated as failure.
2. `./mvnw package` → produces `target/gvw-backend-*.jar`

### Binary Extraction (`extractBinaries`)

- Copies `frontend/dist/*` → `builds/<id>/bin/frontend/`
- Finds the first `gvw-backend-*.jar` glob match in `target/` → copies to `builds/<id>/bin/gvw-backend.jar`

Quirk: `GetFileByPattern` returns `matches[0]` — if multiple versioned jars exist in `target/`, an arbitrary one is picked.

## Model Schema Generation

After a successful build, `generateSchema` produces `schema.json` — the contract the migration engine uses to validate fields and types. See `modelLoader.go`:

- **`LoadModelsFromDir`** recursively walks `src/main/java/com/gvw/gvwbackend/model`. Only files at the root contribute all entries; files in **subdirectories only contribute enums** (`isEnumEntry` filter in `collectModels`).
- **`parseLines`** is a hand-rolled line parser, not a Java parser:
  - Strips `//` comments (quote-aware via `stripLineComment`) and skips `/* */` block comment lines.
  - Tracks `{`/`}` depth with a `ClassScope` stack for nested classes.
  - `@JsonProperty("name")` on the preceding line renames the field key.
  - Field lines must end with `;`, contain no `{`, and sit exactly at class-body depth.
  - Modifiers (`private`, `static`, `final`, …) and `@`-annotations are stripped; first two remaining tokens are `type` and `name`.
- **`NormalizeAndValidateSchema`** drops enums from the top level and normalizes member types via `normalizeType`:
  - Strings/dates/UUID → `"string"`, all int types → `"int"`, floats → `"float"`, boolean → `"bool"`
  - `List<T>`/`Set<T>`/`T[]` → `{"type":"array","items":<T>}`
  - `Map<K,V>` → `{"type":"object","values":<V>}` (key type ignored)
  - Known model classes → the class name; enums → `"string"`
  - Anything else → `CodeModelLoaderUnsupportedType` error
- **`MarkEmbeddedClasses`** sets `"embedded": true` on every class that is referenced as a member type by any other class. Embedded models have no database of their own — they live inside their parents.

### Quirks

- The parser is whitespace/line oriented: a field declaration split across lines, or two declarations on one line, will be missed or mis-parsed.
- `extractClassNameFromLine` finds `"class"`/`"enum"` via `strings.Index` — a line like `// classify` is skipped earlier, but unusual formatting (e.g. `public final class`) still works only because it searches for the keyword.
- Nested/inner classes are pushed on the scope stack; their fields are attributed to the inner class name, which may collide with a top-level class of the same name in the `result` map (last write wins).
- `Map<K,V>` parsing uses `strings.SplitN(inner, ",", 2)` — a nested generic like `Map<String, List<Foo>>` works, but `Map<String, Map<String, Foo>>` also works since only the *value* side is normalized recursively. A malformed inner (no comma) errors out.

## Status Reporting

`updateDeployment` calls `javaClient.UpdateDeploymentState(deploymentId, status, errorCode, ctx)`:

- Success → `StatusSuccess` + `BUILD_CodeBuildSuccess`
- Clone failure → `StatusCancelled` + `BUILD_CodeCommitInvalid`
- Build/test/extract failure → `StatusCancelled` + mapped code (`MapErrorsToCode` only distinguishes build-failed vs test-failed; everything else → `UNKOWN`)
- Schema failure → `StatusCancelled` + `BUILD_CodeSchemaGenerationFailed`

Failures to *report* are only logged — a dead Java backend doesn't fail the build.
