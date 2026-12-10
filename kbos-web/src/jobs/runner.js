//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// The job runner: a module-level registry of background jobs that
// outlives the windows that started them. A scan enqueued here keeps
// running - and stays tracked - when the Scan window is closed or
// minimized, and the job history is persisted in localStorage like
// the OS settings, so a page reload does not lose the record either.
// A job that was still running when the page went away cannot
// continue (its request died with the page); on load those records
// come back as `interrupted` so the reason is visible and, while the
// file is still in memory, retryable.

import * as pdfjs from 'pdfjs-dist';
import pdfWorker from 'pdfjs-dist/build/pdf.worker.min.mjs?url';
import { api } from '../api/client';
import { useOS } from '../store/os';

pdfjs.GlobalWorkerOptions.workerSrc = pdfWorker;

const JOBS_KEY = 'kbos.jobs.v1';

// How many finished records the local store keeps; the newest ones
// win when the cap is reached.
const HISTORY_CAP = 100;

// The statuses a job will never leave again.
const TERMINAL = new Set([
	'done',
	'failed',
	'cancelled',
	'skipped',
	'interrupted',
]);

/** True when the job's status is final. */
export function isTerminal(
	status
) {
	return TERMINAL.has(status);
}

function loadJobs() {
	try {
		const rows = JSON.parse(localStorage.getItem(JOBS_KEY)) || [];
		return rows.map((j) => TERMINAL.has(j.status)
			? j
			: {
				...j,
				status: 'interrupted',
				message:
					'Interrupted: the page was reloaded while the job ran.',
				finishedAt: Date.now(),
			});
	} catch( e ) {
		return [];
	}
}

// ---- module state -------------------------------------------------
//
// The registry lives at module scope, not inside a React component,
// so it keeps working while no window shows it. `file` rides along
// on the in-memory record only; the persisted copy drops it.

let jobs = loadJobs();
const listeners = new Set();

// The id of the job the runner is working on right now, or null.
let running = null;

// Per-job liveness flags; cancelling flips one to false and the
// running loop notices at its next checkpoint.
const alive = new Map();

function persist() {
	try {
		localStorage.setItem(
			JOBS_KEY,
			JSON.stringify(
				jobs.slice(-HISTORY_CAP).map(({ file, ...rest }) => rest)
			)
		);
	} catch( e ) {
		// private browsing; keep the session-only history
	}
}

function emit() {
	persist();
	for( const fn of listeners ) {
		fn();
	}
}

function patchJob(
	id,
	fields
) {
	jobs = jobs.map((j) =>
		j.id === id ? { ...j, ...fields } : j
	);
	emit();
}

/** The current job records, oldest first. Stable between changes. */
export function getJobs() {
	return jobs;
}

/** Subscribe to registry changes; returns the unsubscribe function. */
export function subscribeJobs(
	fn
) {
	listeners.add(fn);
	return () => listeners.delete(fn);
}

// ---- PDF rendering --------------------------------------------------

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

// ---- the scan job ---------------------------------------------------

function failScan(
	job,
	reason
) {
	patchJob(job.id, {
		status: 'failed',
		message: reason,
		finishedAt: Date.now(),
	});
	useOS.getState().notify(
		'Scan failed',
		`${job.name}: ${reason}`
	);
}

/**
 * Run one scan job end to end: a PDF is rendered to page images
 * here (progress reported per page) and all pages post in a single
 * request, which the server transcribes in order and stitches into
 * one document; an image posts as itself.
 */
async function runScan(
	job
) {
	let parts = null;
	let docName = job.name;

	if( job.kind === 'image' ) {
		// an image posts as itself; the server transcribes and
		// saves it through the full document lifecycle
		parts = [ job.file ];
	} else if( job.kind === 'pdf' ) {
		patchJob(job.id, { status: 'rendering' });
		try {
			const data = new Uint8Array(await job.file.arrayBuffer());
			const task = pdfjs.getDocument({ data });
			const doc = await task.promise;
			try {
				const base = job.name.replace(/\.pdf$/i, '');
				patchJob(job.id, { pages: doc.numPages });
				parts = [];
				for( let n = 1; n <= doc.numPages; n++ ) {
					if( !alive.get(job.id) ) {
						break;
					}
					patchJob(job.id, { page: n });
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
			failScan(job, `PDF render failed: ${e.message}`);
			return;
		}
		// cancelled mid-render: the request never happens
		if( !alive.get(job.id) ) {
			return;
		}
		if( parts.length === 0 ) {
			patchJob(job.id, {
				status: 'skipped',
				message: 'No pages rendered.',
				finishedAt: Date.now(),
			});
			return;
		}
	}

	patchJob(job.id, { status: 'uploading' });
	let chunks = 0;
	try {
		if( useOS.getState().demo ) {
			// simulate the model call in demo mode
			await new Promise((r) => setTimeout(r, 400));
		} else {
			const r = await api.scanDocument(job.kb, {
				files: parts,
				name: docName,
			});
			chunks = r.chunks ?? 0;
		}
	} catch( e ) {
		if( !alive.get(job.id) ) {
			return;
		}
		failScan(job, e.message);
		return;
	}
	// cancelled while the request was in flight; its result is
	// dropped so the cancelled record stands
	if( !alive.get(job.id) ) {
		return;
	}

	patchJob(job.id, {
		status: 'done',
		chunks,
		message: null,
		finishedAt: Date.now(),
	});
	useOS.getState().notify(
		'Scan saved',
		`${job.name} into ${job.kb}: ${chunks} chunks.`
	);

}

// ---- the queue ------------------------------------------------------

// Work the queued jobs one at a time, in order; a running job
// blocks the rest until it lands.
function pump() {
	if( running !== null ) {
		return;
	}
	const next = jobs.find((j) => j.status === 'queued');
	if( !next ) {
		return;
	}
	running = next.id;
	alive.set(next.id, true);
	runScan(next).finally(() => {
		running = null;
		alive.delete(next.id);
		pump();
	});
}

/**
 * Enqueue one scan job and return its id. The record carries the
 * File for the session (retry needs it); the persisted copy does
 * not.
 */
export function enqueueScan(
	{
		kb,
		name,
		kind,
		file,
	}
) {
	const job = {
		id: `job-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
		type: 'scan',
		kb,
		name,
		kind,
		status: 'queued',
		page: null,
		pages: null,
		chunks: null,
		message: null,
		enqueuedAt: Date.now(),
		finishedAt: null,
		file,
	};
	jobs = [...jobs, job];
	emit();
	pump();
	return job.id;
}

/**
 * Cancel a queued or running job. A running job stops at its next
 * checkpoint - a request already in flight cannot be recalled, but
 * its result is dropped once it lands.
 */
export function cancelJob(
	id
) {
	const job = jobs.find((j) => j.id === id);
	if( !job || TERMINAL.has(job.status) ) {
		return;
	}
	if( id === running ) {
		alive.set(id, false);
	}
	patchJob(id, {
		status: 'cancelled',
		message: 'Cancelled.',
		finishedAt: Date.now(),
	});
}

/** Cancel every job that is not finished yet. */
export function cancelAll() {
	for( const j of jobs ) {
		if( !TERMINAL.has(j.status) ) {
			cancelJob(j.id);
		}
	}
}

/**
 * Re-queue a finished job. Only possible while its file is still
 * in memory (the same page session); a record that survived a page
 * reload lost the file and cannot be retried.
 */
export function retryJob(
	id
) {
	const job = jobs.find((j) => j.id === id);
	if( !job || !job.file ) {
		return false;
	}
	patchJob(id, {
		status: 'queued',
		message: null,
		page: null,
		chunks: null,
		finishedAt: null,
	});
	pump();
	return true;
}

/** Forget every finished job; the running ones stay. */
export function clearFinished() {
	jobs = jobs.filter((j) => !TERMINAL.has(j.status));
	emit();
}