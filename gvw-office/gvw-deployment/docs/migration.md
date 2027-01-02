# Migration System

The migration system (`internal/migration/`) applies declarative field-level migrations to CouchDB documents. It is split into:

- `migrationManager.go` — orchestration: dry-run vs. real run, backups, rollback
- `migrationEngine.go` — planning, per-document application, schema conformance
- `migrationSchema.go` — `schema.json` parsing, path resolution against the schema, document validation
- `migrationValidator.go` — migration syntax, sequence conflicts, post-application verification
- `migrationPaths.go` — dot-path utilities (arrays transparent, `*` wildcard, `\.` escaping)
- `batchProcessor.go` — `_bulk_docs` writes in batches of 100

## Migration Model & Actions

```go
type Migration struct {
    Id           string               `json:"id"`
    Database     string               `json:"database"`      // logical db name from model_db_map
    Field        string               `json:"field"`         // dot path, may start with a model name
    Action       MigrationAction      `json:"action"`        // ADD | DELETE | RENAME | CONDITIONAL
    Conditional  ConditionalMigration `json:"conditional"`
    Value        string               `json:"value"`         // rename target / unused otherwise
    DefaultValue string               `json:"defaultValue"`  // ADD only; "" means type default
}
```

| Action | Effect per document |
|---|---|
| `ADD` | Sets `field` to `defaultValue` (coerced to the schema type) or the type's zero value (`""`, `0`, `false`, `[]`, `{}`). Errors if the field already exists in any matched parent. |
| `DELETE` | Removes `field`. Missing field is **not** an error. |
| `RENAME` | Moves `field` to sibling `value` (same parent, new leaf name). Fails if source missing or target exists — checked for *all* parents before mutating any, so no half-renames. |
| `CONDITIONAL` | If `condition.field == condition.value` (or `negated`), sets `truePath.field = truePath.value`, else `falsePath.field = falsePath.value`. Empty branch field = no-op for that branch. |

`ConditionalMigration` carries `condition`, `truePath`, `falsePath` (each a `Branch{field, value}`) and `negated`.

### Value coercion

- `valueEquals` compares loosely: JSON numbers compare numerically — both `float64` and `json.Number` (the type `DbClient` produces via `UseNumber`) are parsed and compared as floats, bools via `ParseBool`, `nil` equals `""`/`"null"`.
- `coerceLike` types the written value after the *existing* value in that document: existing `float64` → `ParseFloat`, existing `json.Number` → validated as a number and written back as `json.Number` (preserving CouchDB's number representation), existing bool → `ParseBool`, anything else → raw string. Empty raw value writes `nil` for float/`json.Number`/bool fields, `""` otherwise.
- For `ADD`, `Schema.CoerceValue` interprets `defaultValue` per the schema type: numbers via `ParseInt`/`ParseFloat` (rejecting NaN/Inf), bools via `ParseBool`, arrays/maps/models via single-value JSON decode (`decoder.UseNumber`, must be exactly one JSON value). Unparseable values pass through unchanged so the conformance check flags them.

## Field Path Syntax

Paths are dot-separated (`recurrence.weekDay`). Rules from `migrationPaths.go`:

- **`.` and `\` are escapable** — `joinPath` escapes them in member names; `splitPath` unescapes `\.` and `\\`.
- **Arrays are transparent** — `items.field` applies to every object element of `items`.
- **`*` matches every value of a map** — `feedbackCategories.*.name` hits every category.
- **Missing intermediates are a no-op** — a path through a non-existent object simply matches nothing.
- Write paths (ADD/DELETE/RENAME leaf) may not end in `*`, `_id`, or `_rev`; read paths (conditions) may not be empty or have empty/padded segments.
- Conditional migrations require condition and both branches to live in the **same object scope** (`parentPath` equality), enforced both at plan time and at apply time.

### Quirk: `parentPath`/`leafOf` ignore escapes

`splitPath` correctly handles `\.` escapes, but `parentPath` and `leafOf` use `strings.LastIndex(path, ".")` on the raw string. A member name containing an escaped dot (e.g. `foo\.bar.baz`) will produce a wrong parent path. In practice member names with literal dots are rare, but be aware.

## Model Prefixes & Embedded Models

`Schema.ExpandMigration` lets migration authors write paths relative to a *model* instead of a document:

- `Event.recurrence.weekDay` where `Event` is a root model of the target DB → strips the prefix → `recurrence.weekDay`.
- `Recurrence.weekDay` where `Recurrence` is an **embedded** model → expands to **one concrete migration per usage site** found by `embeddedPaths` (e.g. `recurrence.weekDay` on Event, `subtasks.recurrence.weekDay` on Task, …). If the embedded model isn't used by any root model of that DB → `CodeMigrationEngineEmbeddedModelNotUsed`.
- A path whose first segment is a member of a root model is treated as a plain document path (no stripping).
- A first segment naming a model **not stored in this database** → `CodeMigrationEngine_Invalid_Field_Path`.
- All field refs of one migration (condition + both branches for CONDITIONAL) must agree: embedded-model paths can't be mixed with plain paths, and only one embedded model per migration.

After expansion, the sequence validator runs again on the concrete list, and each concrete migration is checked against the schema (`ValidateMigrationAgainstSchema`: ADD/RENAME-target/CONDITIONAL fields must exist in the DB's models — skipped entirely when the DB has no mapped models).

## Sequence Validation

`IsMigrationSequenceValid` rejects overlapping migrations **on the same database** (case-insensitive DB name) when their referenced field sets overlap — where overlap means equal paths or one being a prefix of the other (`pathsOverlap`, `*` acts as wildcard). Exception: if **both** migrations are `CONDITIONAL`, overlap is allowed.

For RENAME, both the source path and the sibling target path count as referenced fields.

## Dry Run vs. Real Run

### Dry run (`TriggerMigrationTest` → `DryRun`)

Asynchronous, per-deployment cancellable (new test cancels previous). Steps:

1. Early return success if `migrations` is empty.
2. `prepareMigrationRun`: load `./builds/<id>/schema.json` (`LoadSchema`), validate migration fields + sequence.
3. Check every affected DB name exists as a *value* in `model_db_map` (`AllValuesPresent`).
4. Build `dbToMigrationMap`, then **plan every DB first** (`PlanDatabaseMigrations`) — all migrations are expanded/validated before any document is read, so bad migrations fail fast.
5. `TestMigrationsAgainstDatabase` per DB: read-only pass over every document (`processDatabase` with `write=false`) — applies migrations in memory, verifies each application (`ValidateMigrationApplication`), checks schema conformance (`checkConformance`, gated by `enforceSchemaConformance = true`).
6. Report result to Java: `MIGRATION_CodeSuccess`/`StatusSuccess` or a specific failure code + `StatusCancelled`.

Documents are **never loaded all at once**: `processDatabase` streams them through `DbClient.FindEachByQuery` with a page size of **100**, which issues repeated `POST /<db>/_find` requests (`selector: {"_id": {"$gt": nil}}`, `limit: 100`) advancing a `bookmark` until a page comes back empty, bookmark-less, or repeating. Memory stays bounded at ~100 docs plus the current batch regardless of database size.

### Real run (`StartMigration` → `DefaultMigration`)

Synchronous, **uncancellable** (`context.Background()` — comment: "an aborted write run would leave the data half-migrated"). Called by the deployment pipeline.

1. Same planning as dry run (`BuildPlans`), then a **fresh read-only pre-flight** against current data — data may have changed since the dry run.
2. `CreateBackupOfDatabase` for every affected DB → `<db>_backup` via CouchDB `_replicate`, verified by `doc_count` equality.
3. `ExecuteMigrationsOnDatabase` per DB (sorted by DB name): stream all docs via `_find` (page size 100, bookmark pagination), skip `_design/` docs, apply migrations, conformance-check, and `_bulk_docs` only changed docs (batches of 100 via `BatchProcessor`).
4. On failure, behavior depends on *when* it happened:
   - **Before any writes** (planning, pre-flight, or backup creation): no restore is invoked. A backup-creation failure only deletes the backups already made (`ClearDatabaseBackups`) — nothing was migrated yet.
   - **During writes**: `RestoreDatabasesFromBackup` restores every backup, then `ClearDatabaseBackups` deletes them.
   - **If a restore itself fails**: restoration stops at the first failing database (later DBs are not attempted), `ClearDatabaseBackups` is skipped so all `<db>_backup` databases are **retained**, and the error is wrapped in `CodeMigrationEngineDbRestoreFailed`. The deployment manager treats this as fatal → `RECOVERY_REQUIRED` + email; manual recovery from the retained backups is required.
5. On success: return `map[prodDB]backupDB` — the deployment manager keeps these until the deployment fully succeeds. The backups are cleared (`ClearDatabaseBackups`) only **after the post-deploy health check passes and before the maintenance flag is disabled**. If a later deployment stage fails, `rollback` calls `RestoreDatabasesFromBackup`. Note: if disabling maintenance mode fails after a successful deploy, backups are already deleted — the system enters `RECOVERY_REQUIRED` with no DB backups left for rollback.

## Per-Document Processing

`processDatabase` → `evaluateAndPrepareDoc` → `runMigrationsOnDoc`:

- Documents are deep-cloned before each migration so `before`/`after` snapshots stay independent (`deepCloneMap`).
- After **each** migration, `ValidateMigrationApplication` verifies the transformation: only allowed paths changed (`onlyPathsChanged` via `flattenDoc`), values match expectations (e.g. ADD must equal the computed default, RENAME must preserve the value).
- After **all** migrations, `checkConformance` requires the doc to match **at least one** root model of that DB (`Schema.CheckDocument`): unknown members rejected (except `_`-prefixed CouchDB fields like `_id`, `_rev`, `_deleted`), wrong types rejected, `null`/missing always OK. Integers are checked lexically (`jsonNumberIsInteger`) so `42.0` and `1e3` count as integers.
- **Conformance is skipped entirely when the DB has no mapped root models** — `checkConformance` returns success if `plan.Models` is empty, which happens when `model_db_map` maps no non-embedded schema model to that database (or the schema doesn't know the mapped names). In that case a passing dry run means the migrations were *applied* without errors, **not** that the resulting documents were schema-checked.
- Unchanged docs (`reflect.DeepEqual`) are never written — `_rev` stays untouched.

## Backup & Restore

`dbClientBackup.go`:

- **Create**: `PUT /<db>_backup` then `POST /_replicate {source, target}` on `longRunningClient` (no HTTP timeout — replication of large DBs exceeds the default 10s). Verified via `ok`, `doc_write_failures == 0`, and equal `doc_count`. A failed replication deletes the half-made backup.
- **Pre-existing backup = hard error**: CouchDB returns 412 → wrapped as "left over from an earlier run, check it before deleting it". Stale `_backup` DBs **block all future migrations** until manually deleted.
- **Restore**: streams `_all_docs` of backup (with docs) and target (rev-only) in parallel, both ID-ordered. For each backup doc: if target rev == backup rev → skip (untouched); else write backup body with the *current* target `_rev` as a normal new edit; if missing in target → recreate without `_rev`. Batched `_bulk_docs` of 100.

### Quirks

- **Restore is not a perfect snapshot rollback** — two asymmetric cases:
  - **New documents survive**: docs created after the backup are not deleted (migrations don't create docs, but manual writes during a deployment window would survive a rollback).
  - **Edits to existing documents are lost**: for any doc present in the backup whose current `_rev` differs, restore writes the *backup body* on top of the current rev — so any changes made to that document between backup and restore are silently overwritten. Operators should prevent writes to existing documents during the deployment window (maintenance mode covers the frontend, but direct CouchDB/API writes are not blocked).
- **`new_edits=false` doesn't work** — the migrated rev is a descendant of the backup rev and would win, hence the rewrite-as-new-edit approach (each restored doc gets a *new* revision on top).
- **Design docs**: `_find` returns them but they're skipped by `_id` prefix `_design/`; `_all_docs` during restore includes them like any doc.
- **`longRunningClient` has no timeout at all** — only context cancellation applies. `FindEachByQuery`/replication can hang indefinitely if CouchDB stalls.
- **Restore pagination edge**: `fetchAllDocsPage` uses `startkey` + `skip=1`; if two docs share... (doc IDs are unique so fine), but note `skip` combined with `startkey` is inclusive-start-exclusive via skip — correct but fragile if CouchDB collation ever changes.

## Error Reporting

Two error-code layers exist:

- `Code` (string, `AppError`) — internal, wrapped via `gvwErrors.Wrap`, checked via `HasCode`.
- `ErrorCode` (uint32 bitmask) — sent to Java. `MIGRATION_Code*` bits: Success, BadSchema, MissingDbInMap, BadAffectedDbs, BadMigrationFound.

`MigrationError{Err, DocumentId}` annotates failures with the offending CouchDB doc ID (surfaced through `BulkError.Failed[0].ID` for bulk failures).
