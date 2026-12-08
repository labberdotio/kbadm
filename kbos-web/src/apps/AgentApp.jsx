//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useMemo, useRef, useState } from 'react';
import { createTheme, ThemeProvider } from '@mui/material/styles';
import Box from '@mui/material/Box';
import { ChatBox } from '@mui/x-chat';

import { useOS } from '../store/os';
import { API_ROOT, api } from '../api/client';
import { createKbAdapter, createDemoAdapter } from './agentAdapter';
import TitlebarPortal from '../components/TitlebarPortal';
import ChatSessionPicker from '../components/ChatSessionPicker';
import Citations from '../components/Citations';

const MEMBERS = [
	{ id: 'kbos-user', displayName: 'You', role: 'user' },
	{ id: 'kbos-agent', displayName: 'Agent', role: 'assistant' },
];

const SUGGESTIONS = [
	'What is in this knowledge base?',
	'Summarize the newest document',
	'What changed most recently?',
];

const CONVERSATION_ID = 'agent';

// The OpenCode-flavoured dark theme: near-black canvas, Ubuntu Mono
// everywhere, and the magenta accent reserved for the user-message
// edge and the assistant branding. The message surfaces themselves
// are styled in kbos.css against the MuiChat* utility classes.
const agentTheme = createTheme({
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

/**
 * Agent: the conversation surface, OpenCode-style. The MUI X chat
 * renders the stream - including a reasoning model's chain of thought
 * as an expandable block - over the kbadm chat endpoint; the knowledge
 * base selector - which lives in the window's title bar, through a
 * portal - picks what the model answers from, and the chat id is
 * remembered so the conversation resumes with its stored history.
 */
export default function AgentApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	// The chat UUIDs live in the OS store, persisted in localStorage,
	// so closing and reopening the Agent resumes the same conversation
	// instead of starting a fresh one. The store only seeds new
	// windows: two agents open on the same kb keep their own sessions.
	const setStoredChatId = useOS((s) => s.setChatId);

	// ||, not ??: an unset defaultKb is an empty string, which ??
	// would happily keep, leaving the agent without a knowledge base.
	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);

	// the adapter must see the latest kb without rebuilding: refs only
	const kbRef = useRef(kb);
	kbRef.current = kb || null;

	// The conversation switcher: the dropdown remembers the picked
	// conversation id in the OS store, and the restored thread is
	// rendered by remounting the ChatBox with the stored messages -
	// initialMessages is only read on mount, so the remount is the
	// way in. threadKey forces that remount.
	const [chatId, setChatId] = useState(
		() => useOS.getState().chatIds[kb] || null
	);
	// the adapter is built once and must see this window's current
	// chat id without being rebuilt: ref only
	const chatIdRef = useRef(chatId);
	chatIdRef.current = chatId;
	const clearChatId = useOS((s) => s.clearChatId);
	const [history, setHistory] = useState(null);
	const [threadKey, setThreadKey] = useState(0);
	// Bumped when a reply finishes, so the dropdown's list picks up
	// the conversation that just got stored.
	const [sessionTick, setSessionTick] = useState(0);
	// The citations of the latest answer, from the live sources
	// event or the conversation's /sources endpoint when
	// restoring; shown in the strip under the chat.
	const [sources, setSources] = useState(null);

	/**
	 * Load a stored conversation into the thread: the messages
	 * become x-chat messages (reasoning as a reasoning part, so it
	 * shows as the collapsible block) and the ChatBox remounts on
	 * them.
	 */
	const restoreSession = async (kbName, id) => {
		try {
			const messages = await api.getChatMessages(kbName, id);
			// the last assistant message's citations, so the strip
			// under the chat matches the answer shown on top
			try {
				const sources = await api.getChatSources(kbName, id);
				const byMessage = new Map();
				for( const s of sources ?? [] ) {
					if( !s.messageId ) continue;
					if( !byMessage.has(s.messageId) ) {
						byMessage.set(s.messageId, []);
					}
					byMessage.get(s.messageId).push(s);
				}
				let cited = null;
				for( const m of messages ) {
					if( m.role !== 'user' && byMessage.has(m.id) ) {
						cited = byMessage.get(m.id);
					}
				}
				setSources(cited);
			} catch {
				setSources(null);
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
					],
					createdAt: m.ts ?? undefined,
					status: 'sent',
				}))
			);
			setThreadKey((k) => k + 1);
		} catch( e ) {
			// the thread stays as it is; the store still has the id
		}
	};

	// Reopen (or switch kb) with a continued chat: show its stored
	// thread; without one, start the thread empty.
	useEffect(() => {
		const id = useOS.getState().chatIds[kb] || null;
		setChatId(id);
		if( id && !demo ) {
			restoreSession(kb, id);
		} else {
			setHistory(null);
			setSources(null);
			setThreadKey((k) => k + 1);
		}
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [kb]);

	/**
	 * The dropdown picked a session: remember its id (or forget the
	 * chat for a new one) and swap the thread to that conversation.
	 */
	const pickSession = (id) => {
		if( id ) {
			setChatId(id);
			setStoredChatId(kb, id);
			restoreSession(kb, id);
		} else {
			setChatId(null);
			clearChatId(kb);
			setHistory([]);
			setSources(null);
			setThreadKey((k) => k + 1);
		}
	};

	const adapter = useMemo(() => {
		if( demo ) {
			return createDemoAdapter({ getKb: () => kbRef.current });
		}
		const base = createKbAdapter({
			baseUrl: API_ROOT,
			getKb: () => kbRef.current,
			// this window's current chat, via the ref: the
			// adapter is built once and must not follow other
			// windows' session switches in the store
			getChatId: () => chatIdRef.current,
			// a new chat id from the server becomes this
			// window's chat and the kb's resumed chat
			setChatId: (name, uuid) => {
				setStoredChatId(name, uuid);
				if( name === kbRef.current ) setChatId(uuid);
			},
			// the exchange is stored when the stream ends; refresh
			// the session dropdown's conversation list then
			onFinish: () => setSessionTick((t) => t + 1),
			// the retrieval's citations replace the strip's
			// as the answer streams in
			onSources: (list) => setSources(list),
		});
		// each new question clears the strip until its own
		// sources event arrives
		return {
			...base,
			sendMessage: async (args) => {
				setSources(null);
				return base.sendMessage(args);
			},
		};
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [demo, setStoredChatId]
	);

	// The KB chooser rides in the window's title bar; the title bar
	// is draggable, so the control swallows pointer and double-click.
	// (The demo state is already shown by the menu bar's pill.)
	const stop = (e) => e.stopPropagation();

	return (
		<ThemeProvider theme={agentTheme}>
			<div className="app agent">
				<TitlebarPortal winId={win.id}>
					<div className="titlebar-controls" onPointerDown={stop} onDoubleClick={stop}>
						<select
							className="agent-kb"
							value={kb}
							onChange={(e) => setKb(e.target.value)}
							title="Knowledge base the agent answers from"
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
				<Box sx={{ flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column' }}>
					<ChatBox
						key={threadKey}
						adapter={adapter}
						initialConversations={[{ id: CONVERSATION_ID, title: 'Agent' }]}
						initialActiveConversationId={CONVERSATION_ID}
						initialMessages={history ?? []}
						members={MEMBERS}
						variant="compact"
						suggestions={SUGGESTIONS}
						features={{
							conversationList: false,
							conversationHeader: false,
							dateDivider: false,
						}}
						sx={{ flex: 1, minHeight: 0 }}
					/>
					{sources?.length > 0 && (
						<div className="agent-citations">
							<Citations sources={sources} kb={kb} />
						</div>
					)}
				</Box>
			</div>
		</ThemeProvider>
	);

}