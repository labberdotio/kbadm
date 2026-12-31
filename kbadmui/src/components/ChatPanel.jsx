import React from 'react';

import Box from '@mui/material/Box';
import Drawer from '@mui/material/Drawer';
import IconButton from '@mui/material/IconButton';
import MenuItem from '@mui/material/MenuItem';
import Select from '@mui/material/Select';
import Typography from '@mui/material/Typography';
import useMediaQuery from '@mui/material/useMediaQuery';
import { useTheme } from '@mui/material/styles';

import ChatBubbleOutlinedIcon from '@mui/icons-material/ChatBubbleOutlined';
import CloseOutlinedIcon from '@mui/icons-material/CloseOutlined';

import AssistantChat from './chat/AssistantChat';

/*
 * ChatPanel
 *
 * Right-side slide-out panel for the knowledge-base assistant chat.
 * Opened and closed by the floating launcher in ChatLauncher; the
 * panel is a dumb surface that renders its header (with the kb the
 * chat answers from) and the chat body.
 *
 * Below the md breakpoint the panel covers the full width as an overlay
 * (Drawer "temporary", with backdrop and Esc-to-close); from md up it
 * slides over the page as a persistent side panel so the admin views
 * stay interactive while the chat is open.
 *
 * The body is the MUI X Chat surface (AssistantChat); the drawer keeps
 * it mounted so the conversation survives open/close cycles.
 */

function ChatPanel({ open, onClose, kbBaseUrl, kbName, kbNames = [] }) {
	const theme = useTheme();
	// pick the drawer behaviour from the viewport, the MUI responsive-drawer pattern
	const drawerVariant = useMediaQuery(theme.breakpoints.up('md')) ? 'persistent' : 'temporary';

	return (
		<Drawer
			anchor="right"
			open={open}
			onClose={onClose}
			variant={drawerVariant}
			// keep the surface mounted so the slide transition also plays on
			// unmount and the chat conversation survives open/close cycles
			keepMounted
			PaperProps={{
				sx: {
					width: { xs: '100%', sm: 420, lg: 460 },
					display: 'flex',
					flexDirection: 'column',
					outline: 'none'
				}
			}}
		>
			{/* header */}
			<Box
				sx={{
					display: 'flex',
					alignItems: 'center',
					gap: 1,
					px: 2,
					py: 1.5,
					borderBottom: '1px solid',
					borderColor: 'divider',
					bgcolor: 'background.paper'
				}}
			>
				<ChatBubbleOutlinedIcon color="primary" fontSize="small" />
				<Typography variant="subtitle1" sx={{ fontWeight: 600 }} noWrap>
					KB Assistant
				</Typography>
				{/* the knowledge base this chat answers from */}
				<Select
					size="small"
					variant="standard"
					value={kbName || ''}
					onChange={() => {}}
					disabled
					renderValue={(value) => value || 'default'}
					sx={{ ml: 0.5, maxWidth: 180, fontSize: 13 }}
				>
					{kbNames.map((name) => (
						<MenuItem key={name} value={name}>
							{name}
						</MenuItem>
					))}
				</Select>
				<Box sx={{ ml: 'auto' }} />
				<IconButton onClick={onClose} aria-label="Close chat panel" size="small">
					<CloseOutlinedIcon />
				</IconButton>
			</Box>

			{/* chat surface */}
			<AssistantChat kbBaseUrl={kbBaseUrl} kbName={kbName} />
		</Drawer>
	);
}

export default ChatPanel;