import React, { useMemo, useRef } from 'react';

import Box from '@mui/material/Box';

import { ChatBox } from '@mui/x-chat';

import { createKbAdapter } from './kbAdapter';

/*
 * AssistantChat
 *
 * The MUI X Chat surface inside the slide-out ChatPanel: message list,
 * composer and prompt suggestions, answering from the selected
 * knowledge base. Rendered once by ChatPanel; the drawer keeps it
 * mounted so the conversation survives open/close cycles.
 *
 * The adapter reads the selected kb through a ref at send time and
 * remembers the backend's per-kb chat UUIDs (reported as the stream's
 * first chat-id event) so sends after the first resume the same server
 * chat memory. Switching kb simply targets a different knowledge base;
 * its chats start fresh because memories live per knowledge base.
 */

const CONVERSATION_ID = 'kb-admin';

const MEMBERS = [
	{ id: 'kb-admin-user', displayName: 'You', role: 'user' },
	{ id: 'kb-admin', displayName: 'KB Assistant', role: 'assistant' }
];

const SUGGESTIONS = [
	'What documents are in this knowledge base?',
	'Summarize the most recent document',
	'What can you tell me from the stored data?'
];

const AssistantChat = ({ kbBaseUrl, kbName }) => {
	// the adapter must see the latest kb without rebuilding: refs only
	const kbRef = useRef(kbName);
	kbRef.current = kbName || null;
	// chat UUIDs reported by the backend, one per kb name
	const chatIdsRef = useRef({});

	const adapter = useMemo(
		() =>
			createKbAdapter({
				baseUrl: kbBaseUrl,
				getKb: () => kbRef.current,
				getChatId: (kb) => chatIdsRef.current[kb] || null,
				setChatId: (kb, uuid) => {
					chatIdsRef.current[kb] = uuid;
				}
			}),
		[kbBaseUrl]
	);

	return (
		<Box sx={{ flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column' }}>
			<ChatBox
				adapter={adapter}
				initialConversations={[{ id: CONVERSATION_ID, title: 'KB Assistant' }]}
				initialActiveConversationId={CONVERSATION_ID}
				initialMessages={[]}
				members={MEMBERS}
				variant="compact"
				suggestions={SUGGESTIONS}
				features={{
					conversationHeader: false,
					dateDivider: true
				}}
				sx={{ flex: 1, minHeight: 0 }}
			/>
		</Box>
	);
};

export default AssistantChat;