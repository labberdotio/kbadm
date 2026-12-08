//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// The MUI palette for the chat surfaces (Agent, Messages): the
// OpenCode-flavoured dark canvas by default, flipped to the light
// palette by the OS's light/dark switch. The message styling itself
// lives in kbos.css against the MuiChat* utility classes; this only
// carries the text colours and dividers the components read.

import { createTheme } from '@mui/material/styles';

export function chatTheme(
	mode
) {
	const light = mode === 'light';
	return createTheme({
		cssVariables: true,
		palette: {
			mode: light ? 'light' : 'dark',
			background: {
				default: light ? '#fbfbfd' : '#232425',
				paper: light ? '#fbfbfd' : '#232425',
			},
			text: {
				primary: light ? '#1d1d1f' : '#e8e8e8',
				secondary: light ? '#55555e' : '#9aa0a6',
			},
			divider: light
				? 'rgba(0, 0, 0, 0.08)'
				: 'rgba(255, 255, 255, 0.08)',
		},
		shape: { borderRadius: 6 },
		typography: {
			fontFamily: '"Ubuntu Mono", ui-monospace, Menlo, monospace',
			fontSize: 14,
		},
	});
}