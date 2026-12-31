import React, { useState } from 'react';

import Fab from '@mui/material/Fab';

import ChatBubbleIcon from '@mui/icons-material/ChatBubble';

import ChatPanel from './ChatPanel';

/*
 * ChatLauncher
 *
 * Floating chat button pinned to the bottom-right corner that toggles
 * the slide-out ChatPanel. Mounted once in App so the assistant is
 * reachable from every view.
 *
 * The button hides while the panel is open; closing happens through the
 * panel header, the backdrop (small screens) or Esc. The kb the chat
 * answers from is the one selected in the navigation sidebar.
 */

const ChatLauncher = ({ kbBaseUrl, kbName, kbNames = [] }) => {
	const [open, setOpen] = useState(false);

	return (
		<>
			<Fab
				color="primary"
				aria-label="Open chat panel"
				onClick={() => setOpen(true)}
				hidden={open}
				sx={{
					position: 'fixed',
					right: 24,
					bottom: 40,
					zIndex: (theme) => theme.zIndex.drawer - 1
				}}
			>
				<ChatBubbleIcon />
			</Fab>
			<ChatPanel open={open} onClose={() => setOpen(false)} kbBaseUrl={kbBaseUrl} kbName={kbName} kbNames={kbNames} />
		</>
	);
};

export default ChatLauncher;