//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// The @mui/x-chat adapter for the Agent app. Implements the ChatBox
// adapter contract against kbadm's streaming chat endpoint, mapping
// its SSE frames to x-chat chunks; the reasoning frames become a
// collapsible reasoning part, so a reasoning model's chain of thought
// shows as an expandable block instead of streaming into the answer,
// and the sources frames become source-document parts, so the
// retrieval's citations ride in the answer's message itself.
//
// Backend contract (POST is the only verb):
//
//   POST /llm/api/chat/stream
//     JSON body: { prompt, kb?, chatId?, attachments? }
//     Response: SSE frames, each with an event name and a JSON data
//     object { id, messageId, type, content }:
//
//       chat-id         first event; content is the chat UUID to resume
//       start           opens the assistant message (no text itself)
//       text-start      opens the text part; its content repeats the
//                       first text-delta, so it is ignored here
//       text-delta*     one frame per token; content holds the token
//       sources         the document chunks the answer was grounded
//                       in; content is a JSON array of citations,
//                       mapped to one source-document part each
//       text-end        closes the text part
//       reasoning-start/delta/end   chain of thought for reasoning models
//       finish          terminal event
//
// The chat id is remembered per knowledge base so later sends resume
// the same server-side chat memory; switching kb starts a fresh chat.
// Adapted from the kbadmui admin UI's adapter.

import * as pdfjs from 'pdfjs-dist';
import pdfWorker from 'pdfjs-dist/build/pdf.worker.min.mjs?url';

pdfjs.GlobalWorkerOptions.workerSrc = pdfWorker;

let replyCounter = 0;

// ---- attachments ------------------------------------------------------
//
// Attachments are read for the conversation only: images upload as
// base64 and the vision model reads them directly (the backend skips
// the retrieval advisors when a prompt carries media). PDFs are
// rendered page by page to JPEG here in the browser - the backend
// only forwards images - and ride the same image path. Nothing is
// persisted to a knowledge base; keeping a document is the Scan
// app's job (POST /api/scan), which transcribes and saves it through
// the full document lifecycle.

const MAX_IMAGE_BYTES = 10 * 1024 * 1024; // matches the picker's maxFileSize
const IMAGE_MIME_TYPES = [
	'image/png',
	'image/jpeg',
	'image/gif',
	'image/webp'
];
const MAX_PDF_PAGES = 10;
const PDF_RENDER_SCALE = 2; // ~144 DPI, sharp enough for small print
const PDF_MAX_RENDER_DIMENSION = 2200; // px, keeps pages within model budgets
const PDF_JPEG_QUALITY = 0.9;

function isSupportedImage(
	file
) {
	return (
		file &&
		IMAGE_MIME_TYPES.includes( file.type ) &&
		file.size > 0 &&
		file.size <= MAX_IMAGE_BYTES
	);
}

function isPdf(
	file
) {
	return (
		!!file &&
		( file.type === 'application/pdf' || /\.pdf$/i.test( file.name || '' ) ) &&
		file.size > 0 &&
		file.size <= MAX_IMAGE_BYTES
	);
}

/* Read a File into a base64 string (without the data: URL prefix). */
function fileToBase64(
	file
) {
	return new Promise( ( resolve, reject ) => {
		const reader = new FileReader();
		reader.onload = () => {
			const dataUrl = String( reader.result || '' );
			const comma = dataUrl.indexOf( ',' );
			resolve( comma === -1 ? dataUrl : dataUrl.slice( comma + 1 ) );
		};
		reader.onerror = () => reject( reader.error || new Error( 'read failed' ) );
		reader.readAsDataURL( file );
	} );
}

/*
 * Render a PDF into per-page JPEG files. Pages beyond MAX_PDF_PAGES
 * are dropped; the render scale is clamped so oversized pages stay
 * within the dimension cap. PDF pages have no background colour, so
 * the canvas is painted white to encode as a readable JPEG.
 */
async function renderPdfPages(
	file
) {
	const data = new Uint8Array( await file.arrayBuffer() );
	const task = pdfjs.getDocument( { data } );
	const doc = await task.promise;
	const pages = [];
	try {
		const count = Math.min( doc.numPages, MAX_PDF_PAGES );
		for( let pageNumber = 1; pageNumber <= count; pageNumber++ ) {
			const page = await doc.getPage( pageNumber );
			let viewport = page.getViewport( { scale: PDF_RENDER_SCALE } );
			const overflow =
				Math.max( viewport.width, viewport.height ) /
				PDF_MAX_RENDER_DIMENSION;
			if( overflow > 1 ) {
				viewport = page.getViewport( {
					scale: PDF_RENDER_SCALE / overflow
				} );
			}
			const canvas = document.createElement( 'canvas' );
			canvas.width = Math.ceil( viewport.width );
			canvas.height = Math.ceil( viewport.height );
			const ctx = canvas.getContext( '2d' );
			ctx.fillStyle = 'white';
			ctx.fillRect( 0, 0, canvas.width, canvas.height );
			await page.render( {
				canvasContext: ctx,
				viewport
			} ).promise;
			const blob = await new Promise( ( res, rej ) =>
				canvas.toBlob(
					( b ) => ( b ? res( b ) : rej( new Error( 'page render failed' ) ) ),
					'image/jpeg',
					PDF_JPEG_QUALITY
				)
			);
			const stem = ( file.name || 'document.pdf' ).replace( /\.pdf$/i, '' );
			pages.push(
				new File( [ blob ], `${stem} p${pageNumber}.jpg`, {
					type: 'image/jpeg'
				} )
			);
		}
	} finally {
		await task.destroy();
	}
	return pages;
}

/*
 * Split x-chat attachments into image payloads to upload ({ name,
 * mimeType, data }) and plain file names to note in the prompt text.
 * PDFs contribute their rendered pages; read or render failures drop
 * the file to name-only so a send never breaks.
 */
async function splitAttachments(
	attachments
) {
	const images = [];
	const names = [];
	for( const attachment of attachments || [] ) {
		const file = attachment.file;
		if( isSupportedImage( file ) ) {
			try {
				images.push( {
					name: file.name,
					mimeType: file.type,
					data: await fileToBase64( file )
				} );
				continue;
			} catch {
				// fall through: note the name instead
			}
		} else if( isPdf( file ) ) {
			try {
				const pages = await renderPdfPages( file );
				for( const page of pages ) {
					images.push( {
						name: page.name,
						mimeType: page.type,
						data: await fileToBase64( page )
					} );
				}
				if( pages.length > 0 ) continue;
			} catch( e ) {
				console.warn( 'agentAdapter: PDF render failed, noting name only:', e );
				// fall through: note the name instead
			}
		}
		if( file?.name ) names.push( file.name );
	}
	return { images, names };
}

/* The prompt = typed text plus a note about files that were not uploaded. */
function buildPrompt(
	message,
	names
) {
	const text = messageText( message );
	const files = ( names || [] ).filter( Boolean );
	if( files.length === 0 ) return text;
	const note = `[attached: ${files.join( ', ' )}]`;
	return text ? `${text}\n${note}` : note;
}

function messageText(message) {
	return (message.parts || [])
		.filter((part) => part.type === 'text')
		.map((part) => part.text)
		.join('\n')
		.trim();
}

/* Parse one SSE frame (the lines between blank-line separators). */
function parseSseFrame(frame, replyId, state) {
	let event = 'message';
	const dataLines = [];
	frame.split(/\r?\n/).forEach((line) => {
		if (line.startsWith(':')) return; // SSE comment / heartbeat
		const colon = line.indexOf(':');
		const field = colon === -1 ? line : line.slice(0, colon);
		// a single optional space after the colon is part of the framing
		let value = colon === -1 ? '' : line.slice(colon + 1);
		if (value.startsWith(' ')) value = value.slice(1);
		if (field === 'event') event = value;
		else if (field === 'data') dataLines.push(value);
	});
	if (dataLines.length === 0) return [];

	let data = {};
	try {
		data = JSON.parse(dataLines.join('\n'));
	} catch {
		return []; // malformed data, skip
	}

	const content = data.content;

	switch (event) {
		case 'chat-id':
			// first frame: remember the chat UUID so later sends resume
			// this conversation (per kb, tracked by the caller)
			if (content && state.onChatId) state.onChatId(content);
			return [];
		case 'start':
			// x-chat opens every reply with a start chunk; kbadm's start
			// event carries no text itself
			state.textOpen = false;
			return [{ type: 'start', messageId: replyId }];
		case 'text-start':
			// kbadm fills content on text-start with the first token,
			// which the following text-delta repeats; ignoring it here
			// keeps the token from rendering twice
			state.textOpen = true;
			return [{ type: 'text-start', id: data.messageId || 'text-1' }];
		case 'text-delta':
			if (!content) return []; // empty delta would open nothing anyway
			if (!state.textOpen) {
				// resilience: a delta without a preceding start still renders
				state.textOpen = true;
				return [
					{ type: 'text-start', id: data.messageId || 'text-1' },
					{ type: 'text-delta', id: data.messageId || 'text-1', delta: content }
				];
			}
			return [{ type: 'text-delta', id: data.messageId || 'text-1', delta: content }];
		case 'text-end':
			state.textOpen = false;
			return [{ type: 'text-end', id: data.messageId || 'text-1' }];
		case 'reasoning-start':
			return [{ type: 'reasoning-start', id: data.messageId || 'reasoning-1' }];
		case 'reasoning-delta':
			return [{ type: 'reasoning-delta', id: data.messageId || 'reasoning-1', delta: content || '' }];
		case 'reasoning-end':
			return [{ type: 'reasoning-end', id: data.messageId || 'reasoning-1' }];
		case 'sources':
			// the document chunks the answer was grounded in become
			// source-document parts of the reply, drawn as the
			// citation chips under the answer (see Citations.jsx);
			// content is a JSON array of citation records
			if (!content) return [];
			try {
				const sources = JSON.parse(content);
				if (!Array.isArray(sources)) return [];
				return sources
					.filter((s) => s && (s.documentId || s.documentName))
					.map((s) => ({
						type: 'source-document',
						sourceId: s.documentId || s.documentName,
						title: s.documentName || 'source',
						text: s.excerpt ?? ''
					}));
			} catch {
				return []; // malformed citation payload, skip
			}
		case 'finish':
			return [{ type: 'finish', messageId: replyId, finishReason: 'stop' }];
		default:
			return []; // unknown event type, ignore
	}
}

/*
 * Wrap the SSE response body in a ReadableStream of x-chat chunks.
 * The stream always terminates with a finish chunk, also when the
 * connection drops early, so the UI never sticks in a streaming state.
 */
function createChunkStream(body, replyId, state) {
	const reader = body.getReader();
	const decoder = new TextDecoder();
	let buffer = '';

	const enqueueFrame = (frame, controller) => {
		if (!frame.trim() || state.finished) return;
		parseSseFrame(frame, replyId, state).forEach((chunk) => {
			if (chunk.type === 'finish' && !state.finished) {
				state.finished = true;
				if (typeof state.onFinish === 'function') state.onFinish();
			}
			controller.enqueue(chunk);
		});
	};

	// Emit the terminal finish chunk once, however the stream ended,
	// and let the caller know the exchange is over (it stores the
	// conversation then, so lists of conversations can refresh).
	const finish = (controller) => {
		if (state.finished) return;
		state.finished = true;
		controller.enqueue({ type: 'finish', messageId: replyId, finishReason: 'stop' });
		if (typeof state.onFinish === 'function') state.onFinish();
	};

	return new ReadableStream({
		async pull(controller) {
			const { done, value } = await reader.read();
			if (done) {
				buffer += decoder.decode(); // flush decoder tail
				enqueueFrame(buffer, controller);
				finish(controller);
				controller.close();
				return;
			}
			buffer += decoder.decode(value, { stream: true });
			// SSE frames are separated by a blank line; keep the tail
			const frames = buffer.split(/\r?\n\r?\n/);
			buffer = frames.pop();
			frames.forEach((frame) => enqueueFrame(frame, controller));
		},
		cancel(reason) {
			reader.cancel(reason);
		}
	});
}

/**
 * Build the kbadm chat adapter.
 *
 * @param options.baseUrl the kbadm app root incl. /llm context path
 * @param options.getKb () => kb name to answer from, read per send
 * @param options.getChatId (kb) => chat UUID to resume for that kb, or null
 * @param options.setChatId (kb, uuid) remembers a resumed chat's UUID
 * @param options.onFinish () => void, called when a reply's stream
 * ends, however it ended
 */
export function createKbAdapter({ baseUrl, getKb, getChatId, setChatId, onFinish }) {
	const base = baseUrl.replace(/\/+$/, '');
	// one AbortController per in-flight request so stop() can cancel them all
	const controllers = new Set();

	async function send({ message, attachments, runtimeSignal }) {
		const controller = new AbortController();
		controllers.add(controller);
		const abort = () => controller.abort();
		if (runtimeSignal) {
			if (runtimeSignal.aborted) controller.abort();
			else runtimeSignal.addEventListener('abort', abort, { once: true });
		}

		const kb = typeof getKb === 'function' ? getKb() : null;
		const chatId = typeof getChatId === 'function' && kb ? getChatId(kb) : null;

		try {
			// images and rendered PDF pages upload as attachments;
			// unsupported files are only noted by name in the prompt
			const { images, names } = await splitAttachments(attachments);
			const body = { prompt: buildPrompt(message, names) };
			if (kb) body.kb = kb;
			if (chatId) body.chatId = chatId;
			if (images.length > 0) body.attachments = images;
			const response = await fetch(`${base}/api/chat/stream`, {
				method: 'POST',
				headers: {
					'content-type': 'application/json',
					accept: 'text/event-stream'
				},
				body: JSON.stringify(body),
				signal: controller.signal
			});
			if (!response.ok || !response.body) {
				const detail = await response.text().catch(() => '');
				throw new Error(
					`Knowledge-base request failed: HTTP ${response.status}${detail ? ` — ${detail.slice(0, 200)}` : ''}`
				);
			}
			return createChunkStream(
				response.body,
				`kbos-reply-${++replyCounter}`,
				{
					textOpen: false,
					finished: false,
					onChatId: (uuid) => {
						if (kb && typeof setChatId === 'function') setChatId(kb, uuid);
					},
					onFinish: typeof onFinish === 'function' ? onFinish : null
				}
			);
		} finally {
			controllers.delete(controller);
			if (runtimeSignal) runtimeSignal.removeEventListener('abort', abort);
		}
	}

	return {
		async sendMessage({ message, attachments, signal }) {
			// a message needs typed text or at least one readable
			// file (image or PDF); anything else leaves the backend
			// with nothing to answer
			const hasFile = (attachments || []).some(
				(a) => isSupportedImage(a.file) || isPdf(a.file)
			);
			if (!messageText(message) && !hasFile) {
				throw new Error('Type a question or attach an image/PDF for the Agent.');
			}
			return send({ message, attachments, runtimeSignal: signal });
		},
		stop() {
			controllers.forEach((controller) => controller.abort());
		}
	};
}

/**
 * The demo-mode adapter: streams a canned answer through the same
 * chunk shapes the real adapter emits, so the Agent UI is explorable
 * without a backend. Mirrors demoStreamChat's cadence.
 */
export function createDemoAdapter({ getKb }) {

	const REPLY =
		`You asked the **{{kb}}** knowledge base.\n\n` +
		`In demo mode there is no model behind the glass, so here is a canned answer to keep the stream honest: the real KBOS would pull the most relevant chunks from this KB's vector store, hand them to the model as context, and stream the answer back token by token. Point me at a running kbadm backend and I will do exactly that.`;

	async function send({ message }) {
		const replyId = `kbos-demo-${++replyCounter}`;
		const kb = typeof getKb === 'function' ? getKb() : 'demo';
		const text = REPLY.replace('{{kb}}', kb ?? 'demo');
		const pieces = [
			...text.match(/\S+\s*|\n/g) ?? []
		];
		return new ReadableStream({
			async start(controller) {
				controller.enqueue({ type: 'start', messageId: replyId });
				controller.enqueue({ type: 'reasoning-start', id: 'reasoning-1' });
				const thought = 'The user asks a question; in demo mode there is no retrieval, so answer with the canned demo text.';
				for (const ch of thought.match(/.{1,12}/gs) ?? []) {
					controller.enqueue({ type: 'reasoning-delta', id: 'reasoning-1', delta: ch });
					await new Promise((resolve) => setTimeout(resolve, 10));
				}
				controller.enqueue({ type: 'reasoning-end', id: 'reasoning-1' });
				controller.enqueue({ type: 'text-start', id: 'text-1' });
				for (const piece of pieces) {
					controller.enqueue({ type: 'text-delta', id: 'text-1', delta: piece });
					await new Promise((resolve) => setTimeout(resolve, 24));
				}
				controller.enqueue({ type: 'text-end', id: 'text-1' });
				// demo citations, so the chip row under the answer is
				// explorable without a backend too
				controller.enqueue({
					type: 'source-document',
					sourceId: 'demo-overview',
					title: `${kb} overview.pdf`,
					text: 'A demo citation part: the real KBOS records every chunk the retrieval matched and carries them in the answer as source-document parts.'
				});
				controller.enqueue({
					type: 'source-document',
					sourceId: 'demo-notes',
					title: 'demo notes.txt',
					text: 'A second demo source, so the chip row shows its show-all action.'
				});
				controller.enqueue({ type: 'finish', messageId: replyId, finishReason: 'stop' });
				controller.close();
			}
		});
	}

	return {
		async sendMessage({ message }) {
			if (!messageText(message)) {
				throw new Error('Type a question for the Agent.');
			}
			return send({ message });
		},
		stop() {
			// nothing in flight to cancel
		}
	};
}