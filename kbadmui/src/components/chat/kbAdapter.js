/*
 * Knowledge-base chat adapter for the kbadm service.
 *
 * Implements the @mui/x-chat ChatAdapter contract against kbadm's
 * streaming chat endpoint (pgvector RAG, LLM served
 * OpenAI-compatible by llama.cpp / ollama). Adapted from the
 * esgdashboard adapter with two additions for the admin UI:
 *
 *   - per-KB targeting: every request carries the kb the user
 *     selected, so the stream answers from that knowledge base's
 *     vector store (ChatRequest.kb). The kb is read through a getter
 *     at send time, so switching KB needs no adapter rebuild.
 *   - chat resumption: the backend's first SSE frame is a `chat-id`
 *     event whose content holds the chat UUID. The adapter remembers
 *     it per kb and sends it back as `chatId`, so the server-side chat
 *     memory keeps the conversation across sends. Switching kb starts
 *     a fresh chat (memories live per knowledge base).
 *
 * Backend contract (kbadm, POST is the only verb):
 *
 *   POST <base>/api/chat/stream
 *     JSON body: { prompt, attachments?, saveToKb?, kb?, chatId? }
 *     <base> is the kbadm app root including its /llm context path,
 *     e.g. http://localhost:8080/llm. attachments is an optional array
 *     of { name, mimeType, data } with base64 image payloads.
 *   Response: HTTP 200 text/event-stream (SSE). Each frame carries an
 *   event name plus a JSON data object { id, messageId, type, content }:
 *
 *     chat-id         first event; content is the chat UUID to resume
 *     start           opens the assistant message (content empty)
 *     text-start      opens the text part; its content repeats the
 *                     first text-delta, so it is ignored here
 *     text-delta*     one frame per token; content holds the token
 *     text-end        closes the text part
 *     reasoning-start/delta/end   chain-of-thought for reasoning models
 *     finish          terminal event
 *
 * data.messageId is kbadm's part id ('text-1' / 'reasoning-1') and is
 * reused as the x-chat part id; the assistant message id is generated
 * per request. Unknown events are ignored.
 */

let replyCounter = 0;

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
			// event carries no text itself (the text follows in
			// text-start/text-delta frames)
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
			if (chunk.type === 'finish') state.finished = true;
			controller.enqueue(chunk);
		});
	};

	return new ReadableStream({
		async pull(controller) {
			const { done, value } = await reader.read();
			if (done) {
				buffer += decoder.decode(); // flush decoder tail
				enqueueFrame(buffer, controller);
				if (!state.finished) {
					state.finished = true;
					controller.enqueue({ type: 'finish', messageId: replyId, finishReason: 'stop' });
				}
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
 */
export function createKbAdapter({ baseUrl, getKb, getChatId, setChatId }) {
	const base = baseUrl.replace(/\/+$/, '');
	// one AbortController per in-flight request so stop() can cancel them all
	const controllers = new Set();

	async function send({ message, runtimeSignal }) {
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
			const body = { prompt: messageText(message) };
			if (kb) body.kb = kb;
			if (chatId) body.chatId = chatId;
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
					`Knowledge-base request failed: HTTP ${response.status}${detail ? ` \u2014 ${detail.slice(0, 200)}` : ''}`
				);
			}
			return createChunkStream(
				response.body,
				`kbadm-reply-${++replyCounter}`,
				{
					textOpen: false,
					finished: false,
					onChatId: (uuid) => {
						if (kb && typeof setChatId === 'function') setChatId(kb, uuid);
					}
				}
			);
		} finally {
			controllers.delete(controller);
			if (runtimeSignal) runtimeSignal.removeEventListener('abort', abort);
		}
	}

	return {
		async sendMessage({ message, signal }) {
			if (!messageText(message)) {
				throw new Error('Type a question for the knowledge base.');
			}
			return send({ message, runtimeSignal: signal });
		},
		stop() {
			controllers.forEach((controller) => controller.abort());
		}
	};
}