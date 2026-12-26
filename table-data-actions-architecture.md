# Chat-Driven Data Actions on Existing Tables

**Status:** Authenticated chat integration implemented; the fixed kWh read/plan/apply PoC is present but disabled in the packaged configuration  
**Scope:** Fixed, server-registered operations over pre-existing database tables, reached only through the authenticated chat API  
**Dependency boundary:** The target schema already exists and is managed by the database's administration tooling. Data actions do not create, alter, drop, or migrate tables.

## Implemented boundary

The client-facing API is `POST /api/chat/stream`; there is no standalone
`/kwh-readings`, data-action, import, scan, load, ask, knowledgebase-administration, or
knowledgebase-manager API. The old controllers have been removed and protected legacy or
unmatched API paths are denied.

Authentication and authorization are derived from server-side
`kbadm.security.users` records. A request can select an assigned knowledgebase, but
cannot supply a principal, organization, role, action grant, SQL fragment, schema, table,
column, or datasource. There is no default user and no admin-key bypass. Each knowledgebase
and its datasource must belong to exactly one organization: startup rejects the same
knowledgebase assigned to different organizations, while same-organization users may share
it. API clients use stateless HTTP Basic over TLS; browser sessions use form login and
retain CSRF protection. The browser UI, login, error, and static-resource routes
are separate non-API routes.

The current data-action bridge is specifically the kWh PoC. The actions are
discovered from the `dataActions` configuration — the packaged pair exposes
native request-scoped `kwh_readings_read` and `kwh_readings_plan` tools when
the user has the corresponding grants. It does not expose an automatic write
tool. A write plan is returned as a `data-plan` SSE event and is applied only
by a later request containing that plan's `confirmPlanId`. Plan and outcome
events use the same SSE stream.

The packaged `config.json` contains disabled `kwh-readings.read` and
`kwh-readings.apply` definitions for `kbzero`, targeting only
`public.kbzero_kwh_readings_test`. It does not register `billing` or
`intervaldata`. Enable an action only after reviewing its target, key, fixed
values, column mappings, and database permissions.

The isolated kWh PoC was exercised only against
`pgvector_db.public.kbzero_kwh_readings_test`; its temporary readings were
removed. A secured live chat test still requires temporary noncommitted users
and must use only that test table. General writes beyond the registered kWh PoC
remain blocked.

## Design principles

- The database schema is an input, not something this component owns.
- Chat can request a fixed business operation, but cannot execute SQL or DDL.
- The model sees only the tools granted for the current request; clients cannot
  choose an arbitrary action ID or database target.
- Table, schema, column, organization, key, and fixed-value metadata comes from
  server-side configuration or validated database metadata.
- Scanned content and model output are untrusted input, never authorization.
- Writes require a later explicit user confirmation.
- Database enforcement and least-privileged runtime credentials are the final
  security boundary.
- Database errors fail closed; an error is never treated as an empty result or
  permission to retry a write blindly.

## Non-goals

- Creating, altering, dropping, or migrating target tables.
- Managing database roles or schema provisioning at runtime.
- Allowing a user or model to select an arbitrary table, column, schema,
  organization, datasource, or SQL statement.
- Automatically writing data solely because text was extracted or a model
  requested an operation.
- Treating a filename, OCR value, or model response as proof of row identity.
- Exposing administrative catalog inspection or action registration to
  clients.

## Request flow

```text
POST /api/chat/stream
        |
        v
Spring Security authentication + server-side user scopes
        |
        v
Immutable principal / organization / KB / action context
        |
        +--> owner-bound conversation and optional imports
        |
        +--> request-local native read/plan tool callbacks
        |
        v
Fixed DataActionService operation
        |
        +--> validate action, document scope, values, and target key
        |
        +--> read, or produce a short-lived change plan without writing
        |
        v
SSE data-read / data-plan / error events
        |
        v
Later request with confirmPlanId
        |
        v
Owner-bound, single-use plan check + transaction + parameterized JDBC
        |
        v
SSE data-confirm result or controlled failure
```

All mutable stream state, tool callbacks, event sinks, and authorization
contexts are request-local because `ChatService` is singleton-based.

## Core components

### 1. Request context

`ChatAccessService` derives an immutable `ChatContext` from Spring Security.
Each configured user has exactly one organization, a set of roles, allowed KBs, and
optional allowed action IDs. The requested KB must be in that allow-list. Chat
roles include `chat_reader`, `kb_importer`, `data_writer`, `kb_admin`, and
`data_admin`; administrative roles do not create runtime administration routes.

### 2. Conversation ownership

A new chat receives a UUID and reserves it in `chat_conversation` for the exact
principal, organization, and KB tuple. A supplied `chatId` is only a selector after
those checks. Malformed or foreign IDs are rejected without reserving or
replacing a conversation. Legacy `chat_message` and `chat_message_source` rows
without a trustworthy owner are not automatically resumed or backfilled.
History, citations, conversation lists, and match queries use the same scope;
there are no public routes for those operations.

### 3. Document import and extraction

Text imports and image transcriptions use `DocumentSynchronizer` and the normal
`document_store` / `vector_store` / `document_chunk` lifecycle. Import
permission is checked before conversation reservation or model work. The data
action does not treat imported text as permission to write.

Persistent structured extraction drafts are not implemented yet. The current
kWh action accepts typed reading values and a source document UUID; it does not
reload a persisted OCR draft.

### 4. Table catalog and action registry

`dataActions` is a server-owned registry of fixed operations. Each entry has a
stable business action ID, KB, enabled flag, operation, and table definition.
The definition can specify key columns, fixed values, logical-to-physical
column mappings, updatable columns, and a version column.

This is an administrative configuration boundary, not a model-visible database
browser. A organization or chat user cannot add an operation or choose a target.
Runtime data actions perform no DDL.

### 5. Data-action executor

`DataActionService` validates the action and its enabled configuration, checks
the operation-specific grant, validates business input, and resolves target rows
using the registered key and fixed values. It uses bind parameters for values
and validated, quoted identifiers for SQL identifiers. Writes run in one
transaction with row locking or version checks and expected affected-row
counts. Actions are addressed by their configured id at invocation; no action
is selected by the request, and a plan carries the action id it was created
for, so confirmation resolves the same configuration and a configuration
change invalidates the plan.

Actions are configuration, not code: an action exists for the chat exactly
when `config.json` declares it, enables it, and its metadata is complete.
The field vocabulary is configuration too: each action declares its fields
by logical name, physical column, type (`integer`, `number`, `string`,
`datetime`, `boolean`, `uuid`), role (`key`, `value`, `provenance`),
optionality, numeric bounds, and description. Request rows are coerced and
validated field by field; unknown fields are rejected. What remains in code
are the executor's invariants: bind parameters, validated quoted
identifiers, the ownership reconciliation against the one `documentId`
provenance field, single-use plans, and the transactional apply. A new
action over a new table or a new set of fields is registered purely through
configuration; general upsert policies still require separate reviewed
action registrations.

### 6. Chat tool bridge

`DataActionRegistry` discovers the actions from the configuration and derives
each one's tool name, description, and input schema — the write schema from
the action's key/updatable column mapping, with server-fixed keys and
provenance fields excluded. `ChatDataActionTools` contains no
action-specific code: it decorates one request with the discovered actions
the principal is granted, capturing one immutable `DataActionContext` per
callback. Read and plan tools contain typed business arguments, not database
metadata. There is deliberately no apply callback. The separate
confirmation path rechecks the write grant and the plan owner, including the
plan's own action grant.

### 7. Plans and confirmation

Plans are held in memory, expire after 10 minutes, are bounded to 100 active
entries, and are single-use. They are bound to the principal, organization, KB,
conversation, and the action they were created for; confirmation resolves
that action from the configuration and rechecks its grant, and a
configuration change invalidates the plan. Confirmation consumes the plan
even when execution fails; after a failure or ambiguous timeout, create a
fresh plan rather than blindly retrying.

### 8. Audit

`DataActionAuditLogger` emits structured SLF4J events containing the action,
plan, source document identity, outcome, row count, error type, principal,
organization, KB, and conversation. It deliberately omits credentials, raw values,
source names, and SQL. Durable audit storage is not implemented yet and should
replace or augment these events before production use.

## Security and correctness rules

- Never accept organization, schema, table, column, datasource, or SQL execution
  metadata from the browser or model.
- Use the authenticated organization and KB in every repository and action scope.
- Use bind parameters for values and validated identifier objects for SQL
  identifiers.
- Propagate database exceptions; never convert them to an empty result or a
  successful write.
- Treat scanned text and extracted values as untrusted data, including prompt
  injection.
- Require confirmation for writes and show the exact proposed changes in the
  plan event.
- Use transactions, locking or optimistic concurrency, and single-use plans
  for idempotency protection.
- Enforce organization isolation in the database with per-organization roles/schemas or a
  complete reviewed RLS policy before shared-organization use.
- Audit actions without logging secrets or sensitive document contents.

## Transport and administration

Native Spring AI function/tool calling is the implemented transport. It keeps
the action set request-scoped and bound to the authenticated context. MCP is a
future option only if it enforces the same context, catalog, confirmation,
transaction, and audit rules; it is not currently exposed.

Registering or changing a table catalog entry, inspecting database metadata,
and changing action configuration are deployment/administrative tasks. They
are not runtime client APIs.

## Failure handling

The system fails closed for missing or ambiguous input, foreign document or
conversation IDs, unregistered or disabled actions, duplicate or ambiguous
rows, invalid values and timestamps, stale plans, concurrent updates, expired
authentication, and database errors. It returns a controlled error or SSE
error event; it never falls back to an arbitrary row, an empty successful
result, or an unconfirmed write.

## Verification status and remaining work

Implemented and covered by focused tests:

- authentication, role normalization, KB scoping, and operation-specific
  action grants;
- malformed/foreign conversation rejection and owner-bound history queries;
- fixed action validation, parameterized execution, plan ownership, expiry,
  single-use confirmation, transactions, and failure behavior;
- denial of legacy and unmatched protected API routes, with browser CSRF
  handling preserved.

Still required before broader or production use:

- configure temporary users and run an end-to-end secured live chat test;
- add authoritative document/meter ownership and database-enforced organization
  isolation;
- add persistent extraction drafts and durable audit storage;
- review and register additional actions and their key/upsert policies;
- add two-organization and failure-injection integration coverage.

The fixed kWh demo values are not a shared-organization authorization boundary, and
`billing` and `intervaldata` must not be used by this PoC.
