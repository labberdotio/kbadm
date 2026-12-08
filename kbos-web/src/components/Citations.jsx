//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useMemo } from 'react';
import { useOS } from '../store/os';

/**
 * The citation trail under an assistant answer: one chip per document
 * the retrieval matched, each naming how many chunks of it were
 * drawn on. A chip opens the document in Notes; "show all" opens a
 * Files window listing exactly the cited documents. Sources arrive
 * either from the live sources SSE event or the conversation's
 * /sources endpoint when restoring, both as
 * { documentId, documentName, chunkIndex, score, excerpt } records.
 */
export default function Citations(
	{
		sources,
		kb,
	}
) {

	const openWindow = useOS((s) => s.openWindow);

	// One entry per distinct document, holding the chunks matched
	// from it, best-ranked first (retrieval order).
	const documents = useMemo(() => {
		const byDoc = new Map();
		for( const source of sources ?? [] ) {
			const key = source.documentId || source.documentName || '?';
			if( !byDoc.has(key) ) {
				byDoc.set(key, {
					id: source.documentId,
					name: source.documentName || 'source',
					chunks: [],
				});
			}
			byDoc.get(key).chunks.push(source);
		}
		return [...byDoc.values()];
	}, [sources]);

	if( documents.length === 0 ) {
		return null;
	}

	const showAll = () => {
		openWindow('files', {
			kb,
			documentIds: documents.map((d) => d.id).filter(Boolean),
			key: `cited:${kb ?? 'default'}`,
		});
	};

	const openDoc = (doc) => {
		if( !doc.id ) {
			showAll();
			return;
		}
		openWindow('notes', {
			kb,
			id: doc.id,
			name: doc.name,
			key: `${kb}:${doc.id}`,
		});
	};

	return (
		<div className="citations">
			<span className="citations-label">Sources</span>
			{documents.map((doc, i) => (
				<button
					key={doc.id ?? doc.name}
					className="citation-chip"
					onClick={() => openDoc(doc)}
					title={
						doc.chunks
							.map(
								(c) =>
									(c.chunkIndex != null ? `[${c.chunkIndex}] ` : '') +
									(c.excerpt ?? '')
							)
							.join('\n\n')
							.slice(0, 600)
					}
				>
					<span className="citation-chip-icon">📄</span>
					{doc.name}
					{doc.chunks.length > 1 ? (
						<span className="citation-chip-count">
							×{doc.chunks.length}
						</span>
					) : null}
				</button>
			))}
			{documents.length > 1 ? (
				<button className="citation-all" onClick={showAll}>
					show all ({documents.length})
				</button>
			) : null}
		</div>
	);

}