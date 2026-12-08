//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useCallback, useEffect, useState } from 'react';
import { Storage as StorageIcon } from '@mui/icons-material';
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

/**
 * Files: knowledge bases as drives in the sidebar, their documents in
 * a Finder-style grid. Double-click a document to open it in Notes.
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
	const notify = useOS((s) => s.notify);
	const openWindow = useOS((s) => s.openWindow);
	const patchWindow = useOS((s) => s.patchWindow);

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

	const load = useCallback(() => {
		if( !kb ) {
			return;
		}
		setLoading(true);
		setError(null);
		const request = demo
			? Promise.resolve(demoDocuments[kb] ?? [])
			: api.listDocuments(kb);
		request
			.then((list) => {
				const all = list ?? [];
				setDocs(
					documentIds
						? all.filter((d) => documentIds.includes(d.id))
						: all
				);
				patchWindow(win.id, {
					title: documentIds
						? `Files — ${kb} · cited`
						: `Files — ${kb}`,
				});
			})
			.catch((e) => {
				setDocs([]);
				setError(e.message);
			})
			.finally(() => setLoading(false));
	}, [kb, demo, documentIds, win.id, patchWindow]);

	useEffect(load, [load]);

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

	const docMenuItems = () => {
		if( !menu ) {
			return [];
		}
		return [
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
			{
				label: `Ask ${kb}`,
				action: ask,
			},
			{
				label: 'Delete',
				action: removeDoc,
			},
		];
	};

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
						}}
					>
						<StorageIcon className="files-kb-icon" fontSize="small" />
						<span className="files-kb-name">{k.name}</span>
					</button>
				))}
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
					<button onClick={ask} disabled={!kb}>
						Ask {kb ?? ''}
					</button>
				</div>
				<div className="files-grid">
					{error && (
						<div className="files-error">{error}</div>
					)}
					{!error && docs === null && (
						<div className="files-empty">Loading documents…</div>
					)}
					{!error && docs?.length === 0 && (
						<div className="files-empty">
							{documentIds
								? 'None of the cited documents are listed any more.'
								: kb
									? `${kb} has no documents yet.`
									: 'Pick a knowledge base.'}
						</div>
					)}
					{docs?.map((doc) => (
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
				<div className="files-footer">
					{docs ? `${docs.length} items` : ''}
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