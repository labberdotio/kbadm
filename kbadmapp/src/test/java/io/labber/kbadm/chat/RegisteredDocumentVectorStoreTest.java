//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;

import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.model.DocumentChunk;

/**
 * The retrieval isolation policy of the registry-scoped vector store:
 * a shared physical store serves only chunks whose registry row and
 * chunk metadata carry the exact knowledgebase and organization, a
 * private store also serves its legacy unscoped rows, and a registry
 * failure fails the search instead of falling back to an unscoped one.
 */
class RegisteredDocumentVectorStoreTest {

	private static final String KNOWLEDGEBASE = "kb-a";
	private static final String ORGANIZATION = "ou-a";

	private final String docId = UUID.randomUUID().toString();
	private final String chunkId = UUID.randomUUID().toString();
	private final String foreignDocId = UUID.randomUUID().toString();
	private final String foreignChunkId = UUID.randomUUID().toString();

	/**
	 * A delegate that records the requests it serves and returns the
	 * preset chunks untouched, so the wrapper's own filtering is what
	 * the assertions observe.
	 */
	private static class FakeVectorStore implements VectorStore {

		private final List<Document> results;
		private final List<SearchRequest> requests = new ArrayList<>();

		FakeVectorStore(
			List<Document> results
		) {
			this.results = results;
		}

		@Override
		public void add(
			List<Document> documents
		) {
			throw new UnsupportedOperationException();
		}

		@Override
		public void delete(
			List<String> idList
		) {
			throw new UnsupportedOperationException();
		}

		@Override
		public void delete(
			Filter.Expression filterExpression
		) {
			throw new UnsupportedOperationException();
		}

		@Override
		public List<Document> similaritySearch(
			SearchRequest request
		) {
			this.requests.add(request);
			return new ArrayList<>(this.results);
		}

	}

	private IDriver driverWith(
		io.labber.kbadm.model.Document... documents
	) throws Exception {
		IDriver driver = mock(IDriver.class);
		List<io.labber.kbadm.model.Document> list =
			List.of(documents);
		when(driver.listDocuments()).thenReturn(list);
		for( io.labber.kbadm.model.Document document : documents ) {
			when(driver.getDocumentChunks(document)).thenReturn(
				List.of(
					new DocumentChunk()
						.withDocumentId(document.getId())
						.withVectorId(
							document.getId().equals(docId)
								? chunkId : foreignChunkId
						)
				)
			);
		}
		return driver;
	}

	private io.labber.kbadm.model.Document registryRow(
		String id,
		String name,
		String knowledgebase,
		String organization
	) {
		io.labber.kbadm.model.Document document =
			new io.labber.kbadm.model.Document();
		document.setId(id);
		document.setName(name);
		document.setKnowledgebase(knowledgebase);
		document.setOrganization(organization);
		return document;
	}

	private static Document chunk(
		String id,
		String parent,
		String source,
		String knowledgebase,
		String organization
	) {
		Map<String, Object> metadata = new HashMap<>();
		metadata.put("parent_document_id", parent);
		metadata.put("source", source);
		metadata.put("chunk_index", 0);
		metadata.put("total_chunks", 1);
		if( knowledgebase != null ) {
			metadata.put("knowledgebase", knowledgebase);
		}
		if( organization != null ) {
			metadata.put("organization", organization);
		}
		return new Document(id, "chunk text", metadata);
	}

	@Test
	void sharedStoreServesOnlyExactScopeMatches() throws Exception {
		IDriver driver = this.driverWith(
			this.registryRow(docId, "doc.txt", KNOWLEDGEBASE, ORGANIZATION),
			this.registryRow(foreignDocId, "other.txt", "kb-b", "ou-b")
		);
		FakeVectorStore delegate = new FakeVectorStore(List.of(
			chunk(chunkId, docId, "doc.txt", KNOWLEDGEBASE, ORGANIZATION),
			chunk(foreignChunkId, foreignDocId, "other.txt", "kb-b", "ou-b"),
			// An unscoped chunk of the in-scope document: a shared
			// store must not serve it.
			chunk(UUID.randomUUID().toString(), docId, "doc.txt", null, null)
		));

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, true
			);

		List<Document> found = store.similaritySearch(
			SearchRequest.builder().query("q").build()
		);

		assertEquals(1, found.size());
		assertEquals(chunkId, found.get(0).getId());

		// The shared store pushes the scope filter into the search
		// itself, not only the post-filter.
		SearchRequest request = delegate.requests.get(0);
		assertTrue(request.getFilterExpression() != null);
	}

	@Test
	void privateStoreServesLegacyUnscopedRows() throws Exception {
		IDriver driver = this.driverWith(
			this.registryRow(docId, "doc.txt", null, null)
		);
		FakeVectorStore delegate = new FakeVectorStore(List.of(
			chunk(chunkId, docId, "doc.txt", null, null),
			// A chunk scoped to another knowledgebase never belongs here.
			chunk(
				UUID.randomUUID().toString(), docId, "doc.txt",
				"kb-b", "ou-b"
			)
		));

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, false
			);

		List<Document> found = store.similaritySearch(
			SearchRequest.builder().query("q").build()
		);

		assertEquals(1, found.size());
		assertEquals(chunkId, found.get(0).getId());
	}

	@Test
	void incompleteChunkScopeIsNeverLegacy() throws Exception {
		IDriver driver = this.driverWith(
			this.registryRow(docId, "doc.txt", KNOWLEDGEBASE, ORGANIZATION)
		);
		FakeVectorStore delegate = new FakeVectorStore(List.of(
			// Only a knowledgebase, no organization: incomplete scope
			// metadata is not a legacy row, even in a private store.
			chunk(chunkId, docId, "doc.txt", KNOWLEDGEBASE, null)
		));

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, false
			);

		assertTrue(
			store.similaritySearch(
				SearchRequest.builder().query("q").build()
			).isEmpty()
		);
	}

	@Test
	void chunksWithoutARegisteredLinkAreExcluded() throws Exception {
		IDriver driver = this.driverWith(
			this.registryRow(docId, "doc.txt", KNOWLEDGEBASE, ORGANIZATION)
		);
		FakeVectorStore delegate = new FakeVectorStore(List.of(
			// The chunk's id is not among the document's links.
			chunk(
				UUID.randomUUID().toString(), docId, "doc.txt",
				KNOWLEDGEBASE, ORGANIZATION
			),
			// A malformed parent id is not a registered document.
			chunk(chunkId, "not-a-uuid", "doc.txt", KNOWLEDGEBASE, ORGANIZATION)
		));

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, true
			);

		assertTrue(
			store.similaritySearch(
				SearchRequest.builder().query("q").build()
			).isEmpty()
		);
	}

	@Test
	void foreignRegistryRowsAreIgnoredNotErrors() throws Exception {
		IDriver driver = this.driverWith(
			this.registryRow(foreignDocId, "other.txt", "kb-b", "ou-b")
		);
		FakeVectorStore delegate = new FakeVectorStore(List.of(
			chunk(foreignChunkId, foreignDocId, "other.txt", "kb-b", "ou-b")
		));

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, true
			);

		List<Document> found = store.similaritySearch(
			SearchRequest.builder().query("q").build()
		);

		assertTrue(found.isEmpty());
		// The empty scope short-circuits before the search.
		assertTrue(delegate.requests.isEmpty());
	}

	@Test
	void registryFailureFailsClosed() throws Exception {
		IDriver driver = mock(IDriver.class);
		when(driver.listDocuments()).thenThrow(new RuntimeException("down"));
		FakeVectorStore delegate = new FakeVectorStore(List.of());

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, true
			);

		assertThrows(
			IllegalStateException.class,
			() -> store.similaritySearch(
				SearchRequest.builder().query("q").build()
			)
		);
		assertTrue(delegate.requests.isEmpty());
	}

	@Test
	void malformedRegistryRowFailsClosed() throws Exception {
		IDriver driver = mock(IDriver.class);
		when(driver.listDocuments()).thenReturn(
			List.of(new io.labber.kbadm.model.Document())
		);
		FakeVectorStore delegate = new FakeVectorStore(List.of());

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, true
			);

		assertThrows(
			IllegalStateException.class,
			() -> store.similaritySearch(
				SearchRequest.builder().query("q").build()
			)
		);
	}

	@Test
	void duplicateNamesInOneScopeFailClosed() throws Exception {
		IDriver driver = this.driverWith(
			this.registryRow(docId, "doc.txt", KNOWLEDGEBASE, ORGANIZATION),
			this.registryRow(foreignDocId, "doc.txt", KNOWLEDGEBASE, ORGANIZATION)
		);
		FakeVectorStore delegate = new FakeVectorStore(List.of());

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, true
			);

		assertThrows(
			IllegalStateException.class,
			() -> store.similaritySearch(
				SearchRequest.builder().query("q").build()
			)
		);
	}

	@Test
	void theWrapperIsReadOnly() {
		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				new FakeVectorStore(List.of()),
				mock(IDriver.class),
				KNOWLEDGEBASE, ORGANIZATION, false
			);

		assertThrows(
			UnsupportedOperationException.class,
			() -> store.add(List.of(new Document("text")))
		);
		assertThrows(
			UnsupportedOperationException.class,
			() -> store.delete(List.of("id"))
		);
		assertThrows(
			UnsupportedOperationException.class,
			() -> store.delete(
				new org.springframework.ai.vectorstore.filter
					.FilterExpressionBuilder()
					.eq("kb", "kb-a").build()
			)
		);
	}

	@Test
	void scopeIsRequiredForConstruction() {
		assertThrows(
			IllegalArgumentException.class,
			() -> new RegisteredDocumentVectorStore(
				new FakeVectorStore(List.of()),
				mock(IDriver.class),
				" ", ORGANIZATION, false
			)
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> new RegisteredDocumentVectorStore(
				new FakeVectorStore(List.of()),
				mock(IDriver.class),
				KNOWLEDGEBASE, " ", false
			)
		);
	}

	@Test
	void kbIdentityIsCanonical() throws Exception {
		// A knowledgebase named in another case variant is the same identity.
		IDriver driver = this.driverWith(
			this.registryRow(docId, "doc.txt", " KB-A ", ORGANIZATION)
		);
		FakeVectorStore delegate = new FakeVectorStore(List.of(
			chunk(chunkId, docId, "doc.txt", " KB-A ", ORGANIZATION)
		));

		RegisteredDocumentVectorStore store =
			new RegisteredDocumentVectorStore(
				delegate, driver, KNOWLEDGEBASE, ORGANIZATION, true
			);

		List<Document> found = store.similaritySearch(
			SearchRequest.builder().query("q").build()
		);

		assertEquals(1, found.size());
		assertEquals(Set.of(chunkId), Set.of(found.get(0).getId()));
	}

}