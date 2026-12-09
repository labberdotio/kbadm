//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// Demo mode: a small offline world so KBOS is fully explorable when
// the kbadm backend (and its Postgres/Neo4j/LLM infrastructure) is not
// reachable. Everything here mimics the shapes the real API returns.

export const demoKbs = [
	{
		name: 'kbzero',
		endpoint: 'demo:llama.cpp',
		vectorstore: 'demo:pgvector.public.vector_store',
		textsplitter: 'demo:tokens',
	},
	{
		name: 'intervaldata',
		endpoint: 'demo:ollama',
		vectorstore: 'demo:pgvector.public.vector_store',
		textsplitter: 'demo:sentence',
	},
	{
		name: 'fables',
		endpoint: 'demo:llama.cpp',
		vectorstore: 'demo:neo4j',
		textsplitter: 'demo:tokens',
	},
];

const doc = (
	id,
	name,
	chunks,
	status,
	modified,
	description,
	tags
) => ({
	id,
	name,
	description: description ?? '',
	chunks,
	total: chunks,
	status,
	reason: status === 'Complete' ? '' : 'demo document',
	created: modified,
	modified,
	timestamp: modified,
	// the real API derives tags from the import path; the demo data
	// carries a few so the Files app's tag filter is explorable
	tags: tags ?? [],
});

export const demoDocuments = {

	kbzero: [
		doc('d1000000-0000-0000-0000-000000000001', 'readme.txt', 3, 'Complete', '2026-11-09T14:02:11Z', 'What this KB is about', ['kbos']),
		doc('d1000000-0000-0000-0000-000000000002', 'handbook.md', 12, 'Complete', '2026-11-08T09:41:52Z', 'Reference handbook', ['kbos', 'reference']),
		doc('d1000000-0000-0000-0000-000000000003', 'meeting-notes.txt', 2, 'Inconsistent', '2026-11-07T17:20:03Z', 'Chunk links drifted', ['notes']),
	],

	intervaldata: [
		doc('d2000000-0000-0000-0000-000000000001', 'interval-training-plan.md', 8, 'Complete', '2026-11-09T07:15:44Z', 'Weekly plan', ['training']),
		doc('d2000000-0000-0000-0000-000000000002', 'recovery-protocols.txt', 5, 'Complete', '2026-11-05T21:30:10Z', 'Rest and rehab notes', ['training', 'health']),
	],

	fables: [
		doc('d3000000-0000-0000-0000-000000000001', 'the-kaleido-garden.txt', 6, 'Complete', '2026-11-09T03:20:00Z', 'A short fable', ['fables']),
		doc('d3000000-0000-0000-0000-000000000002', 'seed-words.md', 1, 'Complete', '2026-11-09T03:19:00Z', 'One word grows a world', ['fables']),
	],

};

const demoTexts = {

	'd1000000-0000-0000-0000-000000000001': `KBOS demo knowledge base.

This little KB exists so the desktop is explorable without the real
backend running. Double-click any document to open it in Notes, edit
the text, and save - in demo mode the edit is kept for the session.

The real knowledge bases live behind the kbadm Spring Boot app: each
one binds an LLM endpoint, a vector store and a text splitter, and
documents travel the full lifecycle - extract, split, embed, link,
validate - before they show up in the Files app.`,

	'd1000000-0000-0000-0000-000000000002': `# Handbook

## Chapter 1 - Drives

Knowledge bases are drives. Double-click a drive on the desktop and
the Files app opens with its documents, Finder-style.

## Chapter 2 - Windows

Everything floats. Drag windows by their title bars, minimise them to
the dock, double-click a title bar to maximise, and grab the bottom
right corner to resize.

## Chapter 3 - The Terminal

The Terminal is a chat interface. Anything that is not a command is
sent to the knowledge base's model and streamed back token by token.`,

	'd1000000-0000-0000-0000-000000000003': `Meeting notes, week of November 2.

- The validator says this document is Inconsistent: the chunk links
  drifted from the vector rows. The Files app can repair it by
  re-saving through the document lifecycle.
- KBOS should probably get a Spotlight someday. The launcher
  (Ctrl+Space) is the first step.`,

	'd2000000-0000-0000-0000-000000000001': `# Interval Training Plan

Monday: 6 x 3 min hard / 3 min easy.
Wednesday: tempo ride, 3 x 10 min at sweet spot.
Friday: short sprints, 8 x 30 s / 90 s.

Keep the hard efforts honest and the easy efforts truly easy.`,

	'd2000000-0000-0000-0000-000000000002': `Recovery protocols.

Sleep is the first supplement. Warm down, hydrate, and log how the
legs feel the next morning - the log is the coach.`,

	'd3000000-0000-0000-0000-000000000001': `The Kaleido Garden

Once there was a garden that grew not from seeds but from words.
Speak "aurora" and the sky bent green over the hills. Speak "grid"
and the earth flattened into glowing lines.

The gardener kept no notebook. The garden remembered, one word at a
time, and every visit grew it a little differently.`,

	'd3000000-0000-0000-0000-000000000002': `Seed words.

One word grows a whole world: the wallpaper, the colours, even the
answers the models give. Try changing the wallpaper from the desktop
right-click menu and watch the whole OS re-tune itself.`,

};

export function demoDocumentText(
	id
) {
	return demoTexts[id] ?? '';
}

// The tags of a demo document, mirroring what the full-document
// endpoint returns for the real backend.
export function demoDocumentTags(
	id
) {
	const doc = Object.values(demoDocuments)
		.flat()
		.find((d) => d.id === id);
	return doc?.tags ?? [];
}

// The tag folders for the desktop, mirroring the shape of the real
// /api/kbs/tags endpoint: one row per (kb, tag) pair with the number
// of documents linked to it.
export function demoTagFolders() {
	const rows = [];
	for( const [kb, docs] of Object.entries(demoDocuments) ) {
		const counts = new Map();
		docs.forEach((d) =>
			(d.tags ?? []).forEach((t) =>
				counts.set(t, (counts.get(t) ?? 0) + 1)));
		[...counts.entries()]
			.sort((a, b) => a[0].localeCompare(b[0]))
			.forEach(([tag, n]) =>
				rows.push({ tag, kb, documents: n }));
	}
	return rows;
}

// A derived draft for the demo world, mirroring what the real derive
// endpoint hands back: a title and the derived text, nothing stored.
export function demoDerive(
	conversation,
	kind
) {
	const title = conversation?.preview?.trim()
		|| `chat ${String(conversation?.id ?? '').slice(0, 8)}`;
	const what = kind === 'note' ? 'Working notes' : 'Summary';
	return {
		title: `${what} — ${title}`.slice(0, 80),
		text:
			`# ${what}\n\n`
			+ `*Derived in demo mode from the conversation "${title}".*\n\n`
			+ `- The conversation covered ${conversation?.messageCount ?? 0} messages.\n`
			+ `- The real backend would distill the exchange into ${kind === 'note' ? 'structured working notes' : 'a concise recap'} here.\n`
			+ `- Saving this draft creates a derived document in the knowledge base.`,
		kind: kind === 'note' ? 'note' : 'summary',
	};
}

/**
 * Mimic the chat stream: the same event sequence the real endpoint
 * emits (chat-id, start, text-start, text-deltas, text-end, finish),
 * delivered with small delays so the Terminal animates like the real
 * thing.
 */
export async function demoStreamChat(
	{
		prompt,
		kb,
		onEvent,
	}
) {

	const reply =
		`You asked the **${kb ?? 'demo'}** knowledge base:\n\n` +
		`> ${prompt}\n\n` +
		`In demo mode there is no model behind the glass, so here is a canned answer to keep the stream honest: the real KBOS would pull the most relevant chunks from this KB's vector store, hand them to the model as context, and stream the answer back token by token. Point me at a running kbadm backend and I will do exactly that.\n\n` +
		`Try the commands: help, apps, kbs, open files, clear.`;

	onEvent({
		event: 'chat-id',
		data: crypto.randomUUID(),
	});
	onEvent({ event: 'start', data: '{}' });
	onEvent({ event: 'text-start', data: '{}' });

	for( const piece of reply.match(/\S+\s*|\n/g) ?? [] ) {
		onEvent({ event: 'text-delta', data: JSON.stringify({ delta: piece }) });
		await new Promise((resolve) => setTimeout(resolve, 24));
	}

	onEvent({ event: 'text-end', data: '{}' });
	onEvent({ event: 'finish', data: '{}' });

}
// The manager's demo world: one healthy KB, one that needs repair
// (orphaned chunks) and one missing a lifecycle table, so every
// status the real endpoint reports is explorable offline.
export const demoKbStatuses = [
	{
		name: 'kbzero',
		endpoint: 'demo:llama.cpp',
		vectorstore: 'kbzero',
		textsplitter: 'demo:tokens',
		datasource: 'demo:pgvector',
		schema: 'public',
		table: 'vector_store',
		dimensions: 768,
		embeddingModel: 'demo:nomic-embed-text',
		missing: [],
		chatTables: [
			{ table_schema: 'public', table_name: 'chat_message' },
			{ table_schema: 'public', table_name: 'chat_message_source' },
		],
		documents: 399,
		vectors: 88312,
		links: 88312,
		orphans: 0,
		verdicts: { Complete: 399 },
		status: 'ok',
	},
	{
		name: 'kbone',
		endpoint: 'demo:llama.cpp',
		vectorstore: 'kbone',
		textsplitter: 'demo:tokens',
		datasource: 'demo:pgvector',
		schema: 'kbone',
		table: 'vector_store',
		dimensions: 768,
		embeddingModel: 'demo:nomic-embed-text',
		missing: [],
		chatTables: [],
		documents: 0,
		vectors: 1344,
		links: 0,
		orphans: 1344,
		verdicts: {},
		status: 'needs-repair',
	},
	{
		name: 'kbtwo',
		endpoint: 'demo:ollama',
		vectorstore: 'kbtwo',
		textsplitter: 'demo:sentence',
		datasource: 'demo:pgvector',
		schema: 'kbtwo',
		table: 'vector_store',
		dimensions: 768,
		embeddingModel: 'demo:nomic-embed-text',
		missing: ['document_tag'],
		chatTables: [],
		documents: 0,
		vectors: 0,
		links: 0,
		orphans: 0,
		verdicts: {},
		status: 'missing-tables',
	},
];

export const demoKbmgrOptions = {
	endpoints: [
		{ name: 'demo:llama.cpp', model: 'demo:qwen3', models: null, embeddingModel: 'demo:nomic-embed-text', embeddingModels: null },
		{ name: 'demo:ollama', model: 'demo:llama3', models: null, embeddingModel: 'demo:nomic-embed-text', embeddingModels: null },
	],
	datasources: ['demo:pgvector', 'demo:neo4j'],
	textsplitters: ['demo:tokens', 'demo:sentence'],
};
