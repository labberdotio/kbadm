# Chat data actions: role-based access

## Implemented boundary

The secured runtime exposes only `POST /api/chat/stream`. Authentication,
principal, organization, roles, allowed KBs, and action grants come from the
server-side `kbadm.security.users` configuration. Request JSON can select an
assigned knowledgebase, but cannot grant a role, organization, action, SQL
fragment, schema, table, or column. There is no default user and no 
`X-Kbadm-Admin-Key` bypass. Each knowledgebase and its datasource must belong
to exactly one organization. Startup rejects the same knowledgebase assigned
to different organizations; multiple users in that organization may share the
knowledgebase.

API clients use stateless HTTP Basic over TLS. Browser sessions use form login
and retain Spring Security's CSRF protection. Unauthenticated API requests
receive `401`; legacy and unmatched protected API routes are denied. The
browser UI, login, error, and static-resource routes are separate non-API
routes.

## Roles

| Role | Chat read | KB import | Registered table writes | Administration |
| --- | --- | --- | --- | --- |
| `chat_reader` | Assigned KBs only | No | No | No |
| `kb_importer` | Assigned KBs only | Assigned KBs only | No | No |
| `data_writer` | Assigned KBs only | No | Explicitly granted actions only | No |
| `kb_admin` | Assigned KBs only | Assigned KBs only | No | Configuration only; no runtime admin route |
| `data_admin` | Assigned KBs only | No | No | Configuration only; no runtime admin route |

A user can hold several roles. Permissions are additive, but every operation
is still scoped to the authenticated organization and an allow-listed
knowledgebase or action. The data-action tool bridge discovers the actions from
the server configuration (`dataActions` in `config.json`, including each action's
tool name and description); no action is registered in code and action
configuration itself is not exposed to clients. A plan carries its own action
id, so confirmation cannot select an action.

## Request and conversation boundaries

1. Authenticate before creating a conversation, importing a document, or invoking
   a tool. Derive the principal and scopes on the server.
2. A chat UUID is only a selector after principal, organization, and knowledgebase
   checks. The `chat_conversation` registry prevents another owner from claiming or
   replacing it. Malformed and foreign IDs are rejected without reservation.
3. History, citations, conversation lists, and match queries use the same principal/ 
   organization/knowledgebase predicates. Legacy rows without an owner are not resumed
   or backfilled. There are no public list/history/citation/match or derive routes.
4. Native read and plan tools are created per request with an immutable context.
   There is deliberately no automatic write tool.
5. A write plan is bound to its principal, organization, knowledgebase, conversation,
   and the action it was created for; confirmation resolves that action from the
   configuration and rechecks its grant. It expires after 10 minutes, is bounded to
   100 active entries, and is single-use. Confirmation requires a later request with
   `confirmPlanId`.
6. Table targets remain in server configuration. Values use bind parameters;
   identifiers are validated and quoted. Execution uses a transaction and row
   locking/version checks. Database errors fail closed.
7. RAG retrieval runs through a registry-scoped store, not the raw driver store: 
   every matched chunk must be linked to an in-scope registered document and carry
   the request's knowledgebase and organization. In a shared physical store legacy
   unscoped rows are never served; a private store still serves its legacy rows.
   Registry failures fail the retrieval closed.
8. Chat imports stamp the authenticated knowledgebase and organization into every
   chunk and the document row. A scoped import never reconciles against, deletes, or
   adopts another scope's identically named rows, and never skips an unchanged legacy
   document in a shared store.

## Remaining production limits

The fixed kWh PoC uses fixed demo values and is not a shared-organization
authorization boundary. Authoritative document/meter ownership and
database-enforced organization isolation are required before multi-organization use.
Durable audit storage and persistent extraction drafts are not implemented;
structured SLF4J audit events are currently emitted instead. The packaged
actions are disabled until their target, keys, fixed values, column mappings,
and database permissions are reviewed.
