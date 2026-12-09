//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useCallback, useEffect, useMemo, useState } from 'react';
import {
	Add as AddIcon,
} from '@mui/icons-material';
import {
	createTheme,
	ThemeProvider,
	TextField,
	Select,
	MenuItem,
	Button,
	CircularProgress,
} from '@mui/material';
import { useOS } from '../store/os';
import { api } from '../api/client';
import { demoKbmgrOptions } from '../api/demo';

// The form's MUI theme keeps an opaque paper: the Select popups and
// inputs render on it, so the dropdown list stays readable in both
// palettes (the KB Manager's table theme, by contrast, is fully
// transparent on purpose).
function formTheme(
	mode
) {
	return createTheme({
		cssVariables: true,
		palette: {
			mode,
			background: {
				default: 'transparent',
				paper: 'var(--panel-solid)',
			},
			divider: 'var(--border)',
		},
		shape: { borderRadius: 6 },
		typography: { fontSize: 12.5 },
	});
}

/**
 * New KB: the knowledge base creation form as its own window,
 * launched from the KB Manager. It builds the KB's PostgreSQL schema
 * and lifecycle tables and registers it in the live config file;
 * on success it hands back to the opener (the manager refreshes its
 * status table) and closes itself.
 */
export default function NewKbApp(
	{
		win,
	}
) {

	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const notify = useOS((s) => s.notify);
	const closeWindow = useOS((s) => s.closeWindow);
	const theme = useMemo(
		() => formTheme(settings.theme === 'light' ? 'light' : 'dark'),
		[settings.theme]
	);

	const [options, setOptions] = useState(null);
	const [error, setError] = useState(null);
	const [busy, setBusy] = useState(false);
	const [form, setForm] = useState({
		name: '',
		datasource: '',
		endpoint: '',
		textsplitter: '',
	});

	const load = useCallback(
		async () => {
			setError(null);
			try {
				setOptions(demo ? demoKbmgrOptions : await api.kbmgrOptions());
			} catch( e ) {
				setError(e.message);
			}
		},
		[demo]
	);

	useEffect(() => {
		load();
	}, [load]);

	// Pick the first option once the lists arrive, so the form
	// starts with sensible bindings.
	useEffect(() => {
		if( !options ) {
			return;
		}
		setForm((f) => ({
			name: f.name,
			datasource: f.datasource || options.datasources?.[0] || '',
			endpoint: f.endpoint || options.endpoints?.[0]?.name || '',
			textsplitter: f.textsplitter || options.textsplitters?.[0] || '',
		}));
	}, [options]);

	const create = async () => {
		setError(null);
		setBusy(true);
		try {
			if( demo ) {
				notify(
					'KB created',
					`${form.name} is ready (demo mode).`
				);
			} else {
				const body = { ...form };
				for( const key of Object.keys(body) ) {
					if( body[key] === '' ) {
						delete body[key];
					}
				}
				await api.createKb(body);
				// The whole desktop follows the KB list in the store;
				// refresh it so the new KB shows up in the launcher,
				// the desktop icons and the apps' pickers right away.
				await useOS.getState().refreshKbs();
				notify('KB created', `${form.name} is ready.`);
			}
			win.props.onCreated?.();
			closeWindow(win.id);
		} catch( e ) {
			setError(e.message);
		} finally {
			setBusy(false);
		}
	};

	return (
		<ThemeProvider theme={theme}>
			<div className="newkb">
				<div className="newkb-hint">
					Creates the knowledge base's PostgreSQL schema and
					lifecycle tables, and registers it in the live
					config file so it survives restarts.
				</div>

				<TextField
					label="Name"
					value={form.name}
					onChange={(e) => setForm({ ...form, name: e.target.value })}
					helperText="Lowercase letters, digits and underscores; it becomes the schema name."
					size="small"
					fullWidth
					autoFocus
				/>

				<Select
					size="small"
					value={form.datasource}
					onChange={(e) => setForm({ ...form, datasource: e.target.value })}
					renderValue={(v) => v || 'Datasource'}
					MenuProps={{
						sx: {
							'& .MuiMenu-paper, & .MuiPopover-paper': {
								background: 'var(--panel-solid)',
								border: '1px solid var(--border)',
							},
						},
					}}
				>
					{(options?.datasources ?? []).map((name) => (
						<MenuItem key={name} value={name}>{name}</MenuItem>
					))}
				</Select>

				<Select
					size="small"
					value={form.endpoint}
					onChange={(e) => setForm({ ...form, endpoint: e.target.value })}
					renderValue={(v) => v || 'Endpoint'}
					MenuProps={{
						sx: {
							'& .MuiMenu-paper, & .MuiPopover-paper': {
								background: 'var(--panel-solid)',
								border: '1px solid var(--border)',
							},
						},
					}}
				>
					{(options?.endpoints ?? []).map((ep) => (
						<MenuItem key={ep.name} value={ep.name}>
							{ep.name}
							{ep.embeddingModel ? ` (${ep.embeddingModel})` : ''}
						</MenuItem>
					))}
				</Select>

				<Select
					size="small"
					value={form.textsplitter}
					onChange={(e) => setForm({ ...form, textsplitter: e.target.value })}
					renderValue={(v) => v || 'Textsplitter'}
					MenuProps={{
						sx: {
							'& .MuiMenu-paper, & .MuiPopover-paper': {
								background: 'var(--panel-solid)',
								border: '1px solid var(--border)',
							},
						},
					}}
				>
					{(options?.textsplitters ?? []).map((name) => (
						<MenuItem key={name} value={name}>{name}</MenuItem>
					))}
				</Select>

				{error && (
					<div className="newkb-error">{error}</div>
				)}

				<div className="newkb-actions">
					<Button
						variant="contained"
						onClick={create}
						disabled={busy || !/^[a-z][a-z0-9_]{0,62}$/.test(form.name)}
						startIcon={busy ? <CircularProgress size={14} /> : <AddIcon />}
					>
						Create
					</Button>
				</div>
			</div>
		</ThemeProvider>
	);

}