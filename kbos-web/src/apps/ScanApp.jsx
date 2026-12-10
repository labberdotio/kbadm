//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useMemo, useRef, useState } from 'react';
import {
	DocumentScanner as ScanIcon,
	InsertDriveFile as FileIcon,
	Delete as ClearIcon,
} from '@mui/icons-material';
import {
	createTheme,
	ThemeProvider,
	Select,
	MenuItem,
	Button,
} from '@mui/material';
import { useOS } from '../store/os';
import { enqueueScan } from '../jobs/runner';

// The form's MUI theme keeps an opaque paper, like the Import app,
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

// The image types the vision model reads; anything else is only
// scanned when it is a PDF, which the job runner renders to page
// images before posting.
const IMAGE_TYPES = /^image\/(png|jpe?g|webp|gif|bmp|tiff?)$/i;
const PDF_TYPES = /^application\/pdf$/i;

/**
 * Flatten dropped/picked files into queue items. Everything the
 * runner can work on (images and PDFs) is handed to it on Scan;
 * only the rows it refused stay in this list, so their reason
 * remains visible here.
 */
function collectFiles(
	fileList
) {
	return [ ...fileList ].map((file) => ({
		id: `scan-${itemSeq++}`,
		name: file.name,
		size: file.size,
		file,
		kind: PDF_TYPES.test(file.type) || /\.pdf$/i.test(file.name)
			? 'pdf'
			: (IMAGE_TYPES.test(file.type) ? 'image' : 'other'),
		status: 'queued',
		message: null,
	}));
}

/** The badge for one queue item's current state. */
function StatusBadge(
	{ item }
) {
	if( item.status === 'queued' ) {
		return <span className="import-status import-status-queued">queued</span>;
	}
	if( item.status === 'skipped' ) {
		return (
			<span
				className="import-status import-status-skipped"
				title={item.message}
			>
				skipped
			</span>
		);
	}
	return (
		<span className="import-status import-status-failed">
			{item.status}
		</span>
	);
}

/**
 * Scan: turn photos and PDFs into knowledge-base documents. Each
 * image is transcribed by the knowledge base's vision model and
 * the transcription is saved through the full document lifecycle;
 * a PDF is rendered to page images first and its pages post in one
 * request, which the server stitches into a single document named
 * after the PDF, so tables that span pages stay in one document.
 *
 * Scanning itself is a job: pressing Scan hands the files to the
 * job runner and the work continues in the Jobs app, even when
 * this window is closed - the queue here is just the staging area.
 */
export default function ScanApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const settings = useOS((s) => s.settings);
	const notify = useOS((s) => s.notify);
	const theme = useMemo(
		() => formTheme(settings.theme === 'light' ? 'light' : 'dark'),
		[settings.theme]
	);

	// The preselected KB: the one the opener handed us, the session
	// default, or the first KB.
	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);
	const [items, setItems] = useState([]);
	const [dragOver, setDragOver] = useState(false);
	const [error, setError] = useState(null);

	const fileInput = useRef(null);

	const add = (
		fileList
	) => {
		setError(null);
		const collected = collectFiles(fileList);
		if( collected.length === 0 ) {
			return;
		}
		setItems((rows) => [ ...rows, ...collected ]);
	};

	const onDrop = (
		e
	) => {
		e.preventDefault();
		setDragOver(false);
		add(e.dataTransfer.files ?? []);
	};

	// Hand every scannable item to the job runner; only the rows it
	// refused stay in the list, so their reason stays visible.
	const start = () => {
		const queue = items.filter(
			(r) => r.status === 'queued'
		);
		if( queue.length === 0 || !kb ) {
			return;
		}
		setError(null);

		const kept = [];
		let queued = 0;
		for( const item of queue ) {
			if( item.kind === 'image' || item.kind === 'pdf' ) {
				enqueueScan({
					kb,
					name: item.name,
					kind: item.kind,
					file: item.file,
				});
				queued += 1;
			} else {
				kept.push({
					...item,
					status: 'skipped',
					message: 'Only images and PDFs can be scanned.',
				});
			}
		}
		setItems((rows) => [
			...rows.filter((r) => r.status !== 'queued'),
			...kept,
		]);
		if( queued > 0 ) {
			notify(
				'Scans queued',
				`${queued} file${queued === 1 ? '' : 's'} into ${kb}. The Jobs app tracks them, and they keep running while this window is closed.`
			);
		}
	};

	const clearAll = () => setItems([]);

	const queued = items.filter((r) => r.status === 'queued').length;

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
						Images are transcribed by the vision model; PDFs
						are rendered to page images first and stitched
						into a single document, so tables and figures
						are preserved and pages that reference each
						other stay together. Scans run as jobs in the
						Jobs app.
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
					<ScanIcon fontSize="inherit" />
					<div>Drop images or PDFs here to scan them</div>
					<div className="import-drop-buttons">
						<Button
							size="small"
							startIcon={<FileIcon />}
							onClick={() => fileInput.current?.click()}
						>
							Files…
						</Button>
					</div>
					<input
						ref={fileInput}
						type="file"
						multiple
						hidden
						accept="image/*,application/pdf"
						onChange={(e) => {
							add(e.target.files ?? []);
							e.target.value = '';
						}}
					/>
				</div>

				{error && (
					<div className="import-error">{error}</div>
				)}

				{items.length > 0 && (
					<>
						<div className="import-queue">
							{items.map((item) => (
								<div key={item.id} className="import-row">
									<span className="import-row-path" title={item.name}>
										{item.name}
									</span>
									<span className="import-row-size">
										{item.kind === 'pdf'
											? 'PDF'
											: item.kind === 'image'
												? 'image'
												: 'unsupported'}
									</span>
									<StatusBadge item={item} />
									{(item.status === 'queued' || item.status === 'skipped') && (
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
									{item.status === 'skipped' && item.message && (
										<div className="import-row-msg">
											{item.message}
										</div>
									)}
								</div>
							))}
						</div>

						<div className="import-actions">
							<Button
								size="small"
								onClick={clearAll}
								disabled={items.length === 0}
							>
								Clear all
							</Button>
							<Button
								size="small"
								variant="contained"
								startIcon={<ScanIcon />}
								onClick={start}
								disabled={queued === 0 || !kb}
							>
								Scan {queued} file{queued === 1 ? '' : 's'}
							</Button>
						</div>
					</>
				)}

			</div>
		</ThemeProvider>
	);

}