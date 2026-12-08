//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useRef, useState } from 'react';
import { useOS } from '../store/os';
import { api, streamChat, eventText } from '../api/client';
import { demoStreamChat } from '../api/demo';
import { APPS, APP_ORDER } from './registry';
import TitlebarPortal from '../components/TitlebarPortal';
import ChatSessionPicker from '../components/ChatSessionPicker';
import Citations from '../components/Citations';
import { sessionName } from '../utils/session';

const BANNER = [
	'KBOS Terminal — a chat interface to your knowledge bases.',
	'Type a question and it goes to the model; type help for commands.',
	'',
].join('\n');

const HELP = [
	'commands:',
	'  help             this list',
	'  apps             list applications',
	'  open <app>       launch an app (files, notes, terminal, settings, guide)',
	'  kbs              list knowledge bases',
	'  use <kb>         send questions to <kb>',
	'  clear            clear the screen',
	'  date             the current date and time',
	'  echo <text>      print text',
	'  exit             close the terminal',
	'',
	'anything else is sent to the chat endpoint and streamed back.',
].join('\n');

/**
 * Very small inline markdown for chat replies: **bold**, `code` and
 * > blockquotes. Deliberately tiny - the terminal is a terminal.
 */
function renderRich(
	text
) {
	const lines = text.split('\n');
	return lines.map((line, i) => {
		if( line.startsWith('> ') ) {
			return (
				<div key={i} className="term-quote">
					{renderInline(line.slice(2))}
				</div>
			);
		}
		return (
			<div key={i} className="term-line">
				{renderInline(line)}
			</div>
		);
	});
}

function renderInline(
	line
) {
	const parts = [];
	const regex = /(\*\*[^*]+\*\*|`[^`]+`)/g;
	let last = 0;
	let match;
	let key = 0;
	while( (match = regex.exec(line)) !== null ) {
		if( match.index > last ) {
			parts.push(line.slice(last, match.index));
		}
		const token = match[0];
		if( token.startsWith('**') ) {
			parts.push(<strong key={key++}>{token.slice(2, -2)}</strong>);
		} else {
			parts.push(<code key={key++}>{token.slice(1, -1)}</code>);
		}
		last = match.index + token.length;
	}
	if( last < line.length ) {
		parts.push(line.slice(last));
	}
	return parts;
}

/**
 * Terminal: the chat. Everything that is not a local command is a
 * prompt to /api/chat/stream; the answer streams in token by token,
 * with reasoning shown dimmed above the answer when the model emits
 * it. The chat id is kept so the conversation resumes with its
 * stored history.
 */
export default function TerminalApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const openWindow = useOS((s) => s.openWindow);
	const closeWindow = useOS((s) => s.closeWindow);

	const [lines, setLines] = useState([
		{ kind: 'output', text: BANNER },
	]);
	const [input, setInput] = useState('');
	const [busy, setBusy] = useState(false);
	// ||, not ??: an unset defaultKb is an empty string, which ??
	// would happily keep, leaving the terminal without a knowledge
	// base.
	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);
	// The chat UUIDs live in the OS store, persisted in localStorage
	// and keyed per knowledge base, so reopening the terminal - or
	// switching back to a kb after `use` - resumes the same chat.
	// The window's current chat is local state seeded from the
	// store: two windows open on the same kb keep their own
	// sessions instead of following each other's dropdown.
	const setStoredChatId = useOS((s) => s.setChatId);
	const clearStoredChatId = useOS((s) => s.clearChatId);
	const patchWindow = useOS((s) => s.patchWindow);
	const [chatId, setChatId] = useState(
		() => useOS.getState().chatIds[kb] || null
	);

	// Bumped when an exchange finishes, so the session dropdown's
	// list picks up the conversation that just got stored.
	const [sessionTick, setSessionTick] = useState(0);

	// The window title is the session's: the continued conversation's
	// first question, the way a Messages thread reads. A new chat
	// (no id yet) or an unknown preview leaves the title empty and
	// the title bar falls back to the app's name.
	useEffect(() => {
		let live = true;
		if( demo || !chatId ) {
			patchWindow(win.id, { title: '' });
			return;
		}
		api.listChatSessions(kb)
			.then((list) => {
				if( !live ) return;
				const s = (list ?? []).find((x) => x.id === chatId);
				patchWindow(win.id, { title: sessionName(s) });
			})
			.catch(() => {
				// the title is a convenience; a failed fetch just
				// leaves it as it is
			});
		return () => {
			live = false;
		};
		// sessionTick refreshes the title once the conversation the
		// window just continued is stored
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [demo, kb, chatId, sessionTick, win.id, patchWindow]);

	const abortRef = useRef(null);
	const scrollRef = useRef(null);
	const inputRef = useRef(null);

	useEffect(() => {
		scrollRef.current?.scrollTo({ top: scrollRef.current.scrollHeight });
	}, [lines]);

	useEffect(() => {
		inputRef.current?.focus();
		return () => abortRef.current?.abort();
	}, []);

	// Reopen (or `use` back to) a kb: show its continued chat's
	// stored transcript, if any. A failed restore is quiet here -
	// the banner stays - while picking from the dropdown reports.
	useEffect(() => {
		const id = useOS.getState().chatIds[kb] || null;
		setChatId(id);
		if( id && !demo ) restoreSession(kb, id, true);
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [kb]);

	/**
	 * Replace the transcript with a stored conversation's messages.
	 *
	 * @param kbName the knowledge base the conversation belongs to
	 * @param id the conversation UUID
	 * @param quiet leave the banner and stay silent when the fetch
	 * fails (used for the automatic restore on open)
	 */
	const restoreSession = async (kbName, id, quiet = false) => {
		try {
			const messages = await api.getChatMessages(kbName, id);
			// the citations, grouped by the assistant message they
			// belong to, so each restored answer gets its sources
			let sourcesByMessage = new Map();
			try {
				const sources = await api.getChatSources(kbName, id);
				sourcesByMessage = new Map();
				for( const s of sources ?? [] ) {
					if( !s.messageId ) continue;
					if( !sourcesByMessage.has(s.messageId) ) {
						sourcesByMessage.set(s.messageId, []);
					}
					sourcesByMessage.get(s.messageId).push(s);
				}
			} catch {
				// citations are a breadcrumb; a failed fetch just
				// restores the conversation without them
			}
			const restored = [{ kind: 'output', text: BANNER }];
			messages.forEach((m) => {
				if( m.reasoning ) {
					restored.push({ kind: 'reasoning', text: m.reasoning });
				}
				if( m.role === 'user' ) {
					restored.push({ kind: 'user', text: m.content ?? '' });
				} else if( m.role === 'assistant' ) {
					restored.push({ kind: 'answer', text: m.content ?? '' });
					const cited = sourcesByMessage.get(m.id);
					if( cited?.length ) {
						restored.push({ kind: 'sources', sources: cited });
					}
				}
			});
			setLines(restored);
		} catch( e ) {
			if( !quiet ) {
				append({ kind: 'error', text: `could not load the conversation: ${e.message}` });
			}
		}
	};

	/**
	 * The dropdown picked a session: remember its id (or forget the
	 * chat for a new one) and swap the transcript to that
	 * conversation.
	 */
	const pickSession = (id) => {
		if( id ) {
			setChatId(id);
			setStoredChatId(kb, id);
			restoreSession(kb, id);
		} else {
			setChatId(null);
			clearStoredChatId(kb);
			setLines([{ kind: 'output', text: BANNER }]);
			append({ kind: 'output', text: 'new chat - the next question starts a new conversation' });
		}
	};

	const append = (line) => setLines((l) => [...l, line]);

	const runCommand = (raw) => {
		const [cmd, ...args] = raw.trim().split(/\s+/);
		const arg = args.join(' ');

		switch( cmd.toLowerCase() ) {
			case 'help':
				append({ kind: 'output', text: HELP });
				return true;
			case 'apps':
				append({
					kind: 'output',
					text: APP_ORDER.map((id) => `  ${id.padEnd(10)} ${APPS[id].label}`).join('\n'),
				});
				return true;
			case 'open':
				if( APPS[arg] ) {
					openWindow(arg);
					append({ kind: 'output', text: `opening ${arg}…` });
				} else {
					append({ kind: 'error', text: `open: unknown app '${arg}'` });
				}
				return true;
			case 'kbs':
				append({
					kind: 'output',
					text: kbs.length
						? kbs.map((k) => `  ${k.name}${k.vectorstore ? `  (${k.vectorstore})` : ''}`).join('\n')
						: '  (no knowledge bases configured)',
				});
				return true;
			case 'use':
				if( kbs.some((k) => k.name === arg) ) {
					setKb(arg);
					append({ kind: 'output', text: `questions now go to ${arg}` });
				} else {
					append({ kind: 'error', text: `use: unknown knowledge base '${arg}'` });
				}
				return true;
			case 'clear':
				setLines([]);
				return true;
			case 'date':
				append({ kind: 'output', text: new Date().toString() });
				return true;
			case 'echo':
				append({ kind: 'output', text: arg });
				return true;
			case 'exit':
				closeWindow(win.id);
				return true;
			default:
				return false;
		}
	};

	const ask = async (prompt) => {

		setBusy(true);
		abortRef.current = new AbortController();

		append({ kind: 'user', text: prompt });

		const onEvent = ({ event, data }) => {
			switch( event ) {
				case 'chat-id': {
					// the frame is a ChatTypeResponse JSON whose
					// content is the chat UUID, not the bare UUID
					const uuid = eventText(data);
					setChatId(uuid);
					setStoredChatId(kb, uuid);
					break;
				}
				case 'start':
					break;
				case 'reasoning-start':
					append({ kind: 'reasoning', text: '', streaming: true });
					break;
				case 'reasoning-delta': {
					const text = eventText(data);
					setLines((l) => {
						const next = [...l];
						for( let i = next.length - 1; i >= 0; i-- ) {
							if( next[i].kind === 'reasoning' && next[i].streaming ) {
								next[i] = { ...next[i], text: next[i].text + text };
								break;
							}
						}
						return next;
					});
					break;
				}
				case 'reasoning-end':
					setLines((l) => l.map((line) =>
						line.kind === 'reasoning' && line.streaming
							? { ...line, streaming: false }
							: line
					));
					break;
				case 'text-start':
					append({ kind: 'answer', text: '', streaming: true });
					break;
				case 'text-delta': {
					const text = eventText(data);
					setLines((l) => {
						const next = [...l];
						for( let i = next.length - 1; i >= 0; i-- ) {
							if( next[i].kind === 'answer' && next[i].streaming ) {
								next[i] = { ...next[i], text: next[i].text + text };
								break;
							}
						}
						return next;
					});
					break;
				}
				case 'sources': {
					// the answer's citations arrive just before the
					// stream ends; show them under it
					const raw = eventText(data);
					try {
						const sources = JSON.parse(raw);
						if( Array.isArray(sources) && sources.length > 0 ) {
							append({ kind: 'sources', sources });
						}
					} catch {
						// malformed citation payload, skip
					}
					break;
				}
				case 'text-end':
				case 'finish':
					setLines((l) => l.map((line) =>
						line.streaming ? { ...line, streaming: false } : line
					));
					break;
				default:
					break;
			}
		};

		try {
			if( demo ) {
				await demoStreamChat({ prompt, kb, onEvent });
			} else {
				await streamChat({
					prompt,
					kb: kb || undefined,
					chatId,
					signal: abortRef.current.signal,
					onEvent,
				});
			}
		} catch( e ) {
			if( e.name !== 'AbortError' ) {
				append({ kind: 'error', text: `chat error: ${e.message}` });
			}
		} finally {
			setBusy(false);
			setLines((l) => l.map((line) =>
				line.streaming ? { ...line, streaming: false } : line
			));
			setSessionTick((t) => t + 1);
			inputRef.current?.focus();
		}

	};

	const submit = () => {
		const raw = input.trim();
		if( !raw || busy ) {
			return;
		}
		setInput('');
		if( !runCommand(raw) ) {
			ask(raw);
		}
	};

	const stop = () => {
		abortRef.current?.abort();
	};

	// The KB chooser rides in the window's title bar; the title bar
	// is draggable, so the control swallows pointer and double-click.
	const swallow = (e) => e.stopPropagation();

	return (
		<div className="app terminal" onClick={() => inputRef.current?.focus()}>
			<TitlebarPortal winId={win.id}>
				<div className="titlebar-controls" onPointerDown={swallow} onDoubleClick={swallow}>
					<select
						className="terminal-kb"
						value={kb}
						onChange={(e) => setKb(e.target.value)}
						title="Knowledge base this terminal talks to"
					>
						{kbs.map((k) => (
							<option key={k.name} value={k.name}>{k.name}</option>
						))}
					</select>
					{!demo && (
						<ChatSessionPicker
							kb={kb}
							chatId={chatId}
							onPick={pickSession}
							refreshToken={sessionTick}
						/>
					)}
				</div>
			</TitlebarPortal>
			<div className="terminal-scroll" ref={scrollRef}>
				{lines.map((line, i) => {
					if( line.kind === 'user' ) {
						return (
							<div key={i} className="term-user">
								<span className="term-prompt">you@kbos ~ $</span> {line.text}
							</div>
						);
					}
					if( line.kind === 'reasoning' ) {
						return (
							<div key={i} className="term-reasoning">
								<div className="term-reasoning-label">
									reasoning{line.streaming ? '…' : ''}
								</div>
								{renderRich(line.text)}
							</div>
						);
					}
					if( line.kind === 'answer' ) {
						return (
							<div key={i} className="term-answer">
								{renderRich(line.text)}
								{line.streaming && <span className="term-cursor">▌</span>}
							</div>
						);
					}
					if( line.kind === 'error' ) {
						return <div key={i} className="term-error">{line.text}</div>;
					}
					if( line.kind === 'sources' ) {
						return (
							<div key={i} className="term-sources">
								<Citations sources={line.sources} kb={kb} />
							</div>
						);
					}
					return (
						<pre key={i} className="term-output">{line.text}</pre>
					);
				})}
			</div>
			<div className="terminal-input-row">
				<span className="term-prompt">you@kbos ~ $</span>
				<input
					ref={inputRef}
					className="terminal-input"
					value={input}
					placeholder={busy ? 'thinking… (Ctrl+C stops)' : 'ask anything, or help'}
					onChange={(e) => setInput(e.target.value)}
					onKeyDown={(e) => {
						if( e.key === 'Enter' ) {
							submit();
						} else if( e.ctrlKey && e.key.toLowerCase() === 'c' && busy ) {
							e.preventDefault();
							stop();
						}
					}}
					spellCheck={false}
					autoFocus
				/>
			</div>
			<div className="terminal-footer">
				{chatId ? `chat ${chatId.slice(0, 8)}…` : 'new chat'}
				{demo ? ' · demo mode' : ''}
			</div>
		</div>
	);

}