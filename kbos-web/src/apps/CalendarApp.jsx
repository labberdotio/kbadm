//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useMemo, useState } from 'react';

import { useOS } from '../store/os';
import { api } from '../api/client';
import { demoDocuments } from '../api/demo';
import TitlebarPortal from '../components/TitlebarPortal';

const WEEKDAYS = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'];

const MONTHS = [
	'january', 'february', 'march', 'april', 'may', 'june',
	'july', 'august', 'september', 'october', 'november', 'december',
];

// macOS Calendar shows a handful of events per day cell before
// collapsing the rest into a "+N" line.
const MAX_PILLS = 4;

// Local-date key (YYYY-MM-DD) for a timestamp; documents are grouped
// by the day they were created or modified in the browser's zone.
function dayKey(date) {
	const y = date.getFullYear();
	const m = String(date.getMonth() + 1).padStart(2, '0');
	const d = String(date.getDate()).padStart(2, '0');
	return `${y}-${m}-${d}`;
}

// The Monday on or before the first of the month: the grid starts on
// the week containing day 1, like the macOS month view.
function gridStart(year, month) {
	const first = new Date(year, month, 1);
	const start = new Date(year, month, 1);
	start.setDate(1 - ((first.getDay() + 6) % 7));
	return start;
}

function sameDay(a, b) {
	return a.getFullYear() === b.getFullYear()
		&& a.getMonth() === b.getMonth()
		&& a.getDate() === b.getDate();
}

/**
 * Calendar: the knowledge base's documents on the days they were
 * created or modified, in a macOS Calendar month view. Each document
 * lands on its created day and, when it differs, on its modified day;
 * double-clicking a pill opens the document in Notes.
 */
export default function CalendarApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const openWindow = useOS((s) => s.openWindow);

	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);
	const today = useMemo(() => new Date(), []);
	const [cursor, setCursor] = useState(
		() => new Date(today.getFullYear(), today.getMonth(), 1)
	);
	const [docs, setDocs] = useState(null);
	const [error, setError] = useState(null);

	useEffect(() => {
		let live = true;
		setDocs(null);
		setError(null);
		if( !kb ) {
			setDocs([]);
			return () => { live = false; };
		}
		const request = demo
			? Promise.resolve(demoDocuments[kb] ?? [])
			: api.listDocuments(kb);
		request
			.then((list) => {
				if( live ) setDocs(list ?? []);
			})
			.catch((e) => {
				if( live ) setError(e.message);
			});
		return () => { live = false; };
	}, [kb, demo, win.id]);

	// day key -> events, created first then modified per document
	const events = useMemo(() => {
		const byDay = new Map();
		const push = (key, kind, doc) => {
			const list = byDay.get(key) ?? [];
			list.push({ kind, doc });
			byDay.set(key, list);
		};
		(docs ?? []).forEach((doc) => {
			const created = doc.created ? new Date(doc.created) : null;
			const modified = doc.modified ? new Date(doc.modified) : null;
			if( created ) push(dayKey(created), 'created', doc);
			if( modified && (!created || dayKey(modified) !== dayKey(created)) ) {
				push(dayKey(modified), 'modified', doc);
			}
		});
		return byDay;
	}, [docs]);

	const year = cursor.getFullYear();
	const month = cursor.getMonth();
	const start = gridStart(year, month);

	// whole weeks from the grid start until the week after the last
	// day of the month, so the grid always ends on a Sunday
	const weeks = [];
	const last = new Date(year, month + 1, 0);
	const end = new Date(last);
	while( end.getDay() !== 0 ) {
		end.setDate(end.getDate() + 1);
	}
	for( let d = new Date(start); d <= end; d.setDate(d.getDate() + 1) ) {
		const day = new Date(d);
		const week = weeks[weeks.length - 1];
		if( !week || week.length === 7 ) {
			weeks.push([day]);
		} else {
			week.push(day);
		}
	}

	const openDoc = (event) => {
		openWindow('notes', {
			kb,
			id: event.doc.id,
			name: event.doc.name,
			key: `${kb}:${event.doc.id}`,
		});
	};

	const shiftMonth = (delta) => {
		setCursor(new Date(year, month + delta, 1));
	};

	const goToday = () => {
		setCursor(new Date(today.getFullYear(), today.getMonth(), 1));
	};

	// The KB chooser rides in the window's title bar like the other
	// apps' pickers; the title bar is draggable, so the controls
	// swallow pointer and double-click.
	const stop = (e) => e.stopPropagation();

	return (
		<div className="app calendar">
			<TitlebarPortal winId={win.id}>
				<div className="titlebar-controls" onPointerDown={stop} onDoubleClick={stop}>
					<select
						className="calendar-kb"
						value={kb}
						onChange={(e) => setKb(e.target.value)}
						title="Knowledge base whose documents fill the calendar"
					>
						{kbs.map((k) => (
							<option key={k.name} value={k.name}>{k.name}</option>
						))}
					</select>
				</div>
			</TitlebarPortal>
			<div className="calendar-toolbar">
				<span className="calendar-title">
					{MONTHS[month]} <span className="calendar-year">{year}</span>
				</span>
				<span className="calendar-nav">
					<button
						className="calendar-nav-button"
						onClick={() => shiftMonth(-1)}
						title="Previous month"
					>
						‹
					</button>
					<button
						className="calendar-nav-button calendar-today"
						onClick={goToday}
						title="Jump to today"
					>
						Today
					</button>
					<button
						className="calendar-nav-button"
						onClick={() => shiftMonth(1)}
						title="Next month"
					>
						›
					</button>
				</span>
			</div>

			<div className="calendar-weekdays">
				{WEEKDAYS.map((d) => (
					<span key={d} className="calendar-weekday">{d}</span>
				))}
			</div>

			{error ? (
				<div className="calendar-error">{error}</div>
			) : docs === null ? (
				<div className="calendar-empty">loading…</div>
			) : (
				<div className="calendar-grid">
					{weeks.map((week, wi) => (
						<div key={wi} className="calendar-week">
							{week.map((day) => {
								const inMonth = day.getMonth() === month;
								const isToday = sameDay(day, today);
								const dayEvents = events.get(dayKey(day)) ?? [];
								const shown = dayEvents.slice(0, MAX_PILLS);
								const rest = dayEvents.length - shown.length;
								return (
									<div
										key={dayKey(day)}
										className={
											'calendar-day' +
											(inMonth ? '' : ' outside') +
											(isToday ? ' today' : '')
										}
									>
										<span className={
											'calendar-daynumber' +
											(isToday ? ' today' : '')
										}
										>
											{day.getDate()}
										</span>
										{shown.map((event, ei) => (
											<span
												key={`${event.doc.id}:${event.kind}:${ei}`}
												className={`calendar-pill ${event.kind}`}
												title={`${event.doc.name} (${event.kind})`}
												onDoubleClick={() => openDoc(event)}
											>
												<span className="calendar-pill-dot" />
												{event.doc.name}
											</span>
										))}
										{rest > 0 && (
											<span className="calendar-more">
												+{rest} more
											</span>
										)}
									</div>
								);
							})}
						</div>
					))}
				</div>
			)}

			<div className="calendar-legend">
				<span className="calendar-legend-item">
					<span className="calendar-pill-dot created" /> created
				</span>
				<span className="calendar-legend-item">
					<span className="calendar-pill-dot modified" /> modified
				</span>
				<span className="calendar-legend-note">
					double-click a document to open it in Notes
				</span>
			</div>
		</div>
	);

}