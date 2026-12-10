# AGENTS.md

Guidance for AI coding agents working in this repository.

## What this project is

`kbadm` (KB Admin) is an adapter/conduit that exposes existing databases as
LLM knowledge bases by adding and managing vector tables inside them
(PostgreSQL + pgvector, Neo4j vector index). Consumption happens through REST
APIs and Spring AI (`VectorStore`, `ChatClient`, RAG advisors); MCP endpoints,
document-upload APIs, and deriving vectors from existing SQL tables are planned.
See `README.md` for the full overview.

## Repository layout

- `kbadmlib/` — core library (`io.labber:kbadmlib`, jar). Package root
  `io.labber.kbadm`:
  - `config/` — `Config`, `EndpointConfig`, `DatasourceConfig`,
    `TextsplitterConfig`, `VectorstoreConfig`, `KnowledgebaseConfig`,
    `ConfigLoader` (loads `config.json` from the classpath with Gson).
  - `driver/` — `IDriver`/`Driver`: binds a store to a Spring AI `ChatClient`
    and `VectorStore`, plus document/chunk queries.
  - `store/` — `IStore`, `IStoreConfig`, `IStoreMetadata`, `IStoreAdmin`
    abstractions (several are still empty placeholders).
  - `model/` — `Document`, `Chunk`, `DocumentChunk`, `Metadata`, request/
    response and status types, plus JDBC row mappers.
  - `validator/` — `DocumentValidator`/`DocumentRepairer`: reconcile document,
    chunk, and vector-row state.
  - `synchronize/` — `DocumentSynchronizer`: ingestion/sync pipeline.
  - `impl/pgvector/` and `impl/neo4j/` — backend implementations
    (`*ConfigLoader` assembles datasource + chat/embedding models + vector
    store + driver for one named KB).
- `kbadmapp/` — Spring Boot web app (`io.labber:kbadmapp`, war) built on the
  lib: `KBController` (`/load/{kb}`, `/refs/{kb}`, `/ask/{kb}`),
  `chat/ChatController` (`POST /api/chat/stream`, SSE), `ChatService`
  (advisor stack), `JdbcChatMemoryRepository` (chat history in the
  `chat_message` table), `Application`, Spring config classes.
- Root scripts: `common.sh` (env vars for hosts/ports used by test scripts),
  `testchat.sh` (smoke-test the streaming chat endpoint).

## Building and running

There is **no root/aggregator POM**. Each module declares
`spring-boot-starter-parent` directly, and `kbadmapp` depends on the installed
`kbadmlib` artifact. Build order matters:

```sh
cd kbadmlib && mvn install      # must come first
cd ../kbadmapp && mvn spring-boot:run
# or package the war: mvn package
```

- Java 17 (`maven.compiler.source/target` 17), Spring Boot 4.1.0,
  Spring AI 2.0.3 (one advisor dependency is pinned to 1.1.8).
- Tests in `kbadmlib/src/test` are **integration tests against live
  infrastructure** (Postgres/pgvector, Neo4j, a running LLM endpoint) —
  they will fail without
  those services and credentials. Don't assume `mvn test` passing or failing
  reflects code correctness in a sandbox; prefer compiling
  (`mvn -q compile` / `install -DskipTests`) and note when tests were skipped.

## Configuration model

`kbadmapp/src/main/resources/config.json` is the heart of the system: named
`endpoints` (llama.cpp/OpenAI-compatible URL/models; the `ollama` type is
also supported), `datasources` (JDBC), `textsplitters`,
`vectorstores` (schema/table, index type, distance type, dimensions), and
`knowledgebases` binding endpoint + vectorstore + splitter under a KB name; a
KB's own `config` block overrides its textsplitter's values key for key
(`DocumentSynchronizer.forKnowledgebase`), so a KB can size its chunks to its
embedding model (the mxbai embedding models stop at 512 tokens) without naming
a splitter of its own.
Controllers take the KB name as a path variable; `ConfigLoader` loads the
file and a backend-specific `*ConfigLoader` constructs everything per request.
Spring AI / datasource defaults also live in `application.properties`.
When you change one backend's config shape, mirror it in both `pgvector` and
`neo4j` loaders and in both main and test `config.json`.

## Code conventions

- Tabs for indentation; the existing style puts a space inside control-flow
  parens: `if( cond ) {`, and method parameters one-per-line with trailing
  commas in builder chains. Match surrounding formatting.
- Classes carry the BSD header `// Copyright (c) <years>, John Grundback` —
  keep it on new files and extend the year range when modifying.
- Javadoc stubs (`/** ... */` with `@param`/`@return`) are used liberally even
  when terse; keep new code consistent.
- Backend-neutral abstractions live in the `store`/`driver`/`config` packages;
  vendor-specific code goes under `impl/<backend>`. New vector backends should
  follow the `impl/pgvector` pattern: `*StoreConfigImpl`, `*StoreImpl`,
  `*StoreMetadataImpl`, `*DriverImpl`, `*ConfigLoader`.
- Errors are signalled with `KBException` in the lib layer.

## Document lifecycle (the intended save path)

Documents and chunks are first-class, tracked entities; the whole point is
fine-grained access, so retrieval must be restrictable per document, not per
anonymous chunk. A proper document save fills three tables and is verified:

1. `document_store` row on upload (UUID id, name/path, status `Initial`) —
   the duplicate check for "have we uploaded this already?".
2. Text extracted (Tika) and split, chunks embedded into `vector_store` with
   metadata `source`, `parent_document_id`, `chunk_index`, `total_chunks`.
3. One `document_chunk` link row per chunk (`document_id` ↔ `vector_id`).
4. `DocumentValidator` reconciles all three and writes the verdict to
   `document_store.status`/`reason` (`Initial`/`Incomplete`/`Inconsistent`
   (repairable by `DocumentRepairer`)/`Failed`/`Complete`). An upload is only
   complete when all three tables are consistent.

A working reference library lives in `kbzero` on `pgsql02` (`pgvector_db`,
`public` schema; reach it via `ssh lab` + `psql -h pgsql02.localdomain -U
postgres -d pgvector_db`) — inspect it before changing document/chunk models.

**Current state:** the write path is wired end to end —
`DocumentSynchronizer.ingestDocument()` extracts (Tika), splits
(`TokenTextSplitter`), stamps chunk metadata, and embeds via the driver's
`VectorStore`, and `synchronize(File)` then registers the
`document_store` row and `document_chunk` links through
`synchronizeDocument()`, and `synchronizeText(name, text)` runs the same
lifecycle for text that never came from a file. The app routes
`POST /load/{kb}` (JSON body: a list of document file paths) through
`KBService.loadDocuments()`, which builds the synchronizer from the KB's
`textsplitter` config; the chat scan path saves via `ChatService` when the
request sets `"saveToKb": true` (a dedicated vision-model transcription
per image, then `synchronizeText`). Re-uploads of a registered document are
reconciled (`DocumentSynchronizer.reconcileDocument()`): the validator and
`DocumentRepairer` judge the stored state and the fresh content is compared
with the stored chunks — identical data is left alone, broken links are
repaired by re-registration, and changed or broken chunk sets are replaced
copy-on-write: the fresh chunks are embedded first and the superseded
rows/links/document go afterwards, so a failed embedding cannot destroy
the document (the stale chunks are named by id via the driver
`deleteChunks(Collection<String> ids)`, because the fresh rows carry
the same `source`). Chat history works the same way: every chat has a UUID
(reported to the client as the stream's first `chat-id` event; send it back
as `"chatId"` to resume), and the full exchange — prompt, answer, and
reasoning — is stored per message in the `chat_message` table via
`JdbcChatMemoryRepository`, which also feeds the memory advisor the resumed
chat's context. `ChatService.saveChatHistory()` writes the rows when the
stream ends; the repository's `saveAll()` is a deliberate no-op so the
windowed memory cannot truncate the stored record. When building
upload/save features, route them through
`DocumentSynchronizer` rather than adding another path that skips the
three-table lifecycle. The reference write path also lives in
`kbadmlib/src/test/java/io/labber/jdbc/JdbcTest4.java` and the end-to-end
ingest tests in `SynchronizerTest` (clean `testkb_*` namespaces).

## Gotchas and current state

- Large amounts of commented-out code are deliberate work-in-progress
  (backend swaps, experiment tracking). Do not delete it casually; it usually
  marks the alternative implementation being toggled.
- Some values are hardcoded and should not be treated as configurable yet:
  Neo4j host/credentials in `ChatService`, embedding dimensions in a few
  places, and the `uuid` column type in `PgVectorStoreDriverImpl`.
- Schema initialization is intentionally disabled on vector stores
  (`initializeSchema(false)`); DDL lives in the driver implementations.
- SQL in the pgvector driver is string-concatenated with naive quote
  escaping — fine to note, but avoid adding new concatenated SQL; prefer
  prepared statements.
- `StoreAdmin`/`IStoreAdmin` are empty placeholders reserved for future admin
  operations; don't assume they're dead code to remove.
- The git history ("Adding Chat Advisors...", "Integrating ... Neo4j ...")
  reflects rapid iteration; when unsure why something looks odd, check `git
  log`/`git blame` before refactoring.
- The `comp/` directory is a stray build-output artifact tree; leave it alone.

## Before committing

- Follow the **50/70 rule** for git commit messages: a subject line of at
  most 50 characters (imperative mood, no trailing period), a blank line,
  then a body wrapped at 70 characters explaining what and why.
- `mvn -q install -DskipTests` in `kbadmlib`, then `mvn -q package
  -DskipTests` in `kbadmapp`, must both succeed.
- Keep README sections in sync if you add endpoints, config keys, or backends.
- Never commit real credentials — the tracked config files currently contain
  only empty/local-dev placeholders; keep it that way.
