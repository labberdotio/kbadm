//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useMemo, useSyncExternalStore } from 'react';
import {
	Delete as ClearIcon,
	Close as CancelIcon,
	Replay as RetryIcon,
} from '@mui/icons-material';
import {
	Button,
	CircularProgress,
	LinearProgress,
} from '@mui/material';
import {
	getJobs,
	subscribeJobs,
	isTerminal,
	cancelJob,
	cancelAll,
	retryJob,
	clearFinished,
} from '../jobs/runner';
import { useOS } from '../store/os';

/** The badge for one job's current state. */
function JobBadge(
	{ job }
) {
	if( job.status === 'queued' ) {
		return <span className="import-status import-status-queued">queued</span>;
	}
	if( job.status === 'rendering' ) {
		return (
			<span className="import-status import-status-uploading">
				<CircularProgress size={10} />
				{job.pages != null && job.page != null
					? `rendering page ${job.page}/${job.pages}`
					: 'rendering'}
			</span>
		);
	}
	if( job.status === 'uploading' ) {
		return (
			<span className="import-status import-status-uploading">
				<CircularProgress size={10} /> scanning
			</span>
		);
	}
	if( job.status === 'failed' ) {
		return (
			<span
				className="import-status import-status-failed"
				title={job.message}
			>
				failed
			</span>
		);
	}
	if( job.status === 'interrupted' ) {
		return (
			<span
				className="import-status import-status-failed"
				title={job.message}
			>
				interrupted
			</span>
		);
	}
	if( job.status === 'skipped' ) {
		return (
			<span
				className="import-status import-status-skipped"
				title={job.message}
			>
				skipped
			</span>
		);
	}
	if( job.status === 'cancelled' ) {
		return (
			<span
				className="import-status import-status-queued"
				title={job.message}
			>
				cancelled
			</span>
		);
	}
	return (
		<span className="import-status">
			scanned
			{job.pages != null ? ` · ${job.pages} page${job.pages === 1 ? '' : 's'}` : ''}
			{job.chunks != null ? ` · ${job.chunks} chunks` : ''}
		</span>
	);
}

/**
 * Jobs: the running and finished background work of the OS, led by
 * scans. The registry lives at module level, so jobs keep running
 * and stay listed while this window is closed; the history is
 * persisted in the browser's local store, so closing the window -
 * or reloading the page - does not lose track of what was done,
 * what failed and why.
 */
export default function JobsApp() {

	const settings = useOS((s) => s.settings);

	const jobs = useSyncExternalStore(
		subscribeJobs,
		getJobs
	);

	const runningCount = jobs.filter(
		(j) => !isTerminal(j.status)
	).length;
	const finishedCount = jobs.length - runningCount;
	const failed = jobs.filter(
		(j) => j.status === 'failed' || j.status === 'interrupted'
	).length;

	const progress = useMemo(() => {
		const active = jobs.filter((j) => !isTerminal(j.status));
		if( active.length === 0 ) {
			return null;
		}
		const doneCount = jobs.length - active.length;
		return {
			value: (doneCount / jobs.length) * 100,
			label:
				`${active.length} job${active.length === 1 ? '' : 's'} running`
				+ ` · ${finishedCount} finished`,
		};
	}, [jobs]);

	return (
		<div className="import">

			<div className="import-head">
				<span className="import-hint">
					Background work keeps running while its window is
					closed. Scans are tracked here from queue to result,
					and the history survives a reload.
				</span>
			</div>

			{jobs.length === 0 && (
				<div className="import-drop">
					<div>No jobs yet</div>
					<div className="import-hint">
						Queue scans in the Scan app and they show up here.
					</div>
				</div>
			)}

			{jobs.length > 0 && (
				<>
					{progress && (
						<div className="import-progress">
							<LinearProgress
								variant="determinate"
								value={progress.value}
							/>
							<span>{progress.label}</span>
						</div>
					)}

					<div className="import-queue">
						{jobs.map((job) => (
							<div key={job.id} className="import-row">
								<span
									className="import-row-path"
									title={`${job.name} → ${job.kb}`}
								>
									{job.name}
								</span>
								<span className="import-row-size">
									{job.kind === 'pdf'
										? job.pages != null
											? `${job.pages} pages`
											: 'PDF'
										: 'image'}
									{' → '}{job.kb}
								</span>
								<JobBadge job={job} />
								{!isTerminal(job.status) && (
									<button
										className="import-row-remove"
										title="Cancel"
										onClick={() => cancelJob(job.id)}
									>
										<CancelIcon fontSize="inherit" />
									</button>
								)}
								{(job.status === 'failed'
									|| job.status === 'cancelled'
									|| job.status === 'skipped'
									|| job.status === 'interrupted') && (
									<button
										className="import-row-remove"
										title="Retry"
										disabled={!job.file}
										onClick={() => retryJob(job.id)}
									>
										<RetryIcon fontSize="inherit" />
									</button>
								)}
								{job.message && isTerminal(job.status) && (
									<div className="import-row-msg">
										{job.message}
									</div>
								)}
							</div>
						))}
					</div>

					<div className="import-actions">
						<span className="import-hint">
							{finishedCount} finished
							{failed > 0 ? ` · ${failed} failed` : ''}
						</span>
						<Button
							size="small"
							onClick={cancelAll}
							disabled={runningCount === 0}
						>
							Cancel all
						</Button>
						<Button
							size="small"
							startIcon={<ClearIcon />}
							onClick={clearFinished}
							disabled={finishedCount === 0}
						>
							Clear finished
						</Button>
					</div>
				</>
			)}

		</div>
	);

}