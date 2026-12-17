//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.List;
import java.util.Map;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

/**
 * A VectorStore that remembers what it retrieved: every similarity
 * search delegates to the wrapped store untouched, then records each
 * found chunk - its document, its position in that document, its
 * score, and the head of its text - into a sink the chat service
 * stores alongside the answer. That is the citation trail: the chat
 * apps show which documents, and which parts of them, an answer was
 * grounded in.
 *
 * The unwrapping and query-prefix behaviour of the wrapped store is
 * inherited, so the recorded chunks are exactly the ones the RAG
 * advisor put into the prompt.
 *
 * @author john
 *
 */
public class RecordingVectorStore extends UnwrappingVectorStore {

	// The excerpt is only a teaser for the citation chip; the full
	// chunk text stays in the vector store.
	private static final int EXCERPT_LENGTH = 280;

	private final List<ChatSource> sink;

	/**
	 *
	 * @param delegate the vector store to search through
	 * @param queryPrefix the retrieval query prefix, or null
	 * @param sink the list the found chunks are recorded into; a
	 * synchronized list, as the search may run on another thread
	 * than the one reading the sink when the stream ends
	 */
	public RecordingVectorStore(
		VectorStore delegate,
		String queryPrefix,
		List<ChatSource> sink
	) {
		super(delegate, queryPrefix);
		this.sink = sink;
	}

	@Override
	public List<Document> similaritySearch(
		SearchRequest request
	) {
		List<Document> found = super.similaritySearch(request);
		for( Document document : found ) {
			this.sink.add(toSource(document));
		}
		return found;
	}

	/**
	 * Turn a retrieved chunk into its citation: the document identity
	 * and the chunk index come from the chunk metadata the document
	 * lifecycle stamps at ingestion (source, parent_document_id,
	 * chunk_index); a store without those keys records what it can.
	 *
	 * @param document the retrieved chunk
	 * @return the citation for the chunk
	 */
	protected static ChatSource toSource(
		Document document
	) {
		Map<String, Object> metadata = document.getMetadata();
		Object parent = metadata.get("parent_document_id");
		Object chunk = metadata.get("chunk_index");
		Object source = metadata.get("source");
		String text = document.getText();
		String excerpt = (text == null) ? null
			: (text.length() <= EXCERPT_LENGTH) ? text
			: text.substring(0, EXCERPT_LENGTH);
		return new ChatSource(
			null,
			(parent == null) ? null : parent.toString(),
			(source == null) ? null : source.toString(),
			(chunk instanceof Number) ? ((Number) chunk).intValue() : null,
			document.getScore(),
			excerpt
		);
	}

}