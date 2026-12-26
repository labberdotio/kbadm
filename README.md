# KB Admin (kbadm)

An adapter/conduit layer that turns **any database into an LLM knowledge base** by
adding and managing vector tables inside *existing* databases — no separate
vector database to migrate to. Point kbadm at a PostgreSQL (pgvector) or Neo4j
instance, define a knowledge base in `config.json`, and the instance gains a
vector store you can query through the authenticated streaming chat API and
Spring AI Advisors (RAG). MCP endpoints remain a future option.

## What it does

- **Vector tables in place.** Vector storage is provisioned *inside* your
  existing databases (a pgvector table in a PostgreSQL schema, a labeled index
  in Neo4j), alongside your traditional tables.
- **Many knowledge bases, many databases.** One config file defines any number
  of knowledge bases, each mapping a chat/embedding endpoint to a vector store
  in a datasource. Multiple KBs can live side by side in one server (e.g. as
  separate schemas).
- **Tracked document lifecycle.** Every uploaded document moves through a
  three-table pipeline (`document_store` → `vector_store` → `document_chunk`)
  and carries a validation status until it is fully incorporated — see
  [Document lifecycle](#document-lifecycle) below.
- **Chat-based ingestion.** Text documents are imported through the `imports`
  array in the authenticated chat request. Images can be transcribed and saved
  with `saveToKb`. Documents are read with the Spring AI Tika reader, split
  with a configurable text splitter, embedded, and written through the normal
  document synchronizer. SQL-table-derived vectorization remains a future
  option.
- **Consumption surface.** Spring AI `VectorStore` and RAG advisors per 
  knowledgebase, plus one authenticated JSON/SSE endpoint, `POST /api/chat/stream`.

## Architecture

```
                      config.json
        (endpoints · datasources · splitter · vectorstores · KBs)
                            │
                       ConfigLoader
                            │
        ConfigLoader per backend (PgVector / Neo4j)
                            │  builds ChatClient · EmbeddingModel · VectorStore
                            ▼
      IDriver ──── binds a Store to Spring AI ChatClient + VectorStore
        │
        ├── store/          IStore / IStoreConfig / IStoreMetadata / IStoreAdmin
        ├── model/          Document · Chunk · DocumentChunk · Metadata
        ├── validator/      DocumentValidator · DocumentRepairer
        │                   (document ↔ chunk ↔ vector-row consistency)
        └── synchronize/    DocumentSynchronizer (ingest & keep in sync)
```

- **`kbadmlib`** (`io.labber:kbadmlib`, jar) — the core library: configuration
  model, store/driver abstractions, document model and row mappers, the
  validator/repairer, the synchronizer, and backend implementations:
  - `impl/pgvector` — creates and manages the schema, the vector table
    (`id uuid, content text, metadata json, embedding vector(n)`), and an
    HNSW/cosine index via `PgVectorStore`.
  - `impl/neo4j` — the same contract against a Neo4j vector index.
- **`kbadmapp`** (`io.labber:kbadmapp`, Spring Boot war) — the web application:
  - `chat/ChatController` + `ChatService` — the sole client-facing operation,
    `POST /api/chat/stream`, accepts JSON and returns SSE. It wires re-reading,
    request-scoped chat memory, RAG retrieval, suggestion generation, and
    logging. Image attachments go to the vision model; with
    `"saveToKb": true`, each image is transcribed and saved through the full
    document lifecycle. Text imports use the `imports` array in the same
    request and also use that lifecycle.
  - `chat/ChatAccessService` + `config/ChatSecurityProperties` — derive the
    principal, organization, roles, allowed KBs, and allowed action IDs from
    server-side authentication configuration. Request JSON can select only an
    assigned knowledgebase; it cannot grant permissions or select a organization.
    Each knowledgebase and its datasource must belong to exactly one organization:
    startup rejects a knowledgebase assigned to different organizations, while
    users in that organization may share it.
  - `chat/JdbcChatMemoryRepository` — owner-scoped conversation history and
    citations. Every query includes principal, organization, and knowledgebase
    predicates, and `chat_conversation` reserves each UUID for one owner tuple.
  - `chat/ChatDataActionTools` + `data/DataActionRegistry` +
    `data/DataActionService` — request-scoped read/plan tools for the fixed
    server-registered actions. Actions are not registered in code: the
    registry discovers them from the `dataActions` configuration (id, tool
    name, description, knowledgebase, operation, table metadata) and the tool
    layer decorates the chat with exactly the granted, enabled ones. There is no
    automatic write tool; a later request must confirm a server-issued plan
    with `confirmPlanId`.

The old load/search/ask, document-administration, knowledgebase-manager, scan,
import, and standalone data-action HTTP controllers have been removed. Their
security rules deny the old paths as well, so removing a controller is not the only
protection.

## Chat history

Every chat is a first-class entity like a document: a new chat gets a UUID,
the first SSE event (`event: chat-id`) reports it to the client, and sending
that UUID back as `"chatId"` resumes the chat. The whole exchange — user
prompt and assistant answer with its reasoning — is stored per message in
the `chat_message` table on the chat knowledgebase's datasource
(`JdbcChatMemoryRepository`), so the history survives restarts and the memory
advisor rebuilds the prompt context of a resumed chat from the database (windowed
to the most recent messages).

Authentication is required. API clients use HTTP Basic over TLS; browser
sessions use form login and must include the CSRF token on state-changing
requests. A supplied conversation UUID is checked against the authenticated
principal, organization, and knowledgebase. Invalid or foreign IDs are rejected
and never start a replacement conversation. Legacy rows without an owner are not
resumed or backfilled. There are no public conversation-list, history, citation,
match, or derive routes; those repository operations remain scoped internal services.

## Citations

Every answer knows where it came from. A `RecordingVectorStore` wraps the
retrieval of each request and records every chunk the search matches —
its document, its position in that document, its score, and an excerpt —
as a citation of the answer. The citations are emitted to the client as a
`sources` SSE event (a JSON array) before the stream ends and stored
alongside the exchange in the `chat_message_source` table, linked to the
stored assistant message. Citation reads and conversation-match queries use
the same principal/organization/knowledgebase scope as the rest of chat memory;
they are not separate public HTTP endpoints. Only the chunks the initial search
matched are recorded; neighbor-expansion context is never a citation.

## Retrieval and import scoping

RAG retrieval runs through a registry-scoped store
(`chat/RegisteredDocumentVectorStore`), not the raw driver store. Before a
search, the wrapper loads the knowledgebase's document registry and the
`document_chunk` links, and after the search it re-checks every returned chunk:
its vector id must be linked to an in-scope registered document, its `source`
must match that document's name, and its metadata must carry the scope. The initial
search and the neighbor expansion both go through this one scoped store; a
registry or link-table failure fails the retrieval instead of falling back to
an unscoped search.

The scope policy depends on whether the physical vector store is shared
(`Config.isVectorStoreShared`: another configured knowledgebase resolves to
the same datasource and schema/table):

- **Shared store.** Both the registry row and every chunk must carry the
  exact knowledgebase and organization of the request. Legacy rows without scope
  metadata are not served. An unresolved configuration is treated as shared
  (fail closed).
- **private store.** Legacy rows without scope metadata stay readable;
  rows that carry scope must match the request exactly, and incomplete
  scope metadata is never treated as legacy.

Imports stamp the same scope. An authenticated chat import carries an
`ImportContext` with the request's canonical knowledgebase, organization, and the
sharing decision; every fresh chunk is stamped with `kb` and `organization` metadata
and the `document_store` row stores both columns (added to existing schemas by
`ALTER TABLE ... ADD COLUMN IF NOT EXISTS`, so legacy rows keep NULL). A
scoped import never reconciles against, deletes, or adopts a shared store's
foreign identically named rows, never skips an unchanged legacy document in
a shared store (it is re-ingested so it gains the metadata), and in a private
store an unchanged legacy document is still left alone.

## Document lifecycle

Documents and vector chunks are first-class, tracked entities — not anonymous
embeddings. This is what the project's fine-grained access goal rests on:
because every chunk belongs to exactly one document, retrieval can be
restricted to the documents a user has access rights to, instead of prompts
poured over every chunk in the store at will.

Each knowledge base's database carries three tables:

| Table | Purpose |
| --- | --- |
| `document_store` | One row per document: `id` (UUID), `name`/`description` (title/path), chunk `total`/`chunks`, lifecycle `status` and `reason`, timestamps, and the optional `kb`/`organization` retrieval scope. The row is created at upload time so the system can tell whether a document has already been uploaded. |
| `vector_store` | The embedded chunks: `id` (UUID), `content`, `metadata`, `embedding`. Each chunk's metadata carries `source` (document name), `parent_document_id` (the document UUID), `chunk_index`, `total_chunks`, and — for scoped imports — `kb` and `organization`. |
| `document_chunk` | The link table: one `(document_id, vector_id)` row per chunk, with foreign keys to both tables. |

An upload walks these stages:

1. **Register.** Insert a `document_store` row (status `Initial`) with a UUID
   and the document's title/path. This is the duplicate check.
2. **Extract & split.** Read the document (Tika) and split its text with the
   knowledge base's configured text splitter.
3. **Vectorize.** Embed each chunk and write it to `vector_store`, stamping
   the metadata keys above.
4. **Link.** Insert one `document_chunk` row per chunk.
5. **Validate.** `DocumentValidator` reconciles the three tables — chunk
   parents and sources match the document, `total_chunks` agrees, chunk
   indexes are unique, and the link count matches — and its verdict is
   recorded in `document_store.status`/`reason`.

An upload is only complete when all three tables are filled out
consistently; the document's status then reads `Complete`. The lifecycle
states are `Initial`, `Incomplete`, `Inconsistent` (the repairable state,
handled by `DocumentRepairer`), `Failed`, and `Complete`.

### Tags and the import lifecycle

Imports carry an `ImportContext`: the document name, the tags derived from
its import path, the file's own created (birth) and modified timestamps,
and the SHA-256 hex digest of its content. The document row stores the
hash and a comma-separated tag list, and the tags are also registered in
two normalized tables per knowledgebase schema:

| Table | Purpose |
| --- | --- |
| `tags` | One row per distinct tag name. |
| `document_tag` | The `(document_id, tag)` link rows. |

The file's own timestamps are preserved: `created` is the file's birth
time, `modified` its last modification time, and `timestamp` the ingest
(or last verification) time — the validator and repairer keep whatever
timestamps a document already carries instead of stamping "now" over
them. Chunk metadata additionally carries the document's `tags`.

The authenticated chat request's `imports` array is the text-import path.
Each item contains a document `name` and `text`; names are metadata, not
client-selected server file paths. Imports run through
`DocumentSynchronizer`, including registration, splitting, embedding,
linking, and validation. Image attachments can additionally be saved with
`saveToKb: true`. The old multipart `/import/{kb}` endpoint is no longer
public.

`kbzero` on `pgsql02` (`pgvector_db`, `public` schema) is a live example of a
working library: 396 documents, 88,246 chunks, and an exact 1:1
`document_chunk` ↔ `vector_store` mapping — 393 documents `Complete`, 3
`Failed` on chunk-total inconsistencies. The database is reachable from the
lab host (`ssh lab`, then `psql -h pgsql02.localdomain -U postgres
-d pgvector_db`; credentials in the host's `~/.pgpass`).

## Configuration

Knowledge bases are declared in `kbadmapp/src/main/resources/config.json`
(or `config/{profile}/config.json` — see below):

| Section | Purpose |
| --- | --- |
| `endpoints` | LLM endpoints: `openai`-type entries point at an OpenAI-compatible server (llama.cpp URL, chat model, embedding model); `bedrock`-type entries name an AWS region and a Bedrock model id |
| `datasources` | JDBC connections to existing databases |
| `textsplitters` | Chunking options (chunk size, minimums, keep separator) |
| `vectorstores` | Where vectors live: datasource + schema/table, index type, distance type, dimensions |
| `knowledgebases` | A named knowledgebase binding an endpoint + vectorstore + splitter; its `config` block overrides the splitter's values key for key (e.g. `defaultChunkSize`), so a knowledgebase can size its chunks to its embedding model without naming a splitter of its own |
| `dataActions` | Optional fixed, server-registered operations over existing tables; disabled until explicitly enabled (the packaged kWh PoC entries are disabled) |

A knowledgebase's `config` also accepts `chatEndpoint`: the name of an endpoint
whose chat model serves the knowledgebase's chat while its embeddings keep coming
from the knowledgebase's normal endpoint. A `bedrock`-type chat endpoint builds the
Spring AI Bedrock Converse chat model (Amazon Nova via the Converse API): its config
carries `region` and `model` (an on-demand inference profile id such as
`us.amazon.nova-lite-v1:0` — Bedrock rejects the bare model id). A knowledgebase
config's optional `chatModel` overrides the endpoint's model. Bedrock
endpoints carry no credentials: the Spring AWS SDK default credentials
chain supplies them — the EC2 instance role in production, `AWS_PROFILE`
in development. Embeddings must not move to a Bedrock endpoint without a
re-embedding migration: the vector store's dimensions are pinned to the
embedding model's.

```json
{
	"name": "bedrock",
	"type": "bedrock",
	"config": {
		"region": "us-west-1",
		"model": "us.amazon.nova-lite-v1:0"
	}
}
```

A knowledgebase's `config` also accepts `embeddingContextSize`: the input
size in tokens the knowledgebase's embedding model accepts (e.g. `512` for
the mxbai models, `8192` for `nomic-embed-text`). The ingest path clamps
the chunk size to 60% of it, because the text splitter's approximate tokenizer
undercounts dense (numeric, table-heavy) text against the model's own tokenizer —
without the clamp, chunks that look small enough can be rejected by the
embedding server with a context-size error. The knowledgebase's own value wins over
an `embeddingContextSize` declared on its endpoint; when neither is set
the chunk size is unclamped.

A knowledgebase's `config` also accepts `neighborExpansion` and `neighborBudget`,
which tune how the chat's RAG advisor assembles its context. Each matched
chunk is joined with `neighborExpansion` chunks on either side of it in the
same document (default `1`, `0` disables), so tables and sections split
across chunk boundaries reach the model whole and in reading order;
`neighborBudget` caps the total chunks in the context (default `24`). The
injected neighbors are labeled as surrounding context in the prompt and
are left out of the answer's citations — only matched chunks are cited.

Adding a knowledge base means adding a `vectorstores` entry (its own schema
in an existing database) and a `knowledgebases` entry referencing it. A chat
request may select that knowledgebase only when the authenticated user's server-side
allow-list contains it. The knowledgebase and its datasource must be bound to one
organization; the security configuration is rejected at startup if that binding is
ambiguous. Datasource credentials and Spring AI defaults also live in
`application.properties` or deployment secret configuration.

The vector-store backend used to build knowledgebase drivers is selected in
`application.properties` via `kbadm.store.driver` (`pgvector` | `neo4j`,
default `pgvector`); `ApplicationConfig` wires the matching
`StoreDriverBuilder` bean, which the services autowire to create their
drivers. The default knowledge base used when a chat request omits `kb` is set
the same way via `kbadm.chat.kb` (default `kbzero`); a request may select only
another knowledgebase assigned to the authenticated user.
The request timeout of the OpenAI-compatible chat/embedding clients is set
via `kbadm.openai.timeout` (default `600s`); it caps one request end to end,
so streamed generations from slow reasoning models must complete within it.

## Authentication and fixed data actions

The only client-facing API is `POST /api/chat/stream`. It requires an
authenticated user with a chat role; unauthenticated API requests receive
`401`, and old or unmatched API paths are denied. API clients use HTTP Basic
over TLS. Browser sessions use form login and require a CSRF token for writes.
There is no default user or credential bypass, and `X-Kbadm-Admin-Key` is not
part of the secured API.

Users and scopes are deployment configuration, for example (use a secret
manager rather than committing a password):

```properties
kbadm.security.users[0].username=${KBADM_API_USERNAME}
# Local development only: prefix the raw environment secret with {noop}.
# Production should use a secret manager and a {bcrypt}... value instead.
kbadm.security.users[0].password={noop}${KBADM_API_PASSWORD}
kbadm.security.users[0].organization=ou-a
kbadm.security.users[0].roles[0]=chat_reader
kbadm.security.users[0].kbs[0]=kbzero
# Add kb_importer and/or data_writer plus action grants as required.
# kbadm.security.users[0].actions[0]=kwh-readings.read
# kbadm.security.users[0].actions[1]=kwh-readings.apply
```

Configured passwords must use Spring Security's delegating format, such as
`{bcrypt}...` or, only for local development, `{noop}...`. HTTP Basic clients
send the raw password, not the `{noop}` prefix. Roles may be written with or
without the `ROLE_` prefix. The principal supplies exactly one organization and the
allowed knowledgebase/action lists; request JSON cannot grant them. Across all
configured users, a knowledgebase may belong to only one organization; multiple users
in that organization may share the knowledgebase.

The `dataActions` configuration contains fixed, server-registered operations
over an **existing** table. The browser and model cannot select SQL, a schema,
table, column, organization, datasource, or action. Each action entry declares its
id, its chat-tool surface (`toolName` and `description`, defaulting to the id
with underscores), its knowledgebase, its `enabled` flag, its `operation` (`read`
or `upsert`), and the table metadata: schema, name, unique key columns, server
fixed values, the version column, and the action's **field vocabulary** —
a list of fields, each with a logical `name`, its physical `column`, its
`type` (`integer`, `number`, `string`, `datetime`, `boolean`, `uuid`), its
`role` (`key`, `value`, or `provenance`), optionality, optional numeric
`minimum`/`maximum` bounds, and the `description` the model reads. Key
fields feed the row's natural key unless their column is server-fixed through
`fixedValues`; value fields are the updatable business values; provenance
fields are stamped by the server — exactly one `documentId` provenance field
(the ownership key) and at most one `documentName`. The chat tool bridge
discovers the actions from this configuration — no action, and no business
field, is registered in code — and the executor resolves the same
configuration when an action is invoked, coercing every request row field by
field. The packaged `config.json` contains disabled `kwh-readings.read` and
`kwh-readings.apply` examples for `kbzero` and only
`public.kbzero_kwh_readings_test`; the kWh fields are one possible field
set, not a special case. It does not register `billing` or `intervaldata`.
Enable an action only after reviewing its target, key, fixed values, fields,
and database permissions.

For an authorized user, the model receives only the applicable native
read/plan tools — the configured `toolName` of each granted, enabled action
(the packaged examples expose `kwh_readings_read` and `kwh_readings_plan`,
with input schemas derived from the action's table mapping). Planning writes
nothing and returns a short-lived plan ID. The user must then send a separate
request containing `confirmPlanId`; there is deliberately no automatic apply
tool, and the plan carries its own action id, so confirmation never lets the
request pick the action. Plans are bound to the principal, organization,
knowledgebase, conversation, and action, expire after 10 minutes, are bounded
to 100 active entries, and are single-use. Confirmation and plan outcomes are
emitted as SSE action events.

```sh
# Basic authentication; no session or CSRF token is used for this API client.
curl -N -u "${KBADM_API_USERNAME}:${KBADM_API_PASSWORD}" \
  -H 'Content-Type: application/json' \
  -d '{"kb":"kbzero","prompt":"Summarize the imported notes", "imports":[{"name":"notes.txt","text":"Example notes"}]}' \
  http://localhost:8080/api/chat/stream

# After the model returns a data-plan event, confirm that exact plan.
curl -N -u "${KBADM_API_USERNAME}:${KBADM_API_PASSWORD}" \
  -H 'Content-Type: application/json' \
  -d '{"chatId":"<uuid-from-chat-id-event>","confirmPlanId":"<plan-id-from-data-plan-event>"}' \
  http://localhost:8080/api/chat/stream
```

Writes use prepared values, validated/quoted identifiers, row locking/version
checks, and one transaction. An apply attempt consumes the plan even on
failure; create a fresh plan after failure or an ambiguous timeout. Structured
SLF4J audit events omit values, source names, credentials, and SQL, but durable
audit storage and persistent extraction drafts are still not implemented.
The fixed demo values are not a shared-organization authorization boundary; do not
use these actions with multiple organizations until authoritative ownership and
database-enforced organization isolation are added. See
[chat-data-actions-rbac.md](chat-data-actions-rbac.md) and
[table-data-actions-architecture.md](table-data-actions-architecture.md).

## Getting started

Requirements: Java 17, Maven, an OpenAI-compatible LLM server such as
llama.cpp's `llama-server` (default: `qwen3.8-flash-next-q4-256k` chat +
`nomic-embed-text` embeddings), and PostgreSQL with `pgvector` and/or Neo4j
with a vector index.

There is no root POM; install the library first, then run the app:

```sh
cd kbadmlib && mvn install
cd ../kbadmapp && mvn spring-boot:run
```

### Container build

`build.sh` builds and pushes the app image with podman as
`${LOCAL_REGISTRY:-buildregistry.localdomain}/kbadm:<branch>-<sha>` plus a
`:latest` tag. By default it runs the Maven build locally and copies the
executable war into the runtime image (`Dockerfile`); set
`DOCKERFILE=Dockerfile.multistage` to build both modules with Maven inside
the container instead. The image runs on Spring Boot's default port 8080
(override with `-e SERVER_PORT=...`) and accepts `-e JAVA_OPTS="..."`.

Configure at least one user before starting the app; there is deliberately no
default login. For a local-only `{noop}` setup, export a raw password and use
the property example above. Then stream a chat, import text, or save an image
through the same authenticated endpoint:

```sh
export KBADM_API_USERNAME=chat-user
export KBADM_API_PASSWORD=local-development-secret

# Streaming chat (SSE); testchat.sh uses the same Basic authentication.
./testchat.sh

# Import text and ask a RAG question in one request.
curl -N -u "${KBADM_API_USERNAME}:${KBADM_API_PASSWORD}" \
  -H 'Content-Type: application/json' \
  -d '{"kb":"kbzero","prompt":"Summarize these notes","imports":[{"name":"notes.txt","text":"Example notes"}]}' \
  http://localhost:8080/api/chat/stream

# Save an attached image as a transcribed knowledgebase document (import permission required).
curl -N -u "${KBADM_API_USERNAME}:${KBADM_API_PASSWORD}" \
  -H 'Content-Type: application/json' \
  -d '{"prompt":"What does this receipt say?","saveToKb":true,"attachments":[{"name":"receipt.jpg","mimeType":"image/jpeg","data":"<base64>"}]}' \
  http://localhost:8080/api/chat/stream

# Resume a conversation using the UUID from its first chat-id event.
curl -N -u "${KBADM_API_USERNAME}:${KBADM_API_PASSWORD}" \
  -H 'Content-Type: application/json' \
  -d '{"chatId":"<uuid-from-the-chat-id-event>","prompt":"Hello"}' \
  http://localhost:8080/api/chat/stream
```

The old `/load`, `/refs`, `/ask`, `/scan`, `/import`, `/api/kbs`, and
`/api/kbmgr` HTTP APIs are not available. Browser UI and form-login routes are
separate from this client API; browser API calls still require the session's
CSRF token.

`common.sh` holds environment/host/port variables used by the test scripts.

### End-to-end tests against real infrastructure

The tracked `config.json` is a generic template: localhost placeholders and
empty credentials only, never a real hostname, IP address, username, or
password. Real connection settings live in a gitignored file outside the
classpath (so they are never packaged into the war) and are selected
explicitly. `ConfigLoader` resolves the configuration in this order:

1. `kbadm.config.path` (system property) or `KBADM_CONFIG_PATH` (environment
   variable), when set;
2. the live `kbadm-config.json` in the working directory, when it exists;
3. `config/{profile}/config.json` on the classpath, when `kbadm.profile` /
   `KBADM_PROFILE` is set and the resource exists;
4. the classpath `config.json` (the generic template).

For a local end-to-end run, keep the real settings in `kbadm-config.local.json`
(repo root, gitignored) and let `test-e2e.sh` select it:

```sh
# Builds both modules, starts the app on port 18080 with a throwaway
# chat user (runtime arguments only — never written to disk), then
# exercises the data actions over the authenticated SSE API:
#   1. the model plans a readings change (data-plan event),
#   2. a later request confirms the plan (data-confirm event),
#   3. the model reads the row back (data-read event).
./test-e2e.sh
```

The script writes one row to the configured test table and prints the exact
cleanup command at the end. All of its knobs are environment variables
(`KBADM_E2E_CONFIG`, `KBADM_E2E_PORT`, `KBADM_E2E_KB`, `KBADM_E2E_DOCUMENT`,
`KBADM_E2E_USER`, `KBADM_E2E_PASSWORD`, …); see the script header. The app
must be able to reach the datasource and the knowledgebase's chat/embedding
endpoint; the same flow works inside a podman container by mounting the local
config file and exporting `KBADM_CONFIG_PATH` to it.

## Branches and pull requests

Work lands on `master` through pull requests from short-lived branches.

### Branch naming

Branch names start with one of four prefixes, followed by a dash-separated,
lowercase name that says what the branch is about:

| Prefix | Use | Example |
|--------|-----|---------|
| `feat/` | new functionality | `feat/aws-bedrock-support` |
| `fix/` | bug fixes and test repairs | `fix/stream-reasoning-content` |
| `chore/` | maintenance: builds, dependencies, tooling | `chore/upgrade-spring-ai` |
| `docs/` | documentation-only changes | `docs/import-lifecycle` |

### Pull requests

Feature branches merge into `master` via pull requests. A PR body carries a
one-line summary of what the change does, followed by three sections:

- **Problem** — what was broken or missing, and why it matters.
- **Changes** — what the branch does, area by area (files, classes, config).
- **Verified** — how the change was tested: builds, test suites, live runs.

PR titles are written in the imperative like commit subjects; commit messages
follow the 50/70 rule (subject at most 50 characters, body wrapped at 70).

## Project status

Actively under early development. The pgvector and Neo4j backends, config
system, authenticated streaming chat, and chat-based document ingestion are
implemented. SQL-table-derived vectorization, durable audit storage, persistent
extraction drafts, and MCP endpoints remain on the roadmap. The fixed kWh data
action is a disabled PoC, not a general multi-organization write API; some values
(Neo4j host, document paths) are still hardcoded. Expect rough edges.

## License

BSD 2-Clause — see [LICENSE](LICENSE).
