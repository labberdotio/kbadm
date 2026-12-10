//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

/**
 * The RAG advisor of a knowledge base: it searches the store and
 * augments the user prompt with the retrieved chunks, like Spring
 * AI's QuestionAnswerAdvisor, with two differences that matter
 * when the answer spans chunk boundaries — tables split across
 * chunks, sections continued past a page fold:
 *
 * 1. Neighbor expansion. Every matched chunk is joined with its
 * immediate siblings in its document (radius chunks before and
 * after), so the table header reaches the model together with
 * its rows instead of the rows arriving without their columns.
 * The siblings are fetched from the raw store with a filter on
 * the chunk's parent document, and they are not recorded as
 * citations — the matched chunks are, so the citation trail
 * stays the set of chunks the question actually found. Expansion
 * is best effort: a store that cannot serve the neighbor query,
 * or a chunk without the lifecycle metadata, simply keeps the
 * matched chunks. The radius and the total chunk budget are
 * per-knowledge-base config knobs (neighborExpansion,
 * neighborBudget); see ChatService.
 *
 * 2. Labels. Every chunk in the context carries a one-line label
 * with its document, its position in that document, and whether
 * it matched the question directly or was injected as surrounding
 * context, so the model knows what it is looking at — and the
 * documents stay attributable when several of them are in the
 * context at once.
 *
 * @author john
 *
 */
public class NeighborRagAdvisor implements BaseAdvisor {

	private static final PromptTemplate PROMPT_TEMPLATE = new PromptTemplate(
		"""
			{query}

			Context information is below, surrounded by ---------------------

			---------------------
			{question_answer_context}
			---------------------

			Given the context and provided history information and not prior knowledge,
			reply to the user comment. If the answer is not in the context, inform
			the user that you can't answer the question. Context chunks are labeled
			with their document and chunk position; chunks labeled as surrounding
			context were not matched directly, they complete the chunks around them.
			"""
	);

	// A document whose chunk count the metadata does not say; enough
	// to cover any document this store has actually ingested.
	private static final int UNKNOWN_CHUNK_COUNT = 256;

	private final VectorStore searchStore;

	/**
	 * The store the neighbor chunks are fetched from: the raw store
	 * underneath the search store, so the injected siblings do not
	 * pass through (and are not recorded by) the search store's own
	 * decorations.
	 */
	private final VectorStore chunkSource;

	private final int topK;

	private final int neighborRadius;

	private final int neighborBudget;

	private int order = 0;

	/**
	 *
	 * @param searchStore the store the question searches; it unwraps
	 * the re-reading augmentation and prefixes the query, and may
	 * record what it finds
	 * @param chunkSource the raw store the neighbor chunks are fetched
	 * from, usually the store underneath the search store
	 * @param topK how many chunks the question matches
	 * @param neighborRadius how many chunks around each match to inject,
	 * 0 to disable the expansion
	 * @param neighborBudget the largest total number of chunks (matches
	 * and neighbors together) the context may hold
	 */
	public NeighborRagAdvisor(
		VectorStore searchStore,
		VectorStore chunkSource,
		int topK,
		int neighborRadius,
		int neighborBudget
	) {
		this.searchStore = searchStore;
		this.chunkSource = chunkSource;
		this.topK = topK;
		this.neighborRadius = neighborRadius;
		this.neighborBudget = neighborBudget;
	}

	@Override
	public ChatClientRequest before(
		ChatClientRequest chatClientRequest,
		AdvisorChain advisorChain
	) {
		String userText = chatClientRequest.prompt().getUserMessage().getText();

		List<Document> found = this.searchStore.similaritySearch(
			SearchRequest.builder().query(userText).topK(this.topK).build()
		);
		if( found == null ) {
			found = List.of();
		}

		List<Document> context = this.expand(
			found, ReReadingAdvisor.unwrap(userText)
		);

		String augmentedUserText = PROMPT_TEMPLATE.render(Map.of(
			"query", userText,
			"question_answer_context", this.render(context)
		));

		return chatClientRequest.mutate()
			.prompt(chatClientRequest.prompt().augmentUserMessage(augmentedUserText))
			.build();
	}

	@Override
	public ChatClientResponse after(
		ChatClientResponse chatClientResponse,
		AdvisorChain advisorChain
	) {
		return chatClientResponse;
	}

	/**
	 * Join each matched chunk with its siblings within the neighbor
	 * radius, up to the chunk budget. Each parent document is fetched
	 * once, no matter how many of its chunks matched, and every
	 * match's window is injected — a document can contribute several
	 * separated windows when several of its chunks matched.
	 *
	 * @param matched the chunks the question found, in similarity order
	 * @param query the plain question, to embed for the neighbor fetch
	 * @return the chunks to put in the context
	 */
	protected List<Document> expand(
		List<Document> matched,
		String query
	) {
		if( this.neighborRadius <= 0 || matched.isEmpty() ) {
			return matched;
		}

		// The matched chunks keep their similarity order; the
		// neighbors are spliced in around them.
		Map<String, Document> chunks = new LinkedHashMap<>();
		for( Document document : matched ) {
			chunks.put(document.getId(), document);
		}

		// Each document's chunks are fetched at most once, however
		// many of them matched.
		Map<String, List<Document>> fetched = new LinkedHashMap<>();

		for( Document hit : matched ) {
			if( chunks.size() >= this.neighborBudget ) {
				break;
			}
			String parent = string(hit.getMetadata(), "parent_document_id");
			if( parent == null ) {
				continue;
			}
			try {
				List<Document> siblings = fetched.computeIfAbsent(
					parent, p -> this.fetchDocument(hit, p, query)
				);
				if( siblings == null ) {
					continue;
				}
				this.injectWindow(chunks, hit, siblings);
			} catch( Exception e ) {
				// A store that cannot serve the neighbor query keeps
				// the matched chunks; expansion is best effort.
			}
		}

		return this.ordered(chunks.values());
	}

	/**
	 * Fetch every chunk of one document.
	 *
	 * @param hit a matched chunk of the document, for its chunk count
	 * @param parent the document's id
	 * @param query the plain question, to embed for the fetch
	 * @return the document's chunks, or null when the store returned
	 * none
	 */
	private List<Document> fetchDocument(
		Document hit,
		String parent,
		String query
	) {
		return this.chunkSource.similaritySearch(
			SearchRequest.builder()
				.query(query)
				.topK(chunkCount(hit))
				.filterExpression(
					new FilterExpressionBuilder()
						.eq("parent_document_id", parent)
						.build()
				)
				.build()
		);
	}

	/**
	 * Inject the chunks within the neighbor radius of the hit, marked
	 * as surrounding context, up to the chunk budget.
	 *
	 * @param chunks the context so far, by chunk id; extended in place
	 * @param hit the matched chunk whose window is injected
	 * @param siblings every chunk of the hit's document
	 */
	private void injectWindow(
		Map<String, Document> chunks,
		Document hit,
		List<Document> siblings
	) {
		int index = intOf(hit.getMetadata(), "chunk_index", -1);
		for( Document sibling : siblings ) {
			if( chunks.size() >= this.neighborBudget ) {
				return;
			}
			if( chunks.containsKey(sibling.getId()) ) {
				continue;
			}
			int position = intOf(sibling.getMetadata(), "chunk_index", -1);
			if( index >= 0 && position >= 0
					&& Math.abs(position - index) > this.neighborRadius ) {
				continue;
			}
			chunks.put(
				sibling.getId(),
				sibling.mutate()
					.metadata("context_neighbor", true)
					.build()
			);
		}
	}

	/**
	 * The chunks grouped by their document and, within a document, in
	 * reading order, so a table split across chunks reaches the model
	 * whole and in sequence. The documents keep the order their best
	 * matching chunk was retrieved in.
	 *
	 * @param chunks the context chunks
	 * @return the chunks in context order
	 */
	private List<Document> ordered(
		Iterable<Document> chunks
	) {
		Map<String, List<Document>> documents = new LinkedHashMap<>();
		for( Document chunk : chunks ) {
			String parent = string(chunk.getMetadata(), "parent_document_id");
			String key = (parent == null) ? chunk.getId() : parent;
			documents
				.computeIfAbsent(key, k -> new ArrayList<>())
				.add(chunk);
		}
		List<Document> ordered = new ArrayList<>();
		for( List<Document> document : documents.values() ) {
			document.sort(
				(a, b) -> Integer.compare(
					intOf(a.getMetadata(), "chunk_index", Integer.MAX_VALUE),
					intOf(b.getMetadata(), "chunk_index", Integer.MAX_VALUE)
				)
			);
			ordered.addAll(document);
		}
		return ordered;
	}

	/**
	 * The context passages: each chunk's label followed by its text.
	 *
	 * @param documents the context chunks
	 * @return the rendered context
	 */
	private String render(
		List<Document> documents
	) {
		StringBuilder context = new StringBuilder();
		for( Document document : documents ) {
			context.append(label(document)).append('\n');
			String text = document.getText();
			context.append(text == null ? "" : text).append("\n\n");
		}
		return context.toString();
	}

	/**
	 * The chunk's one-line context label: its document, its position
	 * in that document, and whether it matched the question or was
	 * injected as surrounding context.
	 *
	 * @param document the context chunk
	 * @return the label
	 */
	private static String label(
		Document document
	) {
		Map<String, Object> metadata = document.getMetadata();
		Object source = metadata.get("source");
		Object index = metadata.get("chunk_index");
		Object total = metadata.get("total_chunks");
		StringBuilder label = new StringBuilder("[");
		if( source != null ) {
			label.append(source);
		} else {
			label.append("document ").append(document.getId());
		}
		if( index instanceof Number ) {
			label.append(", chunk ").append(((Number) index).intValue() + 1);
			if( total instanceof Number ) {
				label.append(" of ").append(((Number) total).intValue());
			}
		}
		label.append(
			Boolean.TRUE.equals(metadata.get("context_neighbor"))
				? ", surrounding context]"
				: ", matched]"
		);
		return label.toString();
	}

	/**
	 * How many chunks to ask the store for when fetching one
	 * document's chunks: the document's own chunk count when the
	 * metadata says, otherwise a generous upper bound.
	 *
	 * @param hit the matched chunk of the document
	 * @return the top-K for the neighbor fetch
	 */
	private static int chunkCount(
		Document hit
	) {
		int total = intOf(hit.getMetadata(), "total_chunks", 0);
		return (total <= 0) ? UNKNOWN_CHUNK_COUNT : Math.min(total, 512);
	}

	/**
	 *
	 * @param metadata the chunk metadata
	 * @param key the metadata key
	 * @return the metadata value as a string, or null
	 */
	private static String string(
		Map<String, Object> metadata,
		String key
	) {
		Object value = metadata.get(key);
		return (value == null) ? null : value.toString();
	}

	/**
	 *
	 * @param metadata the chunk metadata
	 * @param key the metadata key
	 * @param fallback the value to return when the key is missing or
	 * not a number
	 * @return the metadata value as an int, or the fallback
	 */
	private static int intOf(
		Map<String, Object> metadata,
		String key,
		int fallback
	) {
		Object value = metadata.get(key);
		return (value instanceof Number) ? ((Number) value).intValue() : fallback;
	}

	@Override
	public int getOrder() {
		return this.order;
	}

	/**
	 *
	 * @param order the advisor order
	 * @return this advisor
	 */
	public NeighborRagAdvisor withOrder(
		int order
	) {
		this.order = order;
		return this;
	}

}