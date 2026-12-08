//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useState } from 'react';
import { api } from '../api/client';

/**
 * The session switcher for the chat apps: a title bar dropdown of
 * the knowledge base's stored conversations - newest first, labelled
 * with the time and a preview of the first question - plus the
 * current one, so it is visible which conversation the window
 * continues. Picking an entry tells the caller, which remembers the
 * id and restores that conversation's messages.
 *
 * @param props.kb the knowledge base whose conversations are listed
 * @param props.chatId the conversation the window continues, or null
 * @param props.onPick (id | null) => void; null means a new chat
 * @param props.refreshToken when it changes the list is refetched,
 * so a conversation finished mid-session shows up in the dropdown
 */
export default function ChatSessionPicker(
	{
		kb,
		chatId,
		onPick,
		refreshToken = 0,
	}
) {

	const [sessions, setSessions] = useState([]);

	useEffect(() => {
		let live = true;
		setSessions([]);
		api.listChatSessions(kb)
			.then((list) => {
				if( live ) setSessions(list ?? []);
			})
			.catch(() => {
				// the list is a convenience; a failed fetch just
				// leaves the dropdown with the current chat only
			});
		return () => {
			live = false;
		};
	}, [kb, refreshToken]);

	// The current chat may have no stored messages yet (it has not
	// finished a reply) or may not be listed at all; show it anyway
	// so the dropdown always reflects what is being continued.
	const options = (!chatId || sessions.some((s) => s.id === chatId))
		? sessions
		: [{ id: chatId, lastTs: null, preview: '' }, ...sessions];

	return (
		<select
			className="chat-session"
			value={chatId ?? ''}
			onChange={(e) => onPick(e.target.value || null)}
			title="Conversation this window continues"
		>
			<option value="">new chat</option>
			{options.map((s) => (
				<option key={s.id} value={s.id}>
					{sessionLabel(s)}
				</option>
			))}
		</select>
	);

}

/* The dropdown label: when the conversation last spoke and a short
   preview of the first question; a chat without messages shows its
   id, so it is still identifiable. */
function sessionLabel(
	s
) {

	const when = s.lastTs
		? new Date(s.lastTs).toLocaleString(undefined, {
			month: 'short',
			day: 'numeric',
			hour: '2-digit',
			minute: '2-digit',
		})
		: null;

	const preview = (s.preview ?? '')
		.replace(/\s+/g, ' ')
		.trim()
		.slice(0, 44);

	const what = preview || (s.id ? `chat ${s.id.slice(0, 8)}…` : '');

	return when ? `${when} · ${what}` : what;

}