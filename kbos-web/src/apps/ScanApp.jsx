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
	CircularProgress,
	LinearProgress,
} from '@mui/material';
import * as pdfjs from 'pdfjs-dist';
import pdfWorker from 'pdfjs-dist/build/pdf.worker.min.mjs?url';
import { useOS } from '../store/os';
import { api } from '../api/client';

pdfjs.GlobalWorkerOptions.workerSrc = pdfWorker;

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
// scanned when it is a PDF, which is rendered to page images first.
const IMAGE_TYPES = /^image\/(png|jpe?g|webp|gif|bmp|tiff?)$/i;
const PDF_TYPES = /^application\/pdf$/i;

/**
 * Render one PDF page of an open document to a PNG blob on an
 * offscreen canvas. The page is rasterized at a fixed DPI so
 * tables and figures keep their detail; that is the point of
 * scanning a PDF: the model reads the page image, not the
 * document's text layer.
 */
async function renderPdfPage(
	doc,
	pageNumber,
	scale = 2.5
) {
	const page = await doc.getPage(pageNumber);
	const viewport = page.getViewport({ scale });
	const canvas = document.createElement('canvas');
	canvas.width = Math.floor(viewport.width);
	canvas.height = Math.floor(viewport.height);
	const ctx = canvas.getContext('2d');
	await page.render({
		canvasContext: ctx,
		viewport,
	}).promise;
	return await new Promise((res, rej) =>
		canvas.toBlob(
			(blob) => (blob ? res(blob) : rej(new Error('page render failed'))),
			'image/png'
		)
	);

}

/**
 * Flatten dropped/picked files into queue items. Images join the
 * queue as-is; PDFs are left as single items that the scan loop
 * renders page by page, so a 40-page bill never blocks the UI
 * while it is unpacked.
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
		chunks: null,
		verdict: null,
		pages: null,
	}));
}

/** The badge for one queue item's current state. */
function StatusBadge(
	{ item }
) {
	if( item.status === 'queued' ) {
		return <span className="import-status import-status-queued">queued</span>;
	}
	if( item.status === 'rendering' ) {
		return (
			<span className="import-status import-status-uploading">
				<CircularProgress size={10} />
				{item.pages != null && item.page != null
					? `rendering page ${item.page}/${item.pages}`
					: 'rendering'}
			</span>
		);
	}
	if( item.status === 'uploading' ) {
		return (
			<span className="import-status import-status-uploading">
				<CircularProgress size={10} /> scanning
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
	if( item.status === 'skipped' ) {
		return (
			<span
				className="import-status import-status-queued"
				title={item.message}
			>
				skipped
			</span>
		);
	}
	return (
		<span className={`import-status import-status-${item.action ?? 'done'}`}>
			scanned
			{item.pages != null ? ` · ${item.pages} page${item.pages === 1 ? '' : 's'}` : ''}
			{item.chunks != null ? ` · ${item.chunks} chunks` : ''}
			{item.verdict && item.verdict !== 'Complete'
				? ` · ${item.verdict}`
				: ''}
		</span>
	);
}

/**
 * Scan: turn photos and PDFs into knowledge-base documents. Each
 * image is transcribed by the knowledge base's vision model and
 * the transcription is saved through the full document lifecycle;
 * a PDF is rendered to page images in the browser first (tables
 * and figures survive the scan) and its pages post in one request,
 * which the server stitches into a single document named after
 * the PDF, so tables that span pages stay in one document.
 */
export default function ScanApp(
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
	// default, or the first KB.
	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);
	const [items, setItems] = useState([]);
	const [dragOver, setDragOver] = useState(false);
	const [running, setRunning] = useState(false);
	const [error, setError] = useState(null);

	const fileInput = useRef(null);
	// set while a scan loop runs; "Clear" flips it so the loop stops
	const loopAlive = useRef(false);
	const itemsRef = useRef(items);
	itemsRef.current = items;

	const patch = (
		id,
		fields
	) => setItems((rows) => rows.map((r) =>
		r.id === id ? { ...r, ...fields } : r
	));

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
		if( running ) {
			return;
		}
		add(e.dataTransfer.files ?? []);
	};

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
		const totals = { scanned: 0, failed: 0, skipped: 0 };
		const failures = [];

		for( const item of queue ) {
			if( !loopAlive.current ) {
				break;
			}

			// One POST per queue item: an image posts as itself, a
			// PDF renders its pages and posts them all in one
			// request, which the server transcribes in order and
			// stitches into a single document - tables that span
			// pages stay in one document.
			let parts = null;
			let docName = null;

			if( item.kind === 'image' ) {
				parts = [ item.file ];
				docName = item.name;
			} else if( item.kind === 'pdf' ) {
				patch(item.id, { status: 'rendering' });
				try {
					const data = new Uint8Array(await item.file.arrayBuffer());
					const task = pdfjs.getDocument({ data });
					const doc = await task.promise;
					try {
						const base = item.name.replace(/\.pdf$/i, '');
						patch(item.id, { pages: doc.numPages });
						parts = [];
						for( let n = 1; n <= doc.numPages; n++ ) {
							if( !loopAlive.current ) {
								break;
							}
							patch(item.id, { page: n });
							const blob = await renderPdfPage(doc, n);
							parts.push(
								new File(
									[blob],
									`${base} p${n}.png`,
									{ type: 'image/png' }
								)
							);
						}
						docName = base;
					} finally {
						await task.destroy();
					}
				} catch( e ) {
					const reason = `PDF render failed: ${e.message}`;
					patch(item.id, {
						status: 'failed',
						message: reason,
					});
					failures.push({ name: item.name, reason });
					totals.failed += 1;
					done += 1;
					continue;
				}
				if( !loopAlive.current || parts.length === 0 ) {
					patch(item.id, {
						status: 'skipped',
						message: 'Scan cancelled before upload.',
					});
					totals.skipped += 1;
					done += 1;
					continue;
				}
			} else {
				patch(item.id, {
					status: 'skipped',
					message: 'Only images and PDFs can be scanned.',
				});
				totals.skipped += 1;
				done += 1;
				continue;
			}

			// One request carries every page; the item is done
			// when the stitched document comes back.
			let chunks = 0;
			let failure = null;
			patch(item.id, { status: 'uploading' });
			try {
				if( demo ) {
					// simulate the model call in demo mode
					await new Promise((r) => setTimeout(r, 400));
				} else {
					const r = await api.scanDocument(kb, {
						files: parts,
						name: docName,
					});
					chunks = r.chunks ?? 0;
				}
			} catch( e ) {
				failure = e.message;
			}

			if( failure ) {
				patch(item.id, {
					status: 'failed',
					message: failure,
				});
				failures.push({ name: item.name, reason: failure });
				totals.failed += 1;
			} else {
				patch(item.id, {
					status: 'done',
					action: 'scanned',
					chunks,
					verdict: 'Complete',
				});
				totals.scanned += 1;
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
			'Scan finished',
			`${done} file${done === 1 ? '' : 's'} into ${kb}: ${summary || 'nothing scanned'}.`
		);
		if( failures.length > 0 ) {
			// The badge alone is easy to miss; the reasons get
			// their own notification and show inline in the queue.
			notify(
				`${failures.length} scan${failures.length === 1 ? '' : 's'} failed`,
				failures
					.map((f) => `${f.name}: ${f.reason}`)
					.join('; ')
			);
		}
	};

	const clearDone = () => setItems(
		(rows) => rows.filter(
			(r) => r.status === 'queued' || r.status === 'rendering'
				|| r.status === 'uploading'
		)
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
			|| r.status === 'skipped'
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
						Images are transcribed by the vision model; PDFs
						are rendered to page images first and stitched
						into a single document, so tables and figures
						are preserved and pages that reference each
						other stay together.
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
							disabled={running}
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
									<span className="import-row-path" title={item.name}>
										{item.name}
									</span>
									<span className="import-row-size">
										{item.pages != null
											? `${item.pages} pages`
											: item.kind === 'pdf'
												? 'PDF'
												: item.kind === 'image'
													? 'image'
													: 'unsupported'}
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
									{((item.status === 'failed' || item.status === 'skipped')
										&& item.message) && (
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
										: <ScanIcon />
								}
								onClick={start}
								disabled={running || queued === 0 || !kb}
							>
								{running
									? 'Scanning…'
									: `Scan ${queued} file${queued === 1 ? '' : 's'}`}
							</Button>
						</div>
					</>
				)}

			</div>
		</ThemeProvider>
	);

}