//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useMemo } from 'react';
import { useOS } from '../store/os';

/**
 * Group citation records ({ documentId, documentName, excerpt, ... })
 * into one entry per distinct document, holding the chunks matched
 * from it, best-ranked first (retrieval order).
 */
function groupDocuments(
	sources
) {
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
}

/* The chip row itself, shared by the strip and the part renderer. */
function CitationChips(
	{
		documents,
		kb,
	}
) {

	const openWindow = useOS((s) => s.openWindow);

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
		<>
			<span className="citations-label">Sources</span>
			{documents.map((doc) => (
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
		</>
	);

}

/**
 * The source-document parts of one answer's citation records (the
 * /sources endpoint's { documentId, documentName, excerpt } shape),
 * so a restored thread carries its citations in the messages the
 * same way a streamed answer does.
 *
 * @param sources the citation records of one assistant message
 * @return the matching x-chat source-document parts
 */
export function citationParts(
	sources
) {
	return (sources ?? [])
		.filter((s) => s && (s.documentId || s.documentName))
		.map((s) => ({
			type: 'source-document',
			sourceId: s.documentId || s.documentName,
			title: s.documentName || 'source',
			text: s.excerpt ?? '',
		}));
}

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

	// One entry per distinct document, holding the chunks matched
	// from it, best-ranked first (retrieval order).
	const documents = useMemo(() => groupDocuments(sources), [sources]);

	if( documents.length === 0 ) {
		return null;
	}

	return (
		<div className="citations">
			<CitationChips documents={documents} kb={kb} />
		</div>
	);

}

/**
 * The @mui/x-chat part renderer for the assistant's source-document
 * parts: the MUI X chat apps carry the retrieval's citations in the
 * answer's message itself (the adapter turns each sources event
 * record into a source-document part), and this renderer draws them
 * as the chip row under the answer's text. The row is rendered once,
 * from the message's first source-document part; the sibling parts
 * render nothing, so the chips appear as a single strip inside the
 * bubble. The renderer is a plain function (no hooks) - ChatBox calls
 * it while rendering the message - so it reads the window opener from
 * the store's snapshot instead of subscribing.
 *
 * @param kb the knowledge base the chips open their documents in
 * @return a part renderer for the 'source-document' part type
 */
export function citationPartRenderer(
	kb
) {
	return function SourceDocumentPartRenderer(
		{
			part,
			message,
			index,
		}
	) {
		const parts = message?.parts ?? [];
		const first = parts.findIndex((p) => p.type === 'source-document');
		// only the first source-document part draws the row
		if( first < 0 || index !== first ) {
			return null;
		}
		const documents = groupDocuments(
			parts
				.filter((p) => p.type === 'source-document')
				.map((p) => ({
					documentId: p.sourceId,
					documentName: p.title,
					excerpt: p.text,
				}))
		);
		if( documents.length === 0 ) {
			return null;
		}
		return (
			<div className="citations citations-bubble">
				<CitationChips documents={documents} kb={kb} />
			</div>
		);
		// part is intentionally unused: the row aggregates every
		// source-document part of the message, not just this one
	};

}