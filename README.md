# KB Admin (kbadm)

An adapter/conduit layer that turns **any database into an LLM knowledge base** by
adding and managing vector tables inside *existing* databases — no separate
vector database to migrate to. Point kbadm at a PostgreSQL (pgvector) or Neo4j
instance, define a knowledge base in `config.json`, and the instance gains a
vector store you can query through REST APIs, Spring AI Advisors (RAG),
and — as the project matures — MCP endpoints.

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
- **Multiple ingestion paths.** Documents are read with the Spring AI Tika
  reader (PDF and other formats), split with a configurable text splitter,
  embedded, and written to the vector store. The plan is to also derive vectors
  from other sources — including rows of existing traditional SQL tables —
  via upload APIs and the document synchronizer.
- **Consumption surfaces.** Spring AI `VectorStore` and `QuestionAnswerAdvisor`
  instances per KB, REST endpoints for load/search/ask, a streaming
  (SSE) chat endpoint compatible with MUI X Chat, and **KBOS** — a React
  web OS (`kbos-web/`, served at `/llm/kbos/`) with files, notes, and a
  terminal chat over the knowledge bases.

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
  - `KBController` — `POST /load/{kb}` (load documents into a KB),
    `POST /refs/{kb}` (similarity search), `POST /ask/{kb}` (RAG question
    answering via `QuestionAnswerAdvisor`).
  - `chat/ChatController` + `ChatService` — `POST /api/chat/stream` streaming
    chat over SSE (JSON or form-encoded), wired with an advisor stack:
    re-reading, chat memory, question-answering against the vector store,
    suggestion generation, and logging. Image attachments go to the vision
    model; with `"saveToKb": true` in the request, every image is
    transcribed by a dedicated vision-model call and the transcription is
    saved to the chat's KB through the full document lifecycle. Every chunk
    the retrieval matches is recorded as a citation of the answer it
    grounds: emitted as a `sources` SSE event, stored in the
    `chat_message_source` table, readable back through
    `GET /api/chat/conversations/{id}/sources`, and
    `GET /api/chat/matches` lists the recent conversations that cited
    documents.
  - `KbAdminController` — the admin API behind the KBOS desktop:
    `GET /api/kbs` (the configured knowledge bases),
    `GET /api/kbs/{kb}/documents` (registered documents with their
    validator status), `GET`/`PUT`/`DELETE /api/kbs/{kb}/documents/{id}`
    (fetch the whole document — verdict, tags, timestamps and its
    text reconstructed from its ordered chunks — save an edit, or
    delete the document with its chunks and vectors),
    `PUT /api/kbs/{kb}/documents/{id}/tags` (replace a document's tag
    set, rewriting both the document row's tag column and the store's
    normalized tag tables),
    `GET /api/kbs/tags` (every tag that holds documents across the
    knowledge bases, each naming its KB and its document count),
    `POST /api/kbs/{kb}/documents` (create a document from text —
    it travels the full lifecycle, with the body's description and
    tags stamping the row: derived content carries its provenance
    and its `derived` marker there).
    Saving goes through the document lifecycle: the stored chunks are
    reconciled against the new text and changed content is re-ingested,
    so a document and its vectors never drift apart.
  - `KbManagerController` — the knowledge base manager's API:
    `GET /api/kbmgr/status` (every configured knowledge base's store
    health: which lifecycle tables its schema holds, the document,
    vector and link counts, the orphaned-chunk count, the validator
    verdict breakdown and the overall verdict),
    `GET /api/kbmgr/options` (the endpoints, datasources and
    textsplitters a new knowledge base can bind),
    `POST /api/kbmgr` (create a knowledge base: its PostgreSQL schema
    and full init schema are built and the config entries are
    persisted to the live config file — a `kbadm-config.json` in the
    working directory by default, which `ConfigLoader` prefers over
    the packaged `config.json` so new knowledge bases survive
    restarts),
    `POST /api/kbmgr/{kb}/upgrade` (re-run the idempotent init schema
    over the store, gaining any lifecycle table or column it has
    fallen behind on) and
    `POST /api/kbmgr/{kb}/repair` (rebuild broken chunk link sets
    from the stored chunks and re-register orphaned chunk groups as
    documents from their own metadata — no re-embedding).

## KBOS (web desktop)

`kbos-web/` is a React (Vite) front-end that turns the knowledge bases into a
small operating system, served by the Spring app at `/llm/kbos/`:

- **Desktop** with a menu bar, dock (bottom, left or right — the
  desktop icons keep the opposite edge), launcher (`Ctrl+Space`),
  notifications and a right-click context menu; free-floating,
  resizable windows; a
  folder per recent chat that cited documents, opening a Files view of
  exactly the cited documents; and a folder per registered tag
  (`GET /api/kbs/tags`), opening a Files view filtered to the
  documents carrying that tag.
- **Files** — knowledge bases as drives, their documents Finder-style with
  their lifecycle status; open, delete, or ask a KB, or open a document
  into the Editor or Vmax app (one window per document); the sidebar lists the
  tags found in the current document set and filters by them, and the
  document's context menu lists every tag in the KB with check marks,
  toggling a document's tags through the tags endpoint above.
- **Notes** — view and edit a document; saving uses the
  `PUT /api/kbs/{kb}/documents/{id}` lifecycle above. Opened with no
  document it composes one: the title bar turns into an editable
  field naming the new document, a KB picker chooses where it lands,
  and Save creates it through `POST /api/kbs/{kb}/documents`.
  Markdown is auto-detected and offered as a rendered preview (drafts
  open rendered); the toolbar toggle forces either view, and the
  renderer escapes its input so imported text can never inject HTML.
- **Editor** — the Monaco editor from VS Code, bound to one document
  per window (Files opens documents into it); saving runs the same
  lifecycle as Notes. Opened with no document it composes a new one
  like Notes does. Monaco is lazily loaded on first open.
- **Vmax** — a vi/vim clone: Monaco with the monaco-vim keybindings,
  modal editing with a mode status line and a `:` cmdline; `:w` and
  `Ctrl/Cmd+S` save through the same document lifecycle. One document
  per window like the Editor; opened empty it composes a new one.
- All three editors share one chrome: the document's title sits in
  the window title bar, next to the KB it lives in (a picker while
  composing), its lifecycle status pill and the Save button. Closing
  a window with unsaved changes asks first.
- **Terminal** — a chat interface: anything that is not a local command is
  streamed back from `POST /api/chat/stream`, resuming the chat by its id.
- **Agent** — the MUI X chat surface styled after the OpenCode TUI: the
  answer streams under a collapsible reasoning block, the chat id is
  remembered per KB, and the KB selector picks what it answers from.
- **Messages** — a macOS Messages-style browser of the stored chats:
  the picked conversation's thread (from `GET /api/chat/conversations`)
  in the MUI X chat window, the KB's session list in a sidebar; pick a
  conversation to continue it or compose a new one. Each conversation
  row carries the derive actions: summarize it or turn it into working
  notes (`POST /api/chat/conversations/{id}/derive`), opening the
  derived text in Notes as an editable draft that, when saved, becomes
  a derived document of the KB — full lifecycle, `derived` tag, and
  the source chat named in its description.
- **Calendar** — a macOS-style month view of a KB's documents on the days
  they were created or modified; double-click a document to open it in
  Notes.
- **KB Manager** — the knowledge bases' store health (`GET
  /api/kbmgr/status`): one row per KB with its schema, the document,
  vector, link and orphaned-chunk counts and a verdict badge (OK /
  needs repair / missing tables); a row expands to its binding,
  verdict breakdown and the fix for whatever is wrong. The actions
  create a new KB in its own **New KB** window (a launch-only app the
  manager opens; its schema and lifecycle tables are built through
  `POST /api/kbmgr` and registered in the live config file), upgrade
  a store that has fallen behind the current schema, and repair
  broken document/chunk state without re-embedding.
- **Import** — populate a knowledge base: drop files, whole folders
  or `.zip` archives onto the window (archives are unpacked in the
  browser, folders become path-derived tags), and each file runs
  `POST /import/{kb}` — the full document lifecycle, deduplicated by
  content hash, so re-importing an unchanged file is skipped and a
  changed one is reconciled. The queue shows the verdict per file;
  the KB Manager's rows carry the same entry point with the KB
  preselected.
- **Settings** and **Guide** — session/look-and-feel and in-OS docs.
  Settings carries a light/dark theme switch and a dock-side
  switch (bottom, left or right; persisted per browser, applied
  live — including inside the Monaco editors and the MUI
  chat/table surfaces); the light palette is modelled on the macOS
  Calendar look: white surfaces, near-black text, soft pastel chips.

When the backend is not reachable KBOS falls back to a demo world
(`src/api/demo.js`) so the desktop stays explorable.

Building (the production bundle is committed under
`kbadmapp/src/main/resources/static/kbos/`, so Node is only needed to
change the front-end):

```sh
cd kbos-web && npm install
npm run build     # outputs into the Spring app's static resources
npm run dev       # dev server on :5173, proxying /llm/api to :8080
node scripts/smoke.mjs   # headless-Chrome smoke test (npm run dev first)
```

## Chat history

Every chat is a first-class entity like a document: a new chat gets a UUID,
the first SSE event (`event: chat-id`) reports it to the client, and sending
that UUID back as `"chatId"` resumes the chat. The whole exchange — user
prompt and assistant answer with its reasoning — is stored per message in
the `chat_message` table on the chat KB's datasource (`JdbcChatMemoryRepository`),
so the history survives restarts and the memory advisor rebuilds the prompt
context of a resumed chat from the database (windowed to the most recent
messages).

## Citations

Every answer knows where it came from. A `RecordingVectorStore` wraps the
retrieval of each request and records every chunk the search matches —
its document, its position in that document, its score, and an excerpt —
as a citation of the answer. The citations are emitted to the client as a
`sources` SSE event (a JSON array) before the stream ends and stored
alongside the exchange in the `chat_message_source` table, linked to the
stored assistant message; a restored conversation reads them back through
`GET /api/chat/conversations/{id}/sources`.

The KBOS chat apps carry the citations in the answer's message itself —
as `source-document` message parts — drawn as chips under the answer's
text: one per document, opening it in Notes, with a *show all* action
opening a Files window listing exactly the cited documents — and the
desktop grows a folder per recent conversation that cited documents
(`GET /api/chat/matches`), labelled with the conversation's first
question and opening that filtered Files view.

## Document lifecycle

Documents and vector chunks are first-class, tracked entities — not anonymous
embeddings. This is what the project's fine-grained access goal rests on:
because every chunk belongs to exactly one document, retrieval can be
restricted to the documents a user has access rights to, instead of prompts
poured over every chunk in the store at will.

Each knowledge base's database carries three tables:

| Table | Purpose |
| --- | --- |
| `document_store` | One row per document: `id` (UUID), `name`/`description` (title/path), chunk `total`/`chunks`, lifecycle `status` and `reason`, timestamps. The row is created at upload time so the system can tell whether a document has already been uploaded. |
| `vector_store` | The embedded chunks: `id` (UUID), `content`, `metadata`, `embedding`. Each chunk's metadata carries `source` (document name), `parent_document_id` (the document UUID), `chunk_index`, and `total_chunks`. |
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
two normalized tables per KB schema:

| Table | Purpose |
| --- | --- |
| `tags` | One row per distinct tag name. |
| `document_tag` | The `(document_id, tag)` link rows. |

The file's own timestamps are preserved: `created` is the file's birth
time, `modified` its last modification time, and `timestamp` the ingest
(or last verification) time — the validator and repairer keep whatever
timestamps a document already carries instead of stamping "now" over
them. Chunk metadata additionally carries the document's `tags`.

`POST /import/{kb}` (multipart) is the upload path for remote sync
scripts that post file contents: the part `file` carries the document,
and the form fields carry `tags` (comma-separated), `created` and
`modified` (Unix seconds), and `sha256` (computed server-side when
absent). The server never reads the remote file system. Before ingesting,
it deduplicates: a document whose content hash is already registered
`Complete` is skipped, and so is one whose name and modified time match
a `Complete` registration (the re-sort case); anything else runs the
ingest/reconcile lifecycle. The response reports the action taken
(`ingested`, `reconciled`, or `skipped`) with the validator verdict.

`libsync.py` in the repository root is the reference client: it walks a
library tree (by default the FreeBSD NAS library), derives tags from the
path components, hashes and timestamps each file, and posts them to the
API — statelessly, re-reading the server's document registry each run so
nightly runs resume incrementally. It runs from cron on the source host:

```sh
0 3 * * * /usr/local/bin/python3.12 /root/libsync.py \
    --api http://localhost:8080/llm --kb library \
    --root /zall/library/Library >> /var/log/libsync.log 2>&1
```

The `library` KB (own `library` schema, 1024-dimension `mxbai-embed-large`
embeddings) is configured in all three `config.json` files; its schema
bootstraps itself from the driver's idempotent `initSchema()`.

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
| `endpoints` | LLM endpoints (e.g. llama.cpp OpenAI-compatible URL, chat model, embedding model) |
| `datasources` | JDBC connections to existing databases |
| `textsplitters` | Chunking options (chunk size, minimums, keep separator) |
| `vectorstores` | Where vectors live: datasource + schema/table, index type, distance type, dimensions |
| `knowledgebases` | A named KB binding an endpoint + vectorstore + splitter; its `config` block overrides the splitter's values key for key (e.g. `defaultChunkSize`), so a KB can size its chunks to its embedding model without naming a splitter of its own |

A KB's `config` also accepts `embeddingContextSize`: the input size in
tokens the KB's embedding model accepts (e.g. `512` for the mxbai models,
`8192` for `nomic-embed-text`). The ingest path clamps the chunk size to
60% of it, because the text splitter's approximate tokenizer undercounts
dense (numeric, table-heavy) text against the model's own tokenizer —
without the clamp, chunks that look small enough can be rejected by the
embedding server with a context-size error. The KB's own value wins over
an `embeddingContextSize` declared on its endpoint; when neither is set
the chunk size is unclamped.

A KB's `config` also accepts `neighborExpansion` and `neighborBudget`,
which tune how the chat's RAG advisor assembles its context. Each matched
chunk is joined with `neighborExpansion` chunks on either side of it in the
same document (default `1`, `0` disables), so tables and sections split
across chunk boundaries reach the model whole and in reading order;
`neighborBudget` caps the total chunks in the context (default `24`). The
injected neighbors are labeled as surrounding context in the prompt and
are left out of the answer's citations — only matched chunks are cited.

Adding a knowledge base is then just: add a `vectorstores` entry (its own
schema in an existing database), a `knowledgebases` entry referencing it, and
call the API with that KB name. Datasource credentials and Spring AI defaults
also live in `application.properties`.

The vector-store backend used to build KB drivers is selected in
`application.properties` via `kbadm.store.driver` (`pgvector` | `neo4j`,
default `pgvector`); `ApplicationConfig` wires the matching
`StoreDriverBuilder` bean, which the services autowire to create their
drivers. The knowledge base served by the streaming chat endpoint
(`/api/chat/stream`) is set the same way via `kbadm.chat.kb` (default
`intervaldata`; e.g. `kbone` holds the FreeBSD Handbook test documents).
The request timeout of the OpenAI-compatible chat/embedding clients is set
via `kbadm.openai.timeout` (default `600s`); it caps one request end to end,
so streamed generations from slow reasoning models must complete within it.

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

```sh
# Load documents into a KB (JSON list of file paths; runs the full
# ingest/validate/register lifecycle and returns each document's status)
curl -X POST http://localhost:8080/load/kbzero \
  -H 'Content-Type: application/json' -d '["Books/handbook.pdf"]'

# Similarity search
curl -X POST http://localhost:8080/refs/postgres1 \
  -H 'Content-Type: application/json' -d '{"question": "how do I ..."}'

# Ask the knowledge base (RAG)
curl -X POST http://localhost:8080/ask/postgres1 \
  -H 'Content-Type: application/json' -d '{"question": "how do I ..."}'

# Streaming chat (SSE)
./testchat.sh

# Streaming chat that saves the attached image to the KB as a
# transcribed document
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"prompt": "What does this receipt say?", "saveToKb": true, "attachments": [{"name": "receipt.jpg", "mimeType": "image/jpeg", "data": "<base64>"}]}'

# Streaming chat in a named conversation: the first event reports the
# new chat's id; send it back as "chatId" to resume the chat with its
# stored history
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"prompt": "Hello", "chatId": "<uuid-from-the-chat-id-event>"}'

# Import one uploaded document with its import metadata (the sync
# scripts post file contents; see libsync.py)
curl -X POST http://localhost:8080/import/library \
  -F "file=@handbook.pdf" -F "tags=Books,Computing" \
  -F "created=1552576166" -F "modified=1730536200"
```

`common.sh` holds environment/host/port variables used by the test scripts.

## Deployment (AWS Lightsail)

The app deploys as an executable war (built with `spring-boot-maven-plugin`
`data=@{maven.war.plugin.war.embeddedclassifier}` so the runnable jar sits next
to the thin war) on an Ubuntu 24.04 Lightsail instance running nginx +
php-fpm + MySQL alongside the site.

- Config: `kbadmapp/src/main/resources/config/production/config.json` is
  packaged into the war and loaded when `KBADM_PROFILE=production` is set; it
  uses `127.0.0.1` for the llama.cpp OpenAI-compatible endpoint (`:11435/v1`)
  and PostgreSQL.
- nginx: PHP site on port 80; the Spring Boot app on `127.0.0.1:8081` is
  exposed under `http://<host>:8080/llm/` via a second server block
  (`/etc/nginx/snippets/kbadm-proxy.conf`, port 8080, `proxy_pass` to 8081).
- systemd: `/etc/systemd/system/kbadm.service` runs
  `java -jar /opt/kbadm/kbadmapp.war` with `KBADM_PROFILE=production`.
- Secrets: there is no environment-variable interpolation in `ConfigLoader`,
  so the datasource passwords in the packaged profile config must be filled in
  before packaging (the file in git keeps them empty); restrict read access to
  the deployed war accordingly.
- The embedding/chat server must expose an OpenAI-compatible API with
  `--embeddings` enabled (llama.cpp serving `nomic-embed-text` at 768
  dimensions and the chat model).
- First deploy runs `CREATE EXTENSION IF NOT EXISTS vector` on the
  `intervaldata` database as the superuser (the kbadm user owns the database
  but is not a superuser).
- The instance profile needs the `lightsail:DownloadDefaultKey` managed policy
  attached (console: instance → Security → SSH keys → Manage) to fetch the
  SSH key with `aws lightsail get-instance-access-details`.

## Project status

Actively under early development. The pgvector and Neo4j backends, the config
system, and the chat/ask APIs work; document upload APIs, SQL-table-derived
vectorization, and MCP endpoints are on the roadmap, and some values (document
paths) are still hardcoded. Expect rough edges.

## License

BSD 2-Clause — see [LICENSE](LICENSE).
