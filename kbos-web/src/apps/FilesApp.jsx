//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useCallback, useEffect, useMemo, useState } from 'react';
import {
	Storage as StorageIcon,
	Search as SearchIcon,
	ViewModule as GridViewIcon,
	ViewList as ListViewIcon,
	Description as DocIcon,
	Label as TagIcon,
} from '@mui/icons-material';
import {
	createTheme,
	ThemeProvider,
	Table,
	TableHead,
	TableBody,
	TableRow,
	TableCell,
	TableSortLabel,
	TextField,
} from '@mui/material';
import { useOS } from '../store/os';
import { api } from '../api/client';
import { demoDocuments } from '../api/demo';
import ContextMenu from '../components/ContextMenu';

const STATUS_CLASS = {
	Complete: 'ok',
	Incomplete: 'warn',
	Inconsistent: 'warn',
	Failed: 'bad',
	Initial: 'muted',
};

// The list view's table rides an MUI theme matching the window
// chrome, in either palette; cssVariables keeps the tokens tweakable
// from CSS.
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

const LIST_COLUMNS = [
	{ id: 'name', label: 'Name', sortable: true },
	{ id: 'status', label: 'Status', sortable: true },
	{ id: 'chunks', label: 'Chunks', sortable: true },
	{ id: 'modified', label: 'Modified', sortable: true },
];

function formatSize(
	doc
) {
	// The document row carries chunk counts, not bytes; show the
	// chunk total the way Finder shows a size.
	return `${doc.total ?? doc.chunks ?? 0} chunks`;
}

function formatDate(
	value
) {
	if( !value ) {
		return '';
	}
	const d = new Date(value);
	return isNaN(d) ? '' : d.toLocaleDateString('en-US', {
		month: 'short',
		day: 'numeric',
		year: 'numeric',
	});
}

/** The sort comparator for the list view's columns. */
function compareDocs(
	a,
	b,
	key,
	dir
) {
	switch( key ) {
		case 'chunks':
			return ((a.total ?? a.chunks ?? 0) - (b.total ?? b.chunks ?? 0)) * dir;
		case 'modified':
			return String(a.modified ?? '').localeCompare(String(b.modified ?? '')) * dir;
		case 'status':
			return String(a.status ?? '').localeCompare(String(b.status ?? '')) * dir;
		default:
			return String(a.name ?? '').localeCompare(String(b.name ?? '')) * dir;
	}
}

/**
 * Files: knowledge bases as drives in the sidebar, their documents
 * either as a Finder-style icon grid or as a sortable MUI table with
 * a search field. Double-click a document to open it in Notes.
 * Opened with a documentIds list it becomes a citation view: only the
 * cited documents of the knowledge base are shown.
 */
export default function FilesApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const notify = useOS((s) => s.notify);
	const openWindow = useOS((s) => s.openWindow);
	const patchWindow = useOS((s) => s.patchWindow);
	// the table's MUI palette follows the OS light/dark switch live
	const theme = useMemo(
		() => tableTheme(settings.theme === 'light' ? 'light' : 'dark'),
		[settings.theme]
	);

	const [kb, setKb] = useState(win.props.kb ?? kbs[0]?.name ?? null);
	// Citation view: only these document ids are listed; picking
	// another knowledge base in the sidebar drops the filter.
	const [documentIds, setDocumentIds] = useState(
		Array.isArray(win.props.documentIds) && win.props.documentIds.length > 0
			? win.props.documentIds
			: null
	);
	const [docs, setDocs] = useState(null);
	const [error, setError] = useState(null);
	const [selected, setSelected] = useState(null);
	const [loading, setLoading] = useState(false);
	const [menu, setMenu] = useState(null);

	// view state: "grid" shows the icon tiles, "list" the table
	const [view, setView] = useState('grid');
	const [query, setQuery] = useState('');
	const [sortKey, setSortKey] = useState('name');
	const [sortDir, setSortDir] = useState(1);

	// the tags picked in the sidebar; a document matches when it
	// carries any of them, and the set is empty for "no filter".
	// Opened from a desktop tag folder, it starts filtered to that
	// tag's documents.
	const [tagFilter, setTagFilter] = useState(
		Array.isArray(win.props.tags) && win.props.tags.length > 0
			? win.props.tags
			: []
	);

	const load = useCallback(() => {
		if( !kb ) {
			return;
		}
		setLoading(true);
		setError(null);
		const request = demo
			? Promise.resolve(demoDocuments[kb] ?? [])
			: api.listDocuments(kb);
		// a launch tag shows up in the window title so the tag
		// folder view reads as such even with many windows open;
		// the title is the folder's own name - the KB, or the tag
		// - without the app's, which the menu bar already says
		const tagSuffix = Array.isArray(win.props.tags)
			&& win.props.tags.length > 0
			? win.props.tags.join('+')
			: '';
		request
			.then((list) => {
				const all = list ?? [];
				setDocs(
					documentIds
						? all.filter((d) => documentIds.includes(d.id))
						: all
				);
				patchWindow(win.id, {
					title: tagSuffix
						? `${kb} · ${tagSuffix}`
						: documentIds
							? `${kb} · cited`
							: kb ?? '',
				});
			})
			.catch((e) => {
				setDocs([]);
				setError(e.message);
			})
			.finally(() => setLoading(false));
	}, [kb, demo, documentIds, win.id, patchWindow]);

	useEffect(load, [load]);

	// the search result set: what the name search narrowed the
	// citation view's documents down to. The tags below are the ones
	// found in this set.
	const searched = useMemo(() => {
		const q = query.trim().toLowerCase();
		return q
			? (docs ?? []).filter((d) =>
					String(d.name ?? '').toLowerCase().includes(q))
			: (docs ?? []);
	}, [docs, query]);

	// tag -> document count over the searched set, most common first;
	// the sidebar shows these under the knowledge bases
	const tagCounts = useMemo(() => {
		const counts = new Map();
		searched.forEach((d) => {
			(d.tags ?? []).forEach((t) => {
				counts.set(t, (counts.get(t) ?? 0) + 1);
			});
		});
		return [...counts.entries()].sort((a, b) =>
			b[1] - a[1] || a[0].localeCompare(b[0]));
	}, [searched]);

	const toggleTag = (tag) => {
		setTagFilter((list) =>
			list.includes(tag)
				? list.filter((t) => t !== tag)
				: [...list, tag]);
	};

	// every tag found anywhere in the knowledge base's documents,
	// alphabetical: the document menu offers all of them, not just
	// the ones the current view happens to show
	const allTags = useMemo(() => {
		const set = new Set();
		(docs ?? []).forEach((d) => {
			(d.tags ?? []).forEach((t) => set.add(t));
		});
		return [...set].sort((a, b) => a.localeCompare(b));
	}, [docs]);

	// the visible rows: the searched set narrowed by the picked tags
	// (a document matches when it carries any of them), then sorted
	const rows = useMemo(() => {
		const list = tagFilter.length > 0
			? searched.filter((d) =>
					(d.tags ?? []).some((t) => tagFilter.includes(t)))
			: searched;
		return [...list].sort((a, b) => compareDocs(a, b, sortKey, sortDir));
	}, [searched, tagFilter, sortKey, sortDir]);

	const toggleSort = (key) => {
		if( sortKey === key ) {
			setSortDir(-sortDir);
		} else {
			setSortKey(key);
			setSortDir(1);
		}
	};

	const openDoc = (doc) => {
		openWindow('notes', {
			kb,
			id: doc.id,
			name: doc.name,
			key: `${kb}:${doc.id}`,
		});
	};

	const removeDoc = async () => {
		if( !selected ) {
			return;
		}
		try {
			if( demo ) {
				setDocs((list) => list.filter((d) => d.id !== selected.id));
				notify('Document deleted', `${selected.name} (demo)`);
			} else {
				await api.deleteDocument(kb, selected.id);
				notify('Document deleted', `${selected.name} was removed from ${kb}.`);
			}
			setSelected(null);
			load();
		} catch( e ) {
			notify('Delete failed', e.message);
		}
	};

	const ask = () => {
		openWindow('terminal', { kb, key: `chat:${kb ?? 'default'}` });
	};

	// Right-clicking a document selects it (like Finder) and opens a
	// menu with the actions that make sense for it. The placement and
	// viewport clamping live in ContextMenu.
	const showDocMenu = (e, doc) => {
		e.preventDefault();
		e.stopPropagation();
		setSelected(doc);
		setMenu({ doc, x: e.clientX, y: e.clientY });
	};

	const closeMenu = () => setMenu(null);

	// the menu's document, looked up fresh from the list so a tag
	// toggle updates the check marks while the menu stays open
	const menuDoc = menu
		? (docs ?? []).find((d) => d.id === menu.doc.id) ?? menu.doc
		: null;

	// Add or remove one tag on the menu's document: the local list
	// flips the check mark right away, and the new tag set is
	// persisted through the tags endpoint; a failure restores the
	// previous set.
	const toggleDocTag = async (tag) => {
		const doc = menuDoc;
		if( !doc ) {
			return;
		}
		const current = doc.tags ?? [];
		const next = current.includes(tag)
			? current.filter((t) => t !== tag)
			: [...current, tag];
		setDocs((list) => (list ?? []).map((d) =>
			d.id === doc.id ? { ...d, tags: next } : d));
		if( demo ) {
			return;
		}
		try {
			await api.setDocumentTags(kb, doc.id, next);
		} catch( e ) {
			notify('Tag update failed', e.message);
			setDocs((list) => (list ?? []).map((d) =>
				d.id === doc.id ? { ...d, tags: current } : d));
		}
	};

	const docMenuItems = () => {
		if( !menu ) {
			return [];
		}
		const items = [
			{
				label: 'Open',
				action: () => openDoc(menu.doc),
			},
			{
				label: 'New Window',
				action: () => openWindow('notes', {
					kb,
					id: menu.doc.id,
					name: menu.doc.name,
					key: `${kb}:${menu.doc.id}-${Date.now()}`,
				}),
			},
			// one window per document: opening it again refocuses
			// the existing Editor or Vmax window for it
			{
				label: 'Open in Editor',
				action: () => openWindow('editor', {
					kb,
					id: menu.doc.id,
					name: menu.doc.name,
					key: `editor:${kb}:${menu.doc.id}`,
				}),
			},
			{
				label: 'Open in Vmax',
				action: () => openWindow('vmax', {
					kb,
					id: menu.doc.id,
					name: menu.doc.name,
					key: `vmax:${kb}:${menu.doc.id}`,
				}),
			},
			{
				label: `Ask ${kb}`,
				action: ask,
			},
			{
				label: 'Delete',
				action: removeDoc,
			},
		];
		if( allTags.length > 0 ) {
			const docTags = menuDoc?.tags ?? [];
			items.push({ heading: true, label: 'Tags' });
			allTags.forEach((tag) => {
				items.push({
					label: tag,
					glyph: <TagIcon className="files-menu-tag-icon" fontSize="small" />,
					checked: docTags.includes(tag),
					keepOpen: true,
					action: () => toggleDocTag(tag),
				});
			});
		}
		return items;
	};

	const emptyNote = error
		? null
		: docs === null
			? 'Loading documents…'
			: (docs.length === 0)
				? (documentIds
						? 'None of the cited documents are listed any more.'
						: kb
							? `${kb} has no documents yet.`
							: 'Pick a knowledge base.')
				: (rows.length === 0)
					? (tagFilter.length > 0
							? 'No documents carry the selected tags.'
							: `No documents match “${query.trim()}”`)
					: null;

	return (
		<div className="app files">
			<div className="files-sidebar">
				<div className="files-sidebar-title">Knowledge bases</div>
				{kbs.map((k) => (
					<button
						key={k.name}
						className={`files-kb ${k.name === kb ? 'active' : ''}`}
						onClick={() => {
							setKb(k.name);
							setSelected(null);
							// switching knowledge bases leaves citation
							// view behind: its ids belong to the old kb
							setDocumentIds(null);
							// the tag filter belongs to the old kb's
							// document set too
							setTagFilter([]);
						}}
					>
						<StorageIcon className="files-kb-icon" fontSize="small" />
						<span className="files-kb-name">{k.name}</span>
					</button>
				))}
				{tagCounts.length > 0 && (
					<>
						<div className="files-sidebar-title files-tags-title">Tags</div>
						<div className="files-tags">
							{tagCounts.map(([tag, count]) => (
								<button
									key={tag}
									className={`files-tag ${tagFilter.includes(tag) ? 'active' : ''}`}
									onClick={() => toggleTag(tag)}
									title={
										tagFilter.includes(tag)
											? `Stop filtering by ${tag}`
											: `Show only documents tagged ${tag}`
									}
								>
									<TagIcon className="files-tag-icon" fontSize="small" />
									<span className="files-tag-name">{tag}</span>
									<span className="files-tag-count">{count}</span>
								</button>
							))}
						</div>
					</>
				)}
			</div>
			<div className="files-main">
				<div className="files-toolbar">
					<button
						disabled={!selected}
						onClick={() => selected && openDoc(selected)}
					>
						Open
					</button>
					<button disabled={!selected} onClick={removeDoc}>
						Delete
					</button>
					<button onClick={load} disabled={loading}>
						{loading ? 'Loading…' : 'Refresh'}
					</button>
					<span className="files-toolbar-spacer" />
					{view === 'list' && (
						<TextField
							className="files-search"
							size="small"
							placeholder="Search documents"
							value={query}
							onChange={(e) => setQuery(e.target.value)}
							onKeyDown={(e) => e.stopPropagation()}
							InputProps={{
								startAdornment: (
									<SearchIcon className="files-search-icon" fontSize="small" />
								),
							}}
						/>
					)}
					<span className="files-view-toggle">
						<button
							className={view === 'grid' ? 'active' : ''}
							title="Icon view"
							onClick={() => setView('grid')}
						>
							<GridViewIcon fontSize="small" />
						</button>
						<button
							className={view === 'list' ? 'active' : ''}
							title="List view"
							onClick={() => setView('list')}
						>
							<ListViewIcon fontSize="small" />
						</button>
					</span>
					<button onClick={ask} disabled={!kb}>
						Ask {kb ?? ''}
					</button>
				</div>
				{emptyNote && (
					<div className="files-empty">{emptyNote}</div>
				)}
				{error && (
					<div className="files-error">{error}</div>
				)}
				{view === 'grid' && (
					<div className="files-grid">
						{rows.map((doc) => (
							<div
								key={doc.id}
								className={`files-doc ${selected?.id === doc.id ? 'selected' : ''}`}
								onClick={() => setSelected(doc)}
								onDoubleClick={() => openDoc(doc)}
								onContextMenu={(e) => showDocMenu(e, doc)}
								title={doc.reason || doc.name}
							>
								<span className="files-doc-icon">📄</span>
								<span className="files-doc-name">{doc.name}</span>
								<span className="files-doc-meta">
									{formatSize(doc)}
									{doc.modified ? ` · ${formatDate(doc.modified)}` : ''}
								</span>
								{doc.status && (
									<span className={`files-doc-status ${STATUS_CLASS[doc.status] ?? 'muted'}`}>
										{doc.status}
									</span>
								)}
							</div>
						))}
					</div>
				)}
				{view === 'list' && (
					<div className="files-list">
						<ThemeProvider theme={theme}>
							<Table size="small" stickyHeader>
								<TableHead>
									<TableRow>
										{LIST_COLUMNS.map((col) => (
											<TableCell key={col.id}>
												<TableSortLabel
													active={sortKey === col.id}
													direction={
														sortKey === col.id && sortDir === -1
															? 'desc'
															: 'asc'
													}
													onClick={() => toggleSort(col.id)}
												>
													{col.label}
												</TableSortLabel>
											</TableCell>
										))}
									</TableRow>
								</TableHead>
								<TableBody>
									{rows.map((doc) => (
										<TableRow
											key={doc.id}
											hover
											className={`files-row ${selected?.id === doc.id ? 'selected' : ''}`}
											onClick={() => setSelected(doc)}
											onDoubleClick={() => openDoc(doc)}
											onContextMenu={(e) => showDocMenu(e, doc)}
											title={doc.reason || doc.name}
										>
											<TableCell>
												<span className="files-row-name">
													<DocIcon className="files-row-icon" fontSize="small" />
													{doc.name}
												</span>
											</TableCell>
											<TableCell>
												{doc.status ? (
													<span className={`files-doc-status ${STATUS_CLASS[doc.status] ?? 'muted'}`}>
														{doc.status}
													</span>
												) : ''}
											</TableCell>
											<TableCell>{doc.total ?? doc.chunks ?? 0}</TableCell>
											<TableCell>{formatDate(doc.modified)}</TableCell>
										</TableRow>
									))}
								</TableBody>
							</Table>
						</ThemeProvider>
					</div>
				)}
				<div className="files-footer">
					{docs
						? (rows.length !== docs.length)
							? `${rows.length} of ${docs.length} items`
							: `${docs.length} items`
						: ''}
					{demo ? ' · demo mode' : ''}
				</div>
			</div>

			{menu && (
				<ContextMenu
					x={menu.x}
					y={menu.y}
					title={menu.doc.name}
					items={docMenuItems()}
					onClose={closeMenu}
				/>
			)}
		</div>
	);

}