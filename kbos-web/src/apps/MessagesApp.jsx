//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useMemo, useRef, useState } from 'react';
import { createTheme, ThemeProvider } from '@mui/material/styles';
import Box from '@mui/material/Box';
import {
	ChatBubble as ChatBubbleIcon,
	EditNote as NoteIcon,
	Summarize as SummarizeIcon,
} from '@mui/icons-material';
import { ChatBox } from '@mui/x-chat';

import { useOS } from '../store/os';
import { API_ROOT, api } from '../api/client';
import { demoDerive } from '../api/demo';
import { createKbAdapter, createDemoAdapter } from './agentAdapter';
import TitlebarPortal from '../components/TitlebarPortal';
import { citationPartRenderer, citationParts } from '../components/Citations';
import { sessionName } from '../utils/session';

const MEMBERS = [
	{ id: 'kbos-user', displayName: 'You', role: 'user' },
	{ id: 'kbos-agent', displayName: 'Assistant', role: 'assistant' },
];

const CONVERSATION_ID = 'messages';

// The same dark, Ubuntu Mono surface as the Agent; the message
// styling in kbos.css hangs off the MuiChat* utility classes.
const messagesTheme = createTheme({
	cssVariables: true,
	palette: {
		mode: 'dark',
		background: { default: '#232425', paper: '#232425' },
		text: { primary: '#e8e8e8', secondary: '#9aa0a6' },
		divider: 'rgba(255, 255, 255, 0.08)',
	},
	shape: { borderRadius: 6 },
	typography: {
		fontFamily: '"Ubuntu Mono", ui-monospace, Menlo, monospace',
		fontSize: 14,
	},
});

/* The sidebar's time label: the clock time for today's chats, the
   date for older ones - the way a messages list reads. */
function timeLabel(
	ts
) {
	if( !ts ) return '';
	const when = new Date(ts);
	const now = new Date();
	const sameDay = when.toDateString() === now.toDateString();
	return sameDay
		? when.toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' })
		: when.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
}

/**
 * Messages: the knowledge base's stored conversations, macOS
 * Messages-style - the thread of the picked conversation in the MUI
 * X chat window and the list of sessions in a sidebar to the right.
 * Picking a conversation restores its stored history; sending from
 * an open conversation continues it, and "new chat" starts a fresh
 * one. The kb chooser rides in the window's title bar.
 */
export default function MessagesApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const setStoredChatId = useOS((s) => s.setChatId);
	const openWindow = useOS((s) => s.openWindow);
	const notify = useOS((s) => s.notify);
	const patchWindow = useOS((s) => s.patchWindow);

	// ||, not ??: an unset defaultKb is an empty string, which ??
	// would happily keep, leaving Messages without a knowledge base.
	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);

	// the adapter must see the latest kb and picked conversation
	// without being rebuilt: refs only
	const kbRef = useRef(kb);
	kbRef.current = kb || null;

	const [sessions, setSessions] = useState([]);
	const [selectedId, setSelectedId] = useState(null);
	const selectedRef = useRef(selectedId);
	selectedRef.current = selectedId;

	// The restored thread is rendered by remounting the ChatBox with
	// the stored messages - initialMessages is only read on mount, so
	// the remount is the way in. threadKey forces that remount.
	const [history, setHistory] = useState(null);
	const [threadKey, setThreadKey] = useState(0);

	// Bumped to refetch the session list (after a stored exchange or
	// a new conversation) and on kb change
	const [listTick, setListTick] = useState(0);

	/**
	 * Load one conversation into the thread: the stored messages
	 * become x-chat messages (reasoning as a reasoning part, so it
	 * shows as the collapsible block; each answer's citations as
	 * source-document parts, drawn as the chip row under the
	 * answer) and the ChatBox remounts on them.
	 */
	const restoreConversation = async (kbName, id) => {
		try {
			const messages = await api.getChatMessages(kbName, id);
			// the citations per stored assistant message, grouped by
			// the message they cite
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
				// an unreachable /sources endpoint just leaves the
				// restored answers uncited
			}
			setHistory(
				messages.map((m, i) => ({
					id: `restored-${i}`,
					role: m.role === 'user' ? 'user' : 'assistant',
					parts: [
						...(m.reasoning
							? [{ type: 'reasoning', text: m.reasoning }]
							: []),
						{ type: 'text', text: m.content ?? '' },
						...citationParts(sourcesByMessage.get(m.id)),
					],
					createdAt: m.ts ?? undefined,
					status: 'sent',
				}))
			);
			setThreadKey((k) => k + 1);
		} catch( e ) {
			// the thread stays as it is
		}
	};

	// The session list follows the kb; the newest conversation opens
	// like the first one in a messages app
	useEffect(() => {
		let live = true;
		setSessions([]);
		setSelectedId(null);
		setHistory([]);
		setThreadKey((k) => k + 1);
		if( demo || !kb ) return;
		api.listChatSessions(kb)
			.then((list) => {
				if( !live ) return;
				const all = list ?? [];
				setSessions(all);
				if( all.length > 0 ) {
					setSelectedId(all[0].id);
					restoreConversation(kb, all[0].id);
				}
			})
			.catch(() => {
				// an unreachable backend just leaves an empty list
			});
		return () => {
			live = false;
		};
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [kb, demo]);

	// A stored exchange refreshed the list; keep the shown thread and
	// selection - only the sidebar entries change (a finished new
	// chat appears here too, now carrying its id)
	useEffect(() => {
		if( listTick === 0 ) return;
		let live = true;
		api.listChatSessions(kb)
			.then((list) => {
				if( live ) setSessions(list ?? []);
			})
			.catch(() => {
				// keep the previous list
			});
		return () => {
			live = false;
		};
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [listTick]);

	// The window title is the picked session's: its first question,
	// the way a Messages thread reads. A new chat (nothing picked)
	// leaves the title empty and the title bar falls back to the
	// app's name.
	useEffect(() => {
		const s = sessions.find((x) => x.id === selectedId);
		patchWindow(win.id, { title: sessionName(s) });
	}, [sessions, selectedId, win.id, patchWindow]);

	/**
	 * The sidebar picked a conversation: show its thread. Picking the
	 * already shown one does nothing.
	 */
	const selectSession = (id) => {
		if( id === selectedId ) return;
		setSelectedId(id);
		restoreConversation(kb, id);
	};

	/**
	 * "New chat": an empty thread; the first send gets a fresh
	 * conversation id from the server, which becomes the selection.
	 */
	const newChat = () => {
		if( selectedId === null ) return;
		setSelectedId(null);
		setHistory([]);
		setThreadKey((k) => k + 1);
	};

	// the derivation running for one conversation, so its buttons
	// show progress: { id, kind }
	const [deriving, setDeriving] = useState(null);

	/**
	 * Derive content from a stored conversation - a summary recap
	 * or working notes - and open it in Notes as an editable draft.
	 * Nothing enters the knowledge base until the user saves the
	 * draft there; the document it creates carries this
	 * conversation as its provenance and the "derived" tag.
	 */
	const deriveFrom = async (session, kind) => {
		if( !session || deriving ) return;
		setDeriving({ id: session.id, kind });
		try {
			const draft = demo
				? demoDerive(session, kind)
				: await api.deriveChat(kb, session.id, kind);
			openWindow('notes', {
				kb,
				draft: {
					title: draft.title,
					text: draft.text,
					description: `Model-derived ${draft.kind} of chat ${session.id} — ${new Date().toISOString().slice(0, 10)}`,
					tags: ['derived'],
				},
				key: `derive:${session.id}:${kind}:${Date.now()}`,
			});
		} catch( e ) {
			notify('Derivation failed', e.message);
		} finally {
			setDeriving(null);
		}
	};

	const adapter = useMemo(() => {
		if( demo ) {
			return createDemoAdapter({ getKb: () => kbRef.current });
		}
		return createKbAdapter({
			baseUrl: API_ROOT,
			getKb: () => kbRef.current,
			// this window's picked conversation, via the ref: a
			// send continues the thread the sidebar shows
			getChatId: () => selectedRef.current,
			// a fresh conversation id (first send of a new chat,
			// or a resumed one) becomes the selection and the
			// kb's chat for windows opened later
			setChatId: (name, uuid) => {
				setStoredChatId(name, uuid);
				if( name === kbRef.current ) setSelectedId(uuid);
			},
			// the exchange is stored when the stream ends;
			// refresh the session list then
			onFinish: () => setListTick((t) => t + 1),
		});
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [demo, setStoredChatId]
	);

	// The answer's citation parts are drawn as the chip row under
	// its text; the renderer needs the kb the chips open in.
	const partRenderers = useMemo(
		() => ({ 'source-document': citationPartRenderer(kb) }),
		[kb]
	);

	// The KB chooser rides in the window's title bar; the title bar
	// is draggable, so the control swallows pointer and double-click.
	const swallow = (e) => e.stopPropagation();

	return (
		<ThemeProvider theme={messagesTheme}>
			{/* the agent class reuses the MUI X chat restyling in
			    kbos.css; messages adds the sidebar layout on top */}
			<div className="app agent messages">
				<TitlebarPortal winId={win.id}>
					<div className="titlebar-controls" onPointerDown={swallow} onDoubleClick={swallow}>
						<select
							className="messages-kb"
							value={kb}
							onChange={(e) => setKb(e.target.value)}
							title="Knowledge base these conversations belong to"
						>
							{kbs.map((k) => (
								<option key={k.name} value={k.name}>{k.name}</option>
							))}
						</select>
					</div>
				</TitlebarPortal>
				<div className="messages-body">
					<div className="messages-side">
						<button
							type="button"
							className="messages-new"
							onClick={newChat}
							title="Start a new conversation"
						>
							+ New chat
						</button>
						<div className="messages-list" role="listbox" aria-label="Conversations">
							{sessions.map((s) => (
								<div
									key={s.id}
									role="option"
									aria-selected={s.id === selectedId}
									className={`messages-item${s.id === selectedId ? ' selected' : ''}`}
									onClick={() => selectSession(s.id)}
								>
									<div className="messages-avatar">
										<ChatBubbleIcon fontSize="small" />
									</div>
									<div className="messages-item-body">
										<div className="messages-item-title">
											{s.preview?.trim() || `chat ${s.id.slice(0, 8)}…`}
										</div>
										<div className="messages-item-meta">
											{timeLabel(s.lastTs)} · {s.messageCount} msgs
										</div>
									</div>
									<div className="messages-item-actions">
										<button
											type="button"
											className="messages-derive"
											title="Summarize this conversation into a document draft"
											disabled={deriving?.id === s.id}
											onClick={(e) => {
												e.stopPropagation();
												deriveFrom(s, 'summary');
											}}
										>
											<SummarizeIcon fontSize="small" />
										</button>
										<button
											type="button"
											className="messages-derive"
											title="Turn this conversation into working notes"
											disabled={deriving?.id === s.id}
											onClick={(e) => {
												e.stopPropagation();
												deriveFrom(s, 'note');
											}}
										>
											<NoteIcon fontSize="small" />
										</button>
									</div>
								</div>
							))}
							{sessions.length === 0 && (
								<div className="messages-empty">no conversations yet</div>
							)}
						</div>
					</div>
					<Box sx={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column' }}>
						<ChatBox
							key={threadKey}
							adapter={adapter}
							initialConversations={[{ id: CONVERSATION_ID, title: 'Messages' }]}
							initialActiveConversationId={CONVERSATION_ID}
							initialMessages={history ?? []}
							members={MEMBERS}
							partRenderers={partRenderers}
							variant="compact"
							features={{
								conversationList: false,
								conversationHeader: false,
								dateDivider: false,
							}}
							sx={{ flex: 1, minHeight: 0 }}
						/>
					</Box>
				</div>
			</div>
		</ThemeProvider>
	);

}