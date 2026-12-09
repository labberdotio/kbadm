//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useMemo, useRef, useState } from 'react';
import {
	CloudUpload as UploadIcon,
	DriveFolderUpload as FolderIcon,
	InsertDriveFile as FileIcon,
	Delete as ClearIcon,
} from '@mui/icons-material';
import {
	createTheme,
	ThemeProvider,
	Select,
	MenuItem,
	Button,
	CircularProgress,
	LinearProgress,
} from '@mui/material';
import JSZip from 'jszip';
import { useOS } from '../store/os';
import { api } from '../api/client';

// The form's MUI theme keeps an opaque paper, like the New KB app,
// so the KB selector and its popup stay readable in both palettes.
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

let itemSeq = 1;

function fmtSize(
	bytes
) {
	if( bytes == null ) {
		return '';
	}
	if( bytes < 1024 ) {
		return `${bytes} B`;
	}
	if( bytes < 1024 * 1024 ) {
		return `${(bytes / 1024).toFixed(1)} KB`;
	}
	return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

/**
 * Read one FileSystemEntry (or the files of a dropped DataTransfer
 * without entries) into a flat list of queue items, descending
 * folders; each item keeps its path so the import can tag it with
 * its folders. `.zip` archives are unpacked on the spot and their
 * members join the list with their in-archive path.
 */
async function collectDropped(
	dataTransfer
) {

	const entries = [];
	const items = [ ...(dataTransfer.items ?? []) ]
		.filter((i) => i.kind === 'file');

	for( const item of items ) {
		const entry = item.webkitGetAsEntry?.();
		if( entry ) {
			entries.push(entry);
		}
	}

	const files = [];

	const walk = async (
		entry,
		path
	) => {
		if( entry.isFile ) {
			const file = await new Promise((res, rej) =>
				entry.file(res, rej)
			);
			files.push({ file, path: path + file.name });
		} else if( entry.isDirectory ) {
			const reader = entry.createReader();
			let batch;
			do {
				batch = await new Promise((res, rej) =>
					reader.readEntries(res, rej)
				);
				for( const child of batch ) {
					await walk(child, `${path}${entry.name}/`);
				}
			} while( batch.length > 0 );
		}
	};

	for( const entry of entries ) {
		await walk(entry, '');
	}

	// No entries (older browsers, some drags): fall back to the flat
	// file list, losing the folder structure.
	if( files.length === 0 && items.length === 0 ) {
		for( const f of dataTransfer.files ?? [] ) {
			files.push({ file: f, path: f.name });
		}
	}

	return unpackZips(files);

}

/**
 * Collect picked File objects (from the file or the folder picker)
 * into the flat list, keeping webkitRelativePath, then unpack zips.
 */
async function collectPicked(
	fileList
) {
	const files = [];
	for( const file of fileList ) {
		const path = file.webkitRelativePath || file.name;
		files.push({ file, path });
	}
	return unpackZips(files);
}

/**
 * Replace every `.zip` with its members; a nested archive inside a
 * folder keeps its folder prefix. System droppings (__MACOSX, dot
 * entries) are skipped.
 */
async function unpackZips(
	files
) {
	const out = [];
	for( const { file, path } of files ) {
		if( !/\.zip$/i.test(file.name) ) {
			out.push({ file, path });
			continue;
		}
		const zip = await JSZip.loadAsync(file);
		const base = path.slice(0, -file.name.length);
		const entries = Object.values(zip.files);
		for( const entry of entries ) {
			const name = entry.name;
			if(
				entry.dir ||
				name.startsWith('__MACOSX') ||
				name.split('/').some((p) => p.startsWith('.'))
			) {
				continue;
			}
			const blob = await entry.async('blob');
			const member = new File([blob], name.split('/').pop(), {
				type: blob.type,
				lastModified: entry.date?.getTime(),
			});
			out.push({ file: member, path: `${base}${name}` });
		}
	}
	return out;
}

/** The badge for one queue item's current state. */
function StatusBadge(
	{ item }
) {
	if( item.status === 'queued' ) {
		return <span className="import-status import-status-queued">queued</span>;
	}
	if( item.status === 'uploading' ) {
		return (
			<span className="import-status import-status-uploading">
				<CircularProgress size={10} /> uploading
			</span>
		);
	}
	if( item.status === 'failed' ) {
		return (
			<span
				className="import-status import-status-failed"
				title={item.message}
			>
				failed
			</span>
		);
	}
	return (
		<span className={`import-status import-status-${item.action}`}>
			{item.action}
			{item.chunks != null ? ` · ${item.chunks} chunks` : ''}
			{item.status === 'done' && item.verdict && item.verdict !== 'Complete'
				? ` · ${item.verdict}`
				: ''}
		</span>
	);
}

/**
 * Import: populate a knowledge base with documents. Drop files,
 * whole folders or zip archives onto the window; each one runs the
 * server's import lifecycle (extract, split, embed, dedup by
 * content hash - an unchanged re-import is skipped, a changed one
 * reconciled) and the queue shows what happened to each file.
 */
export default function ImportApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const notify = useOS((s) => s.notify);
	const theme = useMemo(
		() => formTheme(settings.theme === 'light' ? 'light' : 'dark'),
		[settings.theme]
	);

	// The preselected KB: the one the opener handed us, the session
	// default, or the first KB; `||` because the defaults are empty
	// strings, not nullish.
	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);
	const [items, setItems] = useState([]);
	const [dragOver, setDragOver] = useState(false);
	const [running, setRunning] = useState(false);
	const [error, setError] = useState(null);

	const fileInput = useRef(null);
	const folderInput = useRef(null);
	// set while an import loop runs; "Clear" flips it so the loop
	// stops between files
	const loopAlive = useRef(false);
	// the latest items, so the loop sees status changes
	const itemsRef = useRef(items);
	itemsRef.current = items;

	const patch = (
		id,
		fields
	) => setItems((rows) => rows.map((r) =>
		r.id === id ? { ...r, ...fields } : r
	));

	const add = async (
		collector
	) => {
		setError(null);
		try {
			const collected = await collector;
			if( collected.length === 0 ) {
				return;
			}
			setItems((rows) => [
				...rows,
				...collected.map(({ file, path }) => ({
					id: `imp-${itemSeq++}`,
					name: file.name,
					path,
					size: file.size,
					modified: file.lastModified
						? Math.round(file.lastModified / 1000)
						: null,
					file,
					status: 'queued',
					action: null,
					message: null,
					chunks: null,
					verdict: null,
				})),
			]);
		} catch( e ) {
			setError(e.message);
		}
	};

	const onDrop = (
		e
	) => {
		e.preventDefault();
		setDragOver(false);
		if( running ) {
			return;
		}
		add(collectDropped(e.dataTransfer));
	};

	/** The folder-derived tags for a queue item's path. */
	const tagsFor = (
		path
	) => path
		.split('/')
		.slice(0, -1)
		.filter((seg) => seg && !seg.startsWith('.'))
		.join(',');

	const start = async () => {
		const queue = itemsRef.current.filter(
			(r) => r.status === 'queued'
		);
		if( queue.length === 0 || !kb ) {
			return;
		}
		setError(null);
		setRunning(true);
		loopAlive.current = true;

		let done = 0;
		const totals = { ingested: 0, reconciled: 0, skipped: 0, failed: 0 };

		for( const item of queue ) {
			if( !loopAlive.current ) {
				break;
			}
			patch(item.id, { status: 'uploading' });
			try {
				if( demo ) {
					// simulate the server's lifecycle in demo mode
					await new Promise((r) => setTimeout(r, 250));
					const action = item.action ?? 'ingested';
					patch(item.id, {
						status: 'done',
						action,
						chunks: 1 + Math.floor(Math.random() * 40),
						verdict: 'Complete',
					});
					totals[action] = (totals[action] ?? 0) + 1;
				} else {
					const r = await api.importDocument(kb, {
						file: item.file,
						tags: tagsFor(item.path),
						modified: item.modified,
					});
					patch(item.id, {
						status: 'done',
						action: r.action,
						chunks: r.chunks,
						verdict: r.status,
						message: r.reason ?? null,
					});
					totals[r.action] = (totals[r.action] ?? 0) + 1;
				}
			} catch( e ) {
				patch(item.id, {
					status: 'failed',
					message: e.message,
				});
				totals.failed += 1;
			}
			done += 1;
			// yield so the progress bar and badges paint
			await new Promise((r) => setTimeout(r, 0));
		}

		setRunning(false);
		loopAlive.current = false;
		const summary = Object.entries(totals)
			.filter(([, n]) => n > 0)
			.map(([k, n]) => `${n} ${k}`)
			.join(', ');
		notify(
			'Import finished',
			`${done} file${done === 1 ? '' : 's'} into ${kb}: ${summary || 'nothing imported'}.`
		);
	};

	const clearDone = () => setItems(
		(rows) => rows.filter((r) => r.status === 'queued' || r.status === 'uploading')
	);

	const clearAll = () => {
		if( running ) {
			return;
		}
		setItems([]);
	};

	const queued = items.filter((r) => r.status === 'queued').length;
	const done = items.filter(
		(r) => r.status === 'done' || r.status === 'failed'
	).length;

	return (
		<ThemeProvider theme={theme}>
			<div className="import">

				<div className="import-head">
					<Select
						size="small"
						value={kb}
						onChange={(e) => setKb(e.target.value)}
						renderValue={(v) => v || 'Knowledge base'}
						MenuProps={{
							sx: {
								'& .MuiMenu-paper, & .MuiPopover-paper': {
									background: 'var(--panel-solid)',
									border: '1px solid var(--border)',
								},
							},
						}}
					>
						{(kbs ?? []).map((k) => (
							<MenuItem key={k.name} value={k.name}>{k.name}</MenuItem>
						))}
					</Select>
					<span className="import-hint">
						Files are extracted, split and embedded into the
						selected knowledge base; re-importing an unchanged
						file is skipped.
					</span>
				</div>

				<div
					className={
						'import-drop' + (dragOver ? ' import-drop-over' : '')
					}
					onDragOver={(e) => {
						e.preventDefault();
						setDragOver(true);
					}}
					onDragLeave={() => setDragOver(false)}
					onDrop={onDrop}
				>
					<UploadIcon fontSize="inherit" />
					<div>Drop files, folders or .zip archives here</div>
					<div className="import-drop-buttons">
						<Button
							size="small"
							startIcon={<FileIcon />}
							onClick={() => fileInput.current?.click()}
							disabled={running}
						>
							Files…
						</Button>
						<Button
							size="small"
							startIcon={<FolderIcon />}
							onClick={() => folderInput.current?.click()}
							disabled={running}
						>
							Folder…
						</Button>
					</div>
					<input
						ref={fileInput}
						type="file"
						multiple
						hidden
						onChange={(e) => {
							add(collectPicked(e.target.files));
							e.target.value = '';
						}}
					/>
					<input
						ref={folderInput}
						type="file"
						webkitdirectory=""
						multiple
						hidden
						onChange={(e) => {
							add(collectPicked(e.target.files));
							e.target.value = '';
						}}
					/>
				</div>

				{error && (
					<div className="import-error">{error}</div>
				)}

				{items.length > 0 && (
					<>
						<div className="import-progress">
							{running && (
								<LinearProgress
									variant="determinate"
									value={(done / items.length) * 100}
								/>
							)}
							<span>
								{done}/{items.length} done
								{queued > 0 ? ` · ${queued} queued` : ''}
							</span>
						</div>

						<div className="import-queue">
							{items.map((item) => (
								<div key={item.id} className="import-row">
									<span className="import-row-path" title={item.path}>
										{item.path}
									</span>
									<span className="import-row-size">
										{fmtSize(item.size)}
									</span>
									<StatusBadge item={item} />
									{(item.status === 'queued' || item.status === 'failed') && (
										<button
											className="import-row-remove"
											title="Remove"
											onClick={() => setItems(
												(rows) => rows.filter((r) => r.id !== item.id)
											)}
										>
											<ClearIcon fontSize="inherit" />
										</button>
									)}
								</div>
							))}
						</div>

						<div className="import-actions">
							<Button
								size="small"
								onClick={clearDone}
								disabled={running || done === 0}
							>
								Clear finished
							</Button>
							<Button
								size="small"
								onClick={clearAll}
								disabled={running || items.length === 0}
							>
								Clear all
							</Button>
							<Button
								size="small"
								variant="contained"
								startIcon={
									running
										? <CircularProgress size={14} />
										: <UploadIcon />
								}
								onClick={start}
								disabled={running || queued === 0 || !kb}
							>
								{running
									? 'Importing…'
									: `Import ${queued} file${queued === 1 ? '' : 's'}`}
							</Button>
						</div>
					</>
				)}

			</div>
		</ThemeProvider>
	);

}