# Standalone Table Schema Manager

**Status:** Superseded by [table-data-actions-architecture.md](table-data-actions-architecture.md); retained for design history only  
**Original status:** Architecture draft  
**Scope:** Desired-schema configuration, validation, inspection, migration, privilege management, and runtime separation  
**Dependency boundary:** This component is standalone. It does not require another application, service, identity provider, or deployment project to define or manage its tables.

## 1. Purpose

A table schema manager gives an application one controlled way to describe and evolve its database objects. It answers three questions:

1. What schema should exist?
2. What schema actually exists?
3. What approved change is needed to bring them into agreement?

The manager is responsible for the complete schema lifecycle: creation, additive changes, explicit destructive migrations, privilege changes, verification, and audit. Normal data operations use a separate runtime path and cannot alter the schema.

## 2. Design goals

- Treat configuration as desired state, not as a collection of unchecked SQL statements.
- Support both declarative additive changes and explicit versioned migrations.
- Keep administrative schema changes separate from runtime data access.
- Keep the core backend-neutral, with SQL and catalog behavior isolated behind dialect adapters.
- Detect drift instead of assuming that `IF NOT EXISTS` means the schema is correct.
- Preserve existing data unless a destructive change is explicitly approved.
- Make migration execution idempotent, auditable, and safe under concurrency.
- Support organization isolation as a database-enforced policy, not just an application convention.

## 3. Non-goals

- Allowing a organization, user, document, or model to execute arbitrary DDL.
- Allowing request parameters to select a schema, table, database role, or migration.
- Automatically dropping tables or columns because they disappeared from configuration.
- Performing an irreversible data migration without an approved plan.
- Requiring an external configuration or identity service.
- Hiding unsupported backend features behind generic SQL.

## 4. Components

### 4.1 Schema catalog

The schema catalog is the validated representation of desired state. It contains table definitions, logical column types, keys, constraints, indexes, organization metadata, and optional data-access policy metadata.

The catalog has a monotonically increasing schema version. A version describes a complete, internally consistent desired state; individual table edits do not become active independently.

### 4.2 Configuration validator

The validator checks the catalog before any database operation:

- Object identifiers are unique and valid.
- Column names and logical types are supported.
- Primary keys, unique constraints, and foreign keys reference valid objects.
- Every organization-scoped table declares its organization key and ownership metadata.
- Read and update projections contain only declared columns.
- Migration version chains are complete and acyclic.
- Destructive operations have an explicit migration and approval requirement.
- Configuration contains no credentials or secret values.

Validation failures stop the process before a plan is sent to the database.

### 4.3 Database inspector

The inspector reads the actual database catalog: schemas, tables, columns, types, keys, constraints, indexes, roles, and grants. It supplies the observed state used by the diff engine.

Inspection is read-only. It must not create or modify objects.

### 4.4 Migration planner

The planner compares desired and observed state and produces an explicit change set. Possible outcomes include:

- `noChange`
- `create`
- `additiveChange`
- `destructiveChange`
- `driftDetected`
- `unsupported`

The plan identifies affected objects, required privileges, data impact, and whether backend-specific handling is needed. A plan is not executed until it has been validated and approved through the administrative path.

### 4.5 Migration executor

The executor applies the approved plan using the appropriate dialect adapter. It records the starting version, requested version, idempotency key, and outcome. It verifies the resulting catalog before publishing the new active version.

### 4.6 Privilege manager

The privilege manager creates or updates the administrative and runtime roles and grants required by the catalog. It separates schema-administration privileges from data-plane privileges.

### 4.7 Audit and migration history

The audit store records configuration versions, plans, approvals, execution outcomes, and verification results. It does not contain credentials, row contents, or sensitive document text.

### 4.8 Runtime schema guard

The runtime path receives an already resolved, immutable schema version and a runtime database identity. It can read the active catalog, but it cannot invoke the planner or executor.

## 5. Configuration model

The following is an illustrative, backend-neutral shape. It is not a production schema definition.

```json
{
  "schemaVersion": 1,
  "tables": [
    {
      "id": "example",
      "schema": "app",
      "name": "example",
      "organizationColumn": "organization_id",
      "rowKey": ["id"],
      "columns": [
        {
          "name": "id",
          "type": "uuid",
          "nullable": false,
          "primaryKey": true
        },
        {
          "name": "organization_id",
          "type": "uuid",
          "nullable": false
        },
        {
          "name": "name",
          "type": "text",
          "nullable": false
        },
        {
          "name": "value",
          "type": "numeric",
          "nullable": true
        }
      ],
      "indexes": [
        {
          "name": "example_organization_name_idx",
          "columns": ["organization_id", "name"],
          "unique": false
        }
      ],
      "readColumns": ["id", "organization_id", "name", "value"],
      "updateColumns": ["name", "value"]
    }
  ]
}
```

### 5.1 Logical types

Configuration should use logical types such as `uuid`, `text`, `string`, `integer`, `bigint`, `numeric`, `boolean`, `timestamp`, `json`, and, where supported, `vector` with dimensions. A dialect adapter maps those types to database-specific SQL types.

Raw database type names may be supported as a dialect-specific extension, but they must be validated and must not leak into the portable catalog model.

### 5.2 Constraints and indexes

Constraints and indexes should be structured objects rather than SQL fragments. Each object has a stable name, target columns, and the properties needed by the planner. Foreign keys include the referenced table and columns.

Organization keys, primary keys, and ownership columns are not runtime-updatable fields. Their modification requires a separate administrative migration.

### 5.3 Policy metadata

Read and update column lists are useful for fixed data-access operations, but they are not a substitute for database privileges. They describe the narrow operation contract; the database role remains the enforcement boundary.

### 5.4 Credentials

Database credentials are resolved from deployment secrets or environment configuration. They are not written into the schema catalog, migration plan, audit record, or logs.

## 6. Migration model

A migration is an explicit, versioned change set:

```json
{
  "id": "001_add_created_at",
  "fromVersion": 1,
  "toVersion": 2,
  "operations": [
    {
      "op": "addColumn",
      "table": "example",
      "column": {
        "name": "created_at",
        "type": "timestamp",
        "nullable": true
      }
    }
  ],
  "rollback": [
    {
      "op": "dropColumn",
      "table": "example",
      "column": "created_at"
    }
  ],
  "requiresApproval": true
}
```

The planner may generate simple additive operations from desired state. Destructive operations must be represented by an explicit migration with a reviewable plan and, where applicable, a recovery strategy.

Data backfills are separate steps in the migration. A schema change and a data rewrite are not implicitly treated as the same operation.

## 7. Lifecycle

### 7.1 Load and validate

Load the desired catalog and validate its structure. Assign or verify the requested schema version.

### 7.2 Inspect

Read the current database catalog using a read-only administrative connection.

### 7.3 Plan

Compare desired and observed state. Produce a plan containing SQL previews or equivalent dialect-specific instructions, affected objects, data impact, and warnings.

A missing object is not sufficient reason to assume that an existing object has the correct columns, constraints, indexes, or grants.

### 7.4 Approve

Require administrative authentication and authorization. Require an expected current version and an idempotency key for execution. Destructive plans require explicit confirmation.

A dry-run mode returns the plan without executing it.

### 7.5 Execute

Acquire a database or catalog migration lock. Execute the approved operations using the dialect adapter. Use transactions where the backend supports transactional DDL; otherwise use the backend's documented recovery procedure.

### 7.6 Verify

Inspect the resulting catalog and verify:

- Required objects exist with the requested definitions.
- Constraints and indexes are present.
- Runtime and administrative grants are correct.
- No unintended objects were changed.

Only after successful verification is the new active schema version published.

### 7.7 Publish and invalidate

Atomically publish the active version and notify runtime components. Runtime caches are keyed by organization, database identity, and schema version. Old drivers, advisors, and connection pools are invalidated and closed according to the runtime lifecycle policy.

### 7.8 Failure handling

A failed migration does not publish a new active version. Where supported, roll back the transaction. Where DDL cannot be rolled back, retain the failed plan and audit record and require an explicit recovery migration. Existing data must not be discarded as a side effect of a failed schema change.

## 8. Security and isolation

### 8.1 Separate principals

Schema administration and runtime data access use different database identities and different application authorization paths.

- The administrative identity may perform approved DDL and privilege changes.
- The runtime identity has only the DML and read privileges required by fixed operations.
- Runtime identities cannot execute schema-manager operations.

### 8.2 Organization enforcement

Per-organization schemas and database roles are the preferred isolation model. If tables are shared, every organization-scoped table needs a organization key and a complete database-enforced policy, such as row-level security plus appropriate constraints.

A client-supplied organization value, a session variable set by application code, or a schema name in a request is not an authorization boundary.

### 8.3 SQL safety

Identifiers come only from validated catalog metadata and are quoted by the dialect adapter. Values are sent as bind parameters. No data-plane request or model output is accepted as SQL text.

### 8.4 Administrative control

Only authorized administrators can change the catalog, approve migrations, or modify roles and grants. Organization configuration cannot add arbitrary operations or weaken database isolation.

## 9. Backend abstraction

The core planner and catalog are backend-neutral. A dialect adapter isolates database-specific behavior.

A dialect adapter provides operations equivalent to:

- Introspect schemas and catalog objects.
- Map logical types to database types.
- Quote and validate identifiers.
- Render create, alter, drop, index, constraint, and grant statements.
- Determine whether DDL is transactional.
- Report unsupported features explicitly.

The manager must not silently emulate an unsupported feature with an unsafe approximation. Unsupported operations produce a validation or planning error.

## 10. Administrative interface

The administrative interface can be exposed as an authenticated API, a CLI, or both. Conceptually it supports:

- Validate a desired catalog.
- Inspect current state.
- Produce a dry-run plan.
- Apply a plan with an expected version and idempotency key.
- Inspect active version and migration history.
- Verify schema and privileges.

These operations are administrative only. They are not part of the runtime data API.

Every apply request records the caller, requested version, plan hash, approval, idempotency key, and outcome. Replaying the same idempotency key returns the original result rather than applying the plan twice.

## 11. Runtime integration contract

Runtime components receive:

- An authenticated, immutable organization context where tenancy applies.
- The resolved database identity and schema version.
- A validated table and operation definition.
- A runtime data source with no schema-management privileges.

Runtime components must not reload or mutate the desired catalog during ordinary requests. A schema-version change causes cache invalidation and, if necessary, a controlled fail-closed period until the new version is ready.

## 12. Destructive changes and existing data

The following always require an explicit migration and approval:

- Dropping a table, column, constraint, or index.
- Renaming a table or column.
- Changing a column type in a way that may lose data.
- Changing primary keys, organization keys, or ownership relationships.
- Adding a constraint that could fail on existing rows.

A safe data-migration plan may include backfill, dual read/write, verification, cutover, and rollback stages. Existing rows are never assigned an owner or organization by guesswork.

## 13. Concurrency and idempotency

- Only one migration may be active for a catalog or database at a time.
- Apply requests carry an expected current version.
- A version mismatch causes the request to be rejected and replanned.
- Migration locks prevent concurrent executors from interleaving changes.
- Idempotency keys make retries safe.
- A failed or superseded plan cannot publish a version.

## 14. Observability

Record and expose, without sensitive values:

- Active and requested schema versions.
- Detected drift.
- Planned and applied object counts.
- Migration duration and outcome.
- Failed validation, planning, execution, and verification steps.
- Privilege changes and administrative approvals.

Logs and audit events must not contain database passwords, connection strings with credentials, row contents, or sensitive prompt/document text.

## 15. Suggested implementation order

1. Define the catalog model and strict validator.
2. Add read-only catalog inspection and desired/observed diffing.
3. Add dry-run planning and administrative approval.
4. Add transactional execution and post-change verification where supported.
5. Add migration history, audit records, and idempotency.
6. Separate administrative and runtime database privileges.
7. Add runtime schema-version handling and cache invalidation.
8. Migrate existing schemas through explicit, reviewed plans.
9. Roll out gradually with drift and failure monitoring.

## 16. Verification checklist

- A fresh catalog can create all declared objects.
- Applying the same plan twice is a no-op or returns the original result.
- Additive changes preserve existing rows.
- Invalid identifiers, types, keys, and references are rejected before execution.
- Drift in columns, constraints, indexes, or grants is reported.
- Destructive changes require explicit approval.
- A failed migration does not publish a new active version or destroy data.
- Concurrent apply requests cannot interleave migrations.
- Runtime database identities cannot execute DDL or change grants.
- Cross-organization reads and writes are denied by the database policy.
- Unsupported backend features fail explicitly.
- Schema-version changes invalidate old runtime caches and pools.
- Audit records and logs contain no credentials or sensitive row data.

## 17. Open design decisions

Before implementation, the following decisions remain:

- Which database backends and dialect adapters are required initially.
- Whether the desired catalog is stored as a file, database records, or both.
- Which changes are considered safe for automatic additive application.
- How online migrations and large-table rewrites are handled.
- Whether per-organization schemas/roles or a shared-schema RLS model is used.
- How administrative authentication and authorization are configured.
- How existing objects and data are attributed to the desired catalog.
