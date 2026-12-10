//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useMemo, useRef, useState } from 'react';
import { ThemeProvider } from '@mui/material/styles';
import Box from '@mui/material/Box';
import Snackbar from '@mui/material/Snackbar';
import Alert from '@mui/material/Alert';
import { ChatBox } from '@mui/x-chat';

import { useOS } from '../store/os';
import { API_ROOT, api } from '../api/client';
import { createKbAdapter, createDemoAdapter } from './agentAdapter';
import { chatTheme } from './chatTheme';
import TitlebarPortal from '../components/TitlebarPortal';
import ChatSessionPicker from '../components/ChatSessionPicker';
import { citationPartRenderer, citationParts } from '../components/Citations';
import { sessionName } from '../utils/session';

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

// Attachments are read for the conversation only (nothing is saved
// to a knowledge base; that is the Scan app): images upload as
// base64 and PDFs are rendered page by page to JPEG in the browser
// before riding the same image path (see agentAdapter). Up to 3
// files, 10 MB each.
const ATTACHMENTS = {
	acceptedMimeTypes: ['image/*', 'application/pdf'],
	maxFileCount: 3,
	maxFileSize: 10 * 1024 * 1024
};

const REJECTION_MESSAGES = {
	'mime-type': 'only images and PDFs can be attached',
	'file-count': 'too many files attached, the maximum is 3',
	'file-size': 'a file is too large, the maximum is 10 MB per file'
};

// The OpenCode-flavoured theme - dark by default, light when the OS
// switch says so (chatTheme carries the palettes). The message
// surfaces themselves are styled in kbos.css against the MuiChat*
// utility classes.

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
	// the MUI palette follows the OS light/dark switch live
	const agentTheme = useMemo(
		() => chatTheme(settings.theme),
		[settings.theme]
	);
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
	const patchWindow = useOS((s) => s.patchWindow);
	const [history, setHistory] = useState(null);
	const [threadKey, setThreadKey] = useState(0);
	// Bumped when a reply finishes, so the dropdown's list picks up
	// the conversation that just got stored.
	const [sessionTick, setSessionTick] = useState(0);

	// The attachment picker's rejections surface as a warning
	// Snackbar, the way the esgdashboard's chat panel does.
	const [rejectionNotice, setRejectionNotice] = useState(null);
	const handleAttachmentReject = (rejections) => {
		const reasons = [
			...new Set(
				(rejections || []).map(
					(rejection) => REJECTION_MESSAGES[rejection.reason] || rejection.reason
				)
			)
		];
		setRejectionNotice(reasons.join('; '));
	};

	// The window title is the session's: the conversation's first
	// question, the way a Messages thread reads. A new chat (no id
	// yet) or an unknown preview leaves the title empty and the
	// title bar falls back to the app's name.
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

	/**
	 * Load a stored conversation into the thread: the messages
	 * become x-chat messages (reasoning as a reasoning part, so it
	 * shows as the collapsible block; the answer's citations as
	 * source-document parts, drawn as the chip row under the
	 * answer) and the ChatBox remounts on them.
	 */
	const restoreSession = async (kbName, id) => {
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
			setThreadKey((k) => k + 1);
		}
	};

	const adapter = useMemo(() => {
		if( demo ) {
			return createDemoAdapter({ getKb: () => kbRef.current });
		}
		return createKbAdapter({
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
						partRenderers={partRenderers}
						variant="compact"
						suggestions={SUGGESTIONS}
						features={{
							conversationList: false,
							conversationHeader: false,
							dateDivider: false,
							attachments: {
								...ATTACHMENTS,
								onAttachmentReject: handleAttachmentReject
							},
						}}
						sx={{ flex: 1, minHeight: 0 }}
					/>
				</Box>
				<Snackbar
					open={rejectionNotice !== null}
					autoHideDuration={5000}
					onClose={() => setRejectionNotice(null)}
					anchorOrigin={{ vertical: 'bottom', horizontal: 'center' }}
				>
					<Alert
						severity="warning"
						variant="filled"
						onClose={() => setRejectionNotice(null)}
					>
						Attachment rejected: {rejectionNotice}
					</Alert>
				</Snackbar>
			</div>
		</ThemeProvider>
	);

}