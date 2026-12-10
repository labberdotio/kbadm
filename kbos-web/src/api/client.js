//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// API client for the kbadm backend. The Spring app serves KBOS under
// its context path (/llm/kbos/), so every call hangs off /llm; the dev
// server proxies the same paths to a local backend on :8080.

export const API_ROOT = '/llm';

// A hung backend (proxy timeouts, sleeping laptops) must not wedge
// the OS: every call gives up after a few seconds so the caller can
// fall back to the demo world. Calls that run a model (derivation,
// ingestion) pass a longer budget of their own.
const REQUEST_TIMEOUT_MS = 6000;

async function json(
	path,
	init,
	timeoutMs = REQUEST_TIMEOUT_MS
) {

	const timeout = AbortSignal.timeout(timeoutMs);
	const res = await fetch(
		API_ROOT + path,
		init ? { ...init, signal: timeout } : { signal: timeout }
	);

	if( !res.ok ) {
		let detail = res.statusText;
		try {
			const body = await res.json();
			detail = body.message || body.error || detail;
		} catch( e ) {
			// non-JSON error body; keep the status text
		}
		throw new Error(detail);
	}

	if( res.status === 204 ) {
		return null;
	}

	// a void handler answers 200 with an empty body; parsing that as
	// JSON would throw, so treat "no body" as "no result"
	const text = await res.text();
	return text ? JSON.parse( text ) : null;

}

const enc = encodeURIComponent;

export const api = {

	// GET /api/kbs - the configured knowledge bases
	listKbs: () => json('/api/kbs'),

	// GET /api/kbs/tags - every tag across the knowledge bases,
	// each naming its kb and its document count, for the desktop's
	// tag folders
	listTags: () => json('/api/kbs/tags'),

	// GET /api/kbs/{kb}/documents - registered documents, newest first
	listDocuments: (kb) => json(`/api/kbs/${enc(kb)}/documents`),

	// GET /api/kbs/{kb}/documents/{id} - document text + verdict
	getDocument: (kb, id) => json(`/api/kbs/${enc(kb)}/documents/${enc(id)}`),

	// PUT /api/kbs/{kb}/documents/{id} - save edited text through the
	// document lifecycle
	saveDocument: (kb, id, text) => json(
		`/api/kbs/${enc(kb)}/documents/${enc(id)}`,
		{
			method: 'PUT',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ text }),
		}
	),

	// DELETE /api/kbs/{kb}/documents/{id}
	deleteDocument: (kb, id) => json(
		`/api/kbs/${enc(kb)}/documents/${enc(id)}`,
		{ method: 'DELETE' }
	),

	// PUT /api/kbs/{kb}/documents/{id}/tags - replace a document's
	// tag set; an empty list clears its tags
	setDocumentTags: (kb, id, tags) => json(
		`/api/kbs/${enc(kb)}/documents/${enc(id)}/tags`,
		{
			method: 'PUT',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ tags }),
		}
	),

	// POST /api/kbs/{kb}/documents - create a document from text
	// through the document lifecycle; the body carries name, text
	// and optionally description and tags (derived content carries
	// its provenance and its "derived" marker there). Ingesting
	// the text runs the model, so it gets a generous timeout.
	createDocument: (kb, { name, description, text, tags }) => json(
		`/api/kbs/${enc(kb)}/documents`,
		{
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ name, description, text, tags }),
		},
		120000
	),

	// GET /api/chat/conversations?kb= - the stored conversations of
	// a knowledge base, most recent first, for the session switcher
	listChatSessions: (kb) => json(
		`/api/chat/conversations?kb=${enc(kb)}`
	),

	// GET /api/chat/conversations/{id}/messages?kb= - the stored
	// messages of one conversation, in write order
	getChatMessages: (kb, id) => json(
		`/api/chat/conversations/${enc(id)}/messages?kb=${enc(kb)}`
	),

	// GET /api/chat/conversations/{id}/sources?kb= - the document
	// chunks the conversation's answers were grounded in, each
	// naming the assistant message it belongs to
	getChatSources: (kb, id) => json(
		`/api/chat/conversations/${enc(id)}/sources?kb=${enc(kb)}`
	),

	// POST /api/chat/conversations/{id}/derive - derive content
	// from a stored conversation: kind "summary" condenses it into
	// a recap, "note" restructures it into working notes. The
	// result comes back as a draft (title + text) that nothing
	// stores until the user saves it. The model call behind it can
	// run long, hence the generous timeout.
	deriveChat: (kb, id, kind) => json(
		`/api/chat/conversations/${enc(id)}/derive`,
		{
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({ kind, kb }),
		},
		180000
	),

	// GET /api/chat/matches?limit= - the recent conversations whose
	// answers cited documents, with their cited documents, for the
	// desktop's chat-match folders
	listChatMatches: (limit = 6) => json(
		`/api/chat/matches?limit=${limit}`
	),

	// GET /api/kbmgr/status - every configured knowledge base's
	// store health: which lifecycle tables exist, the document,
	// vector and link counts, the verdict breakdown and the overall
	// verdict (ok / needs-repair / missing-tables)
	listKbStatus: () => json('/api/kbmgr/status'),

	// GET /api/kbmgr/options - the endpoints, datasources and
	// textsplitters a new knowledge base can bind
	kbmgrOptions: () => json('/api/kbmgr/options'),

	// POST /api/kbmgr - create a knowledge base: its schema and
	// init schema in PostgreSQL plus the persisted config entries.
	// Building the driver connects and embeds nothing, but the
	// schema work gets a generous timeout.
	createKb: (body) => json(
		'/api/kbmgr',
		{
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify(body),
		},
		30000
	),

	// POST /api/kbmgr/{kb}/upgrade - re-run the idempotent init
	// schema over a knowledge base's store
	upgradeKb: (kb) => json(
		`/api/kbmgr/${enc(kb)}/upgrade`,
		{ method: 'POST' },
		30000
	),

	// POST /api/kbmgr/{kb}/repair - rebuild broken chunk link sets
	// and re-register orphaned chunk groups; walks every document,
	// so it gets a long timeout
	repairKb: (kb) => json(
		`/api/kbmgr/${enc(kb)}/repair`,
		{ method: 'POST' },
		120000
	),

	// POST /import/{kb} - import one uploaded file into a knowledge
	// base through the full document lifecycle (multipart): the
	// server extracts, splits and embeds, so an import gets a long
	// budget. The form fields carry the import metadata: tags
	// (comma-separated, derived from the file's path), modified (the
	// file's mtime in Unix seconds); the content hash is computed
	// server-side. Returns the action taken (ingested, reconciled,
	// skipped) with the validator verdict.
	importDocument: (kb, { file, tags, modified }) => {
		const body = new FormData();
		body.append('file', file);
		if( (tags ?? '').length > 0 ) {
			body.append('tags', tags);
		}
		if( modified != null ) {
			body.append('modified', String(modified));
		}
		return fetch(`${API_ROOT}/import/${enc(kb)}`, {
			method: 'POST',
			body,
			signal: AbortSignal.timeout(600000),
		}).then(async (res) => {
			if( !res.ok ) {
				let detail = res.statusText;
				try {
					const errBody = await res.json();
					detail = errBody.message || errBody.error || detail;
				} catch( e ) {
					// non-JSON error body; keep the status text
				}
				throw new Error(detail);
			}
			return res.json();
		});
	},

	// POST /scan/{kb} - scan image(s) into a knowledge base: the
	// server's vision model transcribes each image and saves the
	// transcription(s) through the full document lifecycle. One
	// image becomes one document; several images posted together
	// (a PDF's rendered pages, in order) are stitched into a single
	// document. The model call runs per image and a dense page can
	// take minutes, so the budget is generous per part.
	scanDocument: (kb, { file, files, name }) => {
		const parts = files ?? [ file ];
		const body = new FormData();
		for( const part of parts ) {
			body.append('file', part, part.name);
		}
		if( (name ?? '').length > 0 ) {
			body.append('name', name);
		}
		return fetch(`${API_ROOT}/scan/${enc(kb)}`, {
			method: 'POST',
			body,
			signal: AbortSignal.timeout(
				Math.max(600000, parts.length * 300000)
			),
		}).then(async (res) => {
			if( !res.ok ) {
				let detail = res.statusText;
				try {
					const errBody = await res.json();
					detail = errBody.message || errBody.error || detail;
				} catch( e ) {
					// non-JSON error body; keep the status text
				}
				throw new Error(detail);
			}
			return res.json();
		});
	},

};

/**
 * Pull the text delta out of a chat event payload: the server sends a
 * ChatTypeResponse JSON ({delta, content, ...}); be lenient about raw
 * strings and the chat-id event's plain UUID.
 */
export function eventText(
	data
) {

	try {
		const parsed = JSON.parse(data);
		if( typeof parsed === 'object' && parsed !== null ) {
			return parsed.delta ?? parsed.content ?? '';
		}
		return String(parsed);
	} catch( e ) {
		return data;
	}

}

/**
 * POST the streaming chat endpoint and invoke onEvent({event, data})
 * for every SSE frame. The stream ends when the server closes it;
 * abort via the signal to cancel a generation.
 */
export async function streamChat(
	{
		prompt,
		kb,
		chatId,
		signal,
		onEvent,
	}
) {

	// A connect timeout for the request itself, dropped once the
	// response headers arrive so long generations are never cut off.
	const connect = new AbortController();
	const connectTimer = setTimeout(
		() => connect.abort(new Error('chat connect timeout')),
		8000
	);

	let res;
	try {
		res = await fetch(
			`${API_ROOT}/api/chat/stream`,
			{
				method: 'POST',
				headers: {
					'Content-Type': 'application/json',
					Accept: 'text/event-stream',
				},
				body: JSON.stringify({ prompt, kb, chatId }),
				signal: signal
					? AbortSignal.any([connect.signal, signal])
					: connect.signal,
			}
		);
	} finally {
		clearTimeout(connectTimer);
	}

	if( !res.ok ) {
		throw new Error(`chat request failed: ${res.status} ${res.statusText}`);
	}

	const reader = res.body.getReader();
	const decoder = new TextDecoder();
	let buffer = '';

	for(;;) {

		const { done, value } = await reader.read();
		if( done ) {
			break;
		}

		buffer += decoder.decode(value, { stream: true });

		let index;
		while( (index = buffer.indexOf('\n\n')) >= 0 ) {

			const frame = buffer.slice(0, index);
			buffer = buffer.slice(index + 2);

			let event = 'message';
			const data = [];
			for( const line of frame.split('\n') ) {
				if( line.startsWith('event:') ) {
					event = line.slice(6).trim();
				} else if( line.startsWith('data:') ) {
					data.push(line.slice(5).trim());
				}
			}

			if( data.length > 0 ) {
				onEvent({ event, data: data.join('\n') });
			}

		}

	}

}