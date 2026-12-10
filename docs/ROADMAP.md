# kbadm / kbos roadmap notes

Design notes from the December 2026 sessions: where the knowledge-base
chat is headed beyond retrieval. Not a commitment - a parking lot for
ideas that have been thought through but not built.

## The direction

Persistent, shareable document groupings, and beyond that persistent
prompts and skills. The differentiator of a knowledge base versus a
simple chat: a simple chat has **stateless context**; a knowledge base
with sets/prompts/skills has **reusable scope**. "Ask the Q3 bills
about discrepancies" stops being something re-assembled every time and
becomes an object you can name, pin, and hand to someone else - the
difference between a search box and a workspace.

## The conceptual stack

| Rung | What it is | What exists today |
|---|---|---|
| Documents | the raw corpus | full lifecycle: `document_store`/`document_chunk`/vectors, validator, repairer |
| **Sets** | persistent, shareable groupings | the tag tables already exist (`document_tag`/`tags`) - a set is arguably a named, ordered tag with richer semantics (order, per-doc notes, "this is the Q3 bills") |
| **Prompts** | named questions/instructions over a set | derive-prompt contracts, `SuggestionGeneratingAdvisor` - the pieces exist, just not user-owned and persistent |
| **Skills** | procedures: *how* to answer over a set (steps, formats, tools) | nothing yet - but a skill is mostly "prompt + set-binding + maybe a tool", i.e. the rungs above composed |

## Document loading into a chat (the "set" feature)

The motivating problem: retrieval returns chunks, but the question
often spans chunk boundaries ("the table on page 3 versus the totals on
page 5"). Attachments (Agent app) already solve the ephemeral case - a
PDF rendered page-by-page and read whole by the vision model, nothing
persisted. What is missing is *sticky, KB-native* loading.

Three designs were weighed:

- **A. Whole-document expansion in the advisor.** Evolution of
  `NeighborRagAdvisor`: when a document matches strongly, pull its
  entire chunk chain instead of neighbors, bounded by a token budget.
  No UI, no new state; fixes cross-chunk questions automatically
  whenever a document matches. Only fires on retrieval matches.
- **B. Pinned/named document sets per conversation.** The chosen
  direction. A set is a first-class object: a named grouping of
  documents that acts as the datasource for a chat renderer. UI path:
  multi-select in Files -> right-click "Ask..." -> Agent window opens
  with `win.props.docSet` and renders against that set. Citation chips
  carry document ids, so "pin these" from a chat answer creates the
  same object from the other direction.
- **C. Agentic tools.** Function-calls `search_kb(query)` /
  `load_document(id)`; the model searches, sees the list, loads what it
  needs. True agent behavior, most machinery, least predictable;
  overlaps heavily with A+B deterministically. Deferred until skills
  justify it.

Open questions for B (parked, to be decided before building):

1. **Ephemeral vs saved set.** Saved is the right long-term shape (a
   set becomes a kbos object like a smart folder/tag, reusable across
   chats, shareable, exportable); ephemeral is a strict subset.
2. **Where the set lives.** Client-side (list of document ids in the OS
   store / localStorage, like jobs and chat ids; the chat request just
   carries `documentIds` and the backend fetches full texts via the
   driver) versus server-side (a `chat_document_set` table keyed by
   conversation; survives everything, works from any client).
   Client-side is consistent with kbos house style; server-side is what
   a saved, reusable set eventually wants.
3. **Set as scope vs set as context.** Two semantics:
   - *Set + KB*: additive - answer from these documents and the KB.
   - *Set only*: the set replaces retrieval - "this is the whole
     universe for this chat" (like attachment turns). For the bill
     workflow "set only" is probably wanted; additive is the friendlier
     default. Possibly a per-chat toggle.
4. **Budget.** A set of 14 bills is ~230 KB of text (~60K+ tokens) -
   too much to re-inject every turn. Whole docs when they fit, honest
   truncation notices when they don't; a manifest-plus-on-demand
   variant drifts toward design C.

Reconstruction is cheap: `IDriver` already has `findDocument`,
`getDocumentChunks` (ordered by `chunk_index`), `listDocuments`, tags -
concatenating a document's chunks in order rebuilds its full text.

## Design principles that shape it

1. **Sets are data, not config.** Tags live in the database per-KB and
   survive rebuilds; `config.json` is for infrastructure. Keep sets
   (and later prompts/skills) as rows, KB-scoped - shareable by
   export/import, no collision with the config file's role. The New-Kb
   app writes live config; sets must not go through that path.
2. **Sharing needs an identity story.** A set can reference documents
   *by content hash* (SHA-256 dedup already exists), so the same set
   works across KBs and survives re-ingestion. Prompts and skills are
   plain text, trivially shareable. Keep everything KB-relative to
   dodge the credentials/KB-name binding problem.
3. **Skills want an execution loop; prompts don't.** A persistent prompt
   is "prefill the composer over this set" - a UI feature that can ship
   early. A skill ("compare these bills, check base+low+high
   arithmetic, flag outliers") implies the model doing things -
   retrieval, document loading, computation - which is design C. So
   prompts/skills-lite first; true skills when the tool loop exists.

## Suggested build order

1. **Sets first** - the datasource everything else binds to. Contained
   build: tag tables + Files multi-select + "Ask..." window prop +
   labeled full-text injection (set-only semantics, budget-clamped),
   client-side storage. Design A (whole-document expansion in the
   advisor) can come along as the automatic fallback; both share one
   labeled-injection mechanism and one budget.
2. **Saved prompts second** - pure persistence + composer integration.
3. **Skills last** - needs the agent loop.

The bill-audit workflow (parse usage-history tables, cross-bill
majority vote, flag misreads) is the perfect first *skill* target:
there is ground truth for whether it works.

## Shipped along the way (context for the above)

- Agent app attachments (commit `c923edd`): the paperclip now works -
  images upload base64; PDFs render page-by-page to JPEG via pdf.js
  (max 10 pages, 3 files, 10 MB) and ride the image path. Nothing is
  persisted to a KB - reading a document (chat attachment) and
  ingesting one (Scan app, `saveToKb`) remain distinct paths.
- Attachment turns skip the RAG advisor per-request (media present ->
  answer from the attachment); subsequent attachment-free turns are
  KB-active again. Chat memory carries the thread across.
- Chat history is shared per database (`public.chat_message` on
  pgvector_db; `intervaldata` has its own pair). No `kb` column: the
  KB dropdown scopes retrieval only, not storage or listing. A per-KB
  scoping fix (a `kb` column + filtered summaries) is a known,
  deferred option.