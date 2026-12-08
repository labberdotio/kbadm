//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useMemo, useRef, useState } from 'react';
import { createTheme, ThemeProvider } from '@mui/material/styles';
import Box from '@mui/material/Box';
import { ChatBox } from '@mui/x-chat';

import { useOS } from '../store/os';
import { API_ROOT } from '../api/client';
import { createKbAdapter, createDemoAdapter } from './agentAdapter';
import TitlebarPortal from '../components/TitlebarPortal';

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
	// instead of starting a fresh one.
	const setChatId = useOS((s) => s.setChatId);

	// ||, not ??: an unset defaultKb is an empty string, which ??
	// would happily keep, leaving the agent without a knowledge base.
	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);

	// the adapter must see the latest kb without rebuilding: refs only
	const kbRef = useRef(kb);
	kbRef.current = kb || null;

	const adapter = useMemo(
		() => demo
			? createDemoAdapter({ getKb: () => kbRef.current })
			: createKbAdapter({
				baseUrl: API_ROOT,
				getKb: () => kbRef.current,
				// read through getState(): the adapter is built once but
				// must see the latest persisted ids
				getChatId: (name) => useOS.getState().chatIds[name] || null,
				setChatId: (name, uuid) => setChatId(name, uuid),
			}),
		[demo, setChatId]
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
					</div>
				</TitlebarPortal>
				<Box sx={{ flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column' }}>
					<ChatBox
						adapter={adapter}
						initialConversations={[{ id: CONVERSATION_ID, title: 'Agent' }]}
						initialActiveConversationId={CONVERSATION_ID}
						initialMessages={[]}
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
				</Box>
			</div>
		</ThemeProvider>
	);

}