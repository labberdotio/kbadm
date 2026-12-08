//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useMemo, useRef, useState } from 'react';
import { Storage as StorageIcon } from '@mui/icons-material';
import { useOS } from '../store/os';
import { APPS, APP_ORDER } from '../apps/registry';
import IconTile from './IconTile';

/**
 * The launcher: a spotlight-style overlay (Ctrl+Space or the menu bar
 * search) that finds apps and knowledge bases. Enter opens the top
 * hit; a knowledge base opens in the Files app.
 */
export default function Launcher() {

	const open = useOS((s) => s.launcherOpen);
	const setOpen = useOS((s) => s.setLauncherOpen);
	const kbs = useOS((s) => s.kbs);
	const openWindow = useOS((s) => s.openWindow);

	const [query, setQuery] = useState('');
	const [index, setIndex] = useState(0);
	const inputRef = useRef(null);

	useEffect(() => {
		if( open ) {
			setQuery('');
			setIndex(0);
			setTimeout(() => inputRef.current?.focus(), 0);
		}
	}, [open]);

	const hits = useMemo(() => {
		const q = query.trim().toLowerCase();
		const items = [
			...APP_ORDER.map((appId) => ({
				kind: 'app',
				id: appId,
				label: APPS[appId].label,
				hint: 'App',
				icon: APPS[appId].icon,
			})),
			...kbs.map((kb) => ({
				kind: 'kb',
				id: kb.name,
				label: kb.name,
				hint: `Knowledge base · ${kb.vectorstore ?? ''}`,
				icon: { glyph: <StorageIcon fontSize="inherit" />, tone: 'drive' },
			})),
		];
		if( !q ) {
			return items;
		}
		return items.filter(
			(i) => i.label.toLowerCase().includes(q) || i.hint.toLowerCase().includes(q)
		);
	}, [query, kbs]);

	useEffect(() => {
		setIndex(0);
	}, [query]);

	if( !open ) {
		return null;
	}

	const activate = (hit) => {
		if( !hit ) {
			return;
		}
		setOpen(false);
		if( hit.kind === 'app' ) {
			openWindow(hit.id);
		} else {
			openWindow('files', { kb: hit.id, key: hit.id });
		}
	};

	const onKeyDown = (e) => {
		if( e.key === 'ArrowDown' ) {
			e.preventDefault();
			setIndex((i) => Math.min(hits.length - 1, i + 1));
		} else if( e.key === 'ArrowUp' ) {
			e.preventDefault();
			setIndex((i) => Math.max(0, i - 1));
		} else if( e.key === 'Enter' ) {
			e.preventDefault();
			activate(hits[index]);
		}
	};

	return (
		<div className="launcher-scrim" onClick={() => setOpen(false)}>
			<div className="launcher" onClick={(e) => e.stopPropagation()}>
				<input
					ref={inputRef}
					className="launcher-input"
					placeholder="Search apps and knowledge bases…"
					value={query}
					onChange={(e) => setQuery(e.target.value)}
					onKeyDown={onKeyDown}
				/>
				<div className="launcher-list">
					{hits.length === 0 && (
						<div className="launcher-empty">Nothing found</div>
					)}
					{hits.map((hit, i) => (
						<button
							key={`${hit.kind}:${hit.id}`}
							className={`launcher-hit ${i === index ? 'active' : ''}`}
							onMouseEnter={() => setIndex(i)}
							onClick={() => activate(hit)}
						>
							<IconTile icon={hit.icon} size="small" />
							<span className="launcher-hit-label">{hit.label}</span>
							<span className="launcher-hit-hint">{hit.hint}</span>
						</button>
					))}
				</div>
			</div>
		</div>
	);

}