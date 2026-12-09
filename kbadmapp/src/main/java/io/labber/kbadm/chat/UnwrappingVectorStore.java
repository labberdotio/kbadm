//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.List;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;

/**
 * A VectorStore that searches on the plain question instead of
 * the re-reading-augmented text. The {@link ReReadingAdvisor}
 * doubles the user message before the RAG advisor runs, and
 * {@link QuestionAnswerAdvisor} searches with whatever the user
 * message says at that point; the doubled text ranks poorly
 * (front matter and table-of-contents chunks crowd out the real
 * content). This wrapper delegates every operation untouched,
 * except that similarity search first recovers the original
 * question with {@link ReReadingAdvisor#unwrap}.
 * 
 */
public class UnwrappingVectorStore implements VectorStore {

	private final VectorStore delegate;

	/**
	 * 
	 * @param delegate the vector store to search through
	 */
	public UnwrappingVectorStore(
		VectorStore delegate
	) {
		this.delegate = delegate;
	}

	@Override
	public void add(
		List<Document> documents
	) {
		this.delegate.add(documents);
	}

	@Override
	public void delete(
		List<String> idList
	) {
		this.delegate.delete(idList);
	}

	@Override
	public void delete(
		Filter.Expression filterExpression
	) {
		this.delegate.delete(filterExpression);
	}

	@Override
	public List<Document> similaritySearch(
		SearchRequest request
	) {
		String query = ReReadingAdvisor.unwrap(request.getQuery());
		if( query == request.getQuery() ) {
			return this.delegate.similaritySearch(request);
		}
		return this.delegate.similaritySearch(
			SearchRequest.from(request).query(query).build()
		);
	}

}