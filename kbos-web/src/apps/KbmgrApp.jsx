//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useCallback, useEffect, useMemo, useState } from 'react';
import {
	Refresh as RefreshIcon,
	Add as AddIcon,
	Upgrade as UpgradeIcon,
	Build as RepairIcon,
	Warning as WarnIcon,
	CheckCircle as OkIcon,
	Error as BadIcon,
} from '@mui/icons-material';
import {
	createTheme,
	ThemeProvider,
	Table,
	TableHead,
	TableBody,
	TableRow,
	TableCell,
	TextField,
	Select,
	MenuItem,
	Dialog,
	DialogTitle,
	DialogContent,
	DialogActions,
	Button,
	CircularProgress,
} from '@mui/material';
import { useOS } from '../store/os';
import { api } from '../api/client';
import { demoKbStatuses, demoKbmgrOptions } from '../api/demo';

// The table rides the same MUI theme the Files list uses, so the
// manager matches the window chrome in either palette.
function tableTheme(
	mode
) {
	return createTheme({
		cssVariables: true,
		palette: {
			mode,
			background: { default: 'transparent', paper: 'transparent' },
			divider: 'var(--border)',
		},
		shape: { borderRadius: 6 },
		typography: { fontSize: 12.5 },
	});
}

// The overall verdict as a badge class + icon.
const VERDICTS = {
	ok: { cls: 'ok', label: 'OK', icon: <OkIcon fontSize="inherit" /> },
	'needs-repair': { cls: 'warn', label: 'Needs repair', icon: <WarnIcon fontSize="inherit" /> },
	'missing-tables': { cls: 'bad', label: 'Missing tables', icon: <BadIcon fontSize="inherit" /> },
	unconfigured: { cls: 'muted', label: 'Unconfigured', icon: <BadIcon fontSize="inherit" /> },
};

function verdictBadge(
	status
) {
	const v = VERDICTS[status] ?? VERDICTS.unconfigured;
	return (
		<span className={`kbmgr-status ${v.cls}`}>
			{v.icon}
			{v.label}
		</span>
	);
}

/**
 * KB Manager: the health of every configured knowledge base and the
 * actions on them - create a new KB (its schema and lifecycle tables
 * are built in PostgreSQL and registered in the live config),
 * upgrade a store that has fallen behind the current schema, and
 * repair broken document/chunk state without re-embedding.
 */
export default function KbmgrApp() {

	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const notify = useOS((s) => s.notify);
	const requestConfirm = useOS((s) => s.requestConfirm);
	const theme = useMemo(
		() => tableTheme(settings.theme === 'light' ? 'light' : 'dark'),
		[settings.theme]
	);

	const [statuses, setStatuses] = useState(null);
	const [options, setOptions] = useState(null);
	const [error, setError] = useState(null);
	const [selected, setSelected] = useState(null);
	const [busy, setBusy] = useState(null);

	// the new-KB dialog and its result
	const [creating, setCreating] = useState(false);
	const [form, setForm] = useState({ name: '', datasource: '', endpoint: '', textsplitter: '' });
	const [createError, setCreateError] = useState(null);
	// the last action's summary, shown under the table
	const [result, setResult] = useState(null);

	const load = useCallback(
		async () => {
			setError(null);
			try {
				if( demo ) {
					setStatuses(demoKbStatuses);
					setOptions(demoKbmgrOptions);
					return;
				}
				const [statusRows, optionRows] = await Promise.all([
					api.listKbStatus(),
					api.kbmgrOptions(),
				]);
				setStatuses(statusRows);
				setOptions(optionRows);
			} catch( e ) {
				setError(e.message);
			}
		},
		[demo]
	);

	useEffect(() => {
		load();
	}, [load]);

	// Pick the first option once the lists arrive, so the create form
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

	/** Run the upgrade on a KB after confirming it. */
	const upgrade = (
		name
	) => requestConfirm({
		title: `Upgrade ${name}`,
		body:
			`The init schema will run over ${name}'s store again, ` +
			'creating any lifecycle tables or columns it has fallen ' +
			'behind on. Existing data is not touched.',
		confirmLabel: 'Upgrade',
		onConfirm: async () => {
			setBusy(`upgrade:${name}`);
			try {
				const r = demo
					? { kb: name, created: [], tables: [] }
					: await api.upgradeKb(name);
				setResult({
					kind: 'upgrade',
					kb: name,
					text: (r.created ?? []).length > 0
						? `${name}: created ${r.created.join(', ')}`
						: `${name}: already up to date`,
				});
				notify('KB upgraded', `${name} is up to date.`);
				load();
			} catch( e ) {
				notify('Upgrade failed', e.message);
			} finally {
				setBusy(null);
			}
		},
	});

	/** Run the repair on a KB after confirming it. */
	const repair = (
		row
	) => requestConfirm({
		title: `Repair ${row.name}`,
		body:
			`Broken chunk link sets will be rebuilt from the stored ` +
			`chunks and orphaned chunk groups re-registered as ` +
			`documents (${row.orphans ?? 0} orphaned vectors). No ` +
			're-embedding happens.',
		confirmLabel: 'Repair',
		onConfirm: async () => {
			setBusy(`repair:${row.name}`);
			try {
				const r = demo
					? {
						kb: row.name,
						documents: row.documents,
						ok: row.documents,
						repaired: 0,
						reconstructed: 0,
						failed: 0,
						details: [],
					}
					: await api.repairKb(row.name);
				setResult({
					kind: 'repair',
					kb: row.name,
					text:
						`${row.name}: ${r.ok ?? 0} ok, ${r.repaired ?? 0} repaired, `
						+ `${r.reconstructed ?? 0} reconstructed, ${r.failed ?? 0} failed`,
					details: r.details,
				});
				notify(
					'KB repaired',
					`${row.name}: ${r.repaired ?? 0} repaired, `
					+ `${r.reconstructed ?? 0} reconstructed, `
					+ `${r.failed ?? 0} failed.`
				);
				setSelected(null);
				load();
			} catch( e ) {
				notify('Repair failed', e.message);
			} finally {
				setBusy(null);
			}
		},
	});

	/** Create the new KB from the dialog's form. */
	const create = async () => {
		setCreateError(null);
		setBusy('create');
		try {
			if( demo ) {
				setStatuses((rows) => [
					...(rows ?? []),
					{
						name: form.name,
						endpoint: form.endpoint,
						vectorstore: form.name,
						textsplitter: form.textsplitter,
						datasource: form.datasource,
						schema: form.name,
						table: 'vector_store',
						missing: [],
						chatTables: [],
						documents: 0,
						vectors: 0,
						links: 0,
						orphans: 0,
						verdicts: {},
						status: 'ok',
					},
				]);
			} else {
				const body = { ...form };
				for( const key of Object.keys(body) ) {
					if( body[key] === '' ) {
						delete body[key];
					}
				}
				await api.createKb(body);
			}
			notify('KB created', `${form.name} is ready.`);
			setCreating(false);
			setForm((f) => ({ ...f, name: '' }));
			load();
		} catch( e ) {
			setCreateError(e.message);
		} finally {
			setBusy(null);
		}
	};

	const row = selected;

	return (
		<ThemeProvider theme={theme}>
			<div className="kbmgr">
				<div className="kbmgr-toolbar">
					<Button
						size="small"
						startIcon={<RefreshIcon />}
						onClick={load}
						disabled={busy != null}
					>
						Refresh
					</Button>
					<Button
						size="small"
						variant="contained"
						startIcon={<AddIcon />}
						onClick={() => { setCreateError(null); setCreating(true); }}
					>
						New KB
					</Button>
					<span className="kbmgr-toolbar-hint">
						{demo
							? 'Demo mode - the statuses below are canned.'
							: 'Store health, upgrades and repairs over the live backend.'}
					</span>
				</div>

				<div className="kbmgr-body">

					{error && (
						<div className="kbmgr-error">
							{error}{' '}
							<button className="kbmgr-link" onClick={load}>
								Retry
							</button>
						</div>
					)}

					{statuses == null && !error && (
						<div className="kbmgr-loading">
							<CircularProgress size={20} />
						</div>
					)}

					{statuses && (
						<Table size="small">
							<TableHead>
								<TableRow>
									<TableCell>Knowledge base</TableCell>
									<TableCell>Status</TableCell>
									<TableCell>Schema</TableCell>
									<TableCell align="right">Docs</TableCell>
									<TableCell align="right">Vectors</TableCell>
									<TableCell align="right">Links</TableCell>
									<TableCell align="right">Orphaned</TableCell>
									<TableCell align="right">Actions</TableCell>
								</TableRow>
							</TableHead>
							<TableBody>
								{statuses.map((row) => (
									<TableRow
										key={row.name}
										hover
										selected={selected?.name === row.name}
										onClick={() =>
											setSelected(selected?.name === row.name ? null : row)
										}
									>
										<TableCell>{row.name}</TableCell>
										<TableCell>{verdictBadge(row.status)}</TableCell>
										<TableCell className="kbmgr-mono">{row.schema ?? '-'}</TableCell>
										<TableCell align="right">{row.documents ?? 0}</TableCell>
										<TableCell align="right">{row.vectors ?? 0}</TableCell>
										<TableCell align="right">{row.links ?? 0}</TableCell>
										<TableCell align="right">
											{(row.orphans ?? 0) > 0
												? <span className="kbmgr-orphan">{row.orphans}</span>
												: 0}
										</TableCell>
										<TableCell align="right">
											<Button
												size="small"
												startIcon={<UpgradeIcon />}
												onClick={(e) => { e.stopPropagation(); upgrade(row.name); }}
												disabled={busy != null}
											>
												Upgrade
											</Button>{' '}
											<Button
												size="small"
												color="warning"
												startIcon={<RepairIcon />}
												onClick={(e) => { e.stopPropagation(); repair(row); }}
												disabled={busy != null || row.status === 'ok'}
											>
												Repair
											</Button>
										</TableCell>
									</TableRow>
								))}
							</TableBody>
						</Table>
					)}

					{row && (
						<div className="kbmgr-details">
							<div className="kbmgr-details-title">{row.name}</div>
							<div className="kbmgr-details-grid">
								<span>Endpoint</span><span>{row.endpoint ?? '-'}</span>
								<span>Vectorstore</span><span>{row.vectorstore ?? '-'}</span>
								<span>Textsplitter</span><span>{row.textsplitter ?? '-'}</span>
								<span>Datasource</span><span>{row.datasource ?? '-'}</span>
								<span>Embedding</span><span>{row.embeddingModel ?? '-'}</span>
								<span>Dimensions</span><span>{row.dimensions ?? '-'}</span>
								<span>Chat tables</span>
								<span>
									{(row.chatTables?.length ?? 0) > 0
										? row.chatTables.map((t) => t.table_name).join(', ')
										: 'none on this datasource'}
								</span>
								{(row.missing?.length ?? 0) > 0 && (<>
									<span>Missing tables</span>
									<span className="kbmgr-missing">
										{row.missing.join(', ')}
										{' '}
										<button
											className="kbmgr-link"
											onClick={() => upgrade(row.name)}
										>
											Upgrade to fix
										</button>
									</span>
								</>)}
								{(row.status === 'needs-repair') && (<>
									<span>Repair</span>
									<span>
										{row.orphans ?? 0} orphaned vectors can be
										re-registered; broken verdicts get their
										link sets rebuilt.{' '}
										<button
											className="kbmgr-link"
											onClick={() => repair(row)}
										>
											Repair now
										</button>
									</span>
								</>)}
								{row.verdicts && (
									<>
										<span>Verdicts</span>
										<span>
											{Object.keys(row.verdicts).length > 0
												? Object.entries(row.verdicts)
													.map(([k, v]) => `${k}: ${v}`)
													.join(', ')
												: 'no registered documents'}
										</span>
									</>
								)}
							</div>
						</div>
					)}

					{result && (
						<div className="kbmgr-result">
							<div className="kbmgr-result-title">
								{result.kind === 'repair' ? 'Repair' : 'Upgrade'}
								{' '}{result.kb}
								<button
									className="kbmgr-result-close"
									onClick={() => setResult(null)}
								>
									×
								</button>
							</div>
							<div>{result.text}</div>
							{result.details?.length > 0 && (
								<ul className="kbmgr-result-details">
									{result.details.map((d, i) => (
										<li key={i}>
											<span className="kbmgr-mono">{d.name}</span>
											{' - '}{d.reason}
											{' '}({d.chunks} chunks)
										</li>
									))}
								</ul>
							)}
						</div>
					)}

				</div>

				<Dialog
					open={creating}
					onClose={() => setCreating(false)}
					PaperProps={{
						sx: {
							background: 'var(--panel-solid)',
							border: '1px solid var(--border)',
							borderRadius: 2,
							minWidth: 420,
						},
					}}
				>
					<DialogTitle>New knowledge base</DialogTitle>
					<DialogContent>
						<div className="kbmgr-form">
							<TextField
								label="Name"
								value={form.name}
								onChange={(e) =>
									setForm({ ...form, name: e.target.value })
								}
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
							>
								{(options?.textsplitters ?? []).map((name) => (
									<MenuItem key={name} value={name}>{name}</MenuItem>
								))}
							</Select>
							{createError && (
								<div className="kbmgr-error">{createError}</div>
							)}
						</div>
					</DialogContent>
					<DialogActions>
						<Button onClick={() => setCreating(false)}>Cancel</Button>
						<Button
							variant="contained"
							onClick={create}
							disabled={busy != null || !/^[a-z][a-z0-9_]{0,62}$/.test(form.name)}
							startIcon={busy === 'create' ? <CircularProgress size={14} /> : <AddIcon />}
						>
							Create
						</Button>
					</DialogActions>
				</Dialog>
			</div>
		</ThemeProvider>
	);

}