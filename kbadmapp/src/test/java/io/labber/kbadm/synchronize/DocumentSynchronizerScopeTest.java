//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.synchronize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.model.Status;
import io.labber.kbadm.store.IStore;

/**
 * The scope-aware import lifecycle: a scoped import stamps knowledgebase
 * and organization onto every fresh chunk and the document row, never
 * reconciles against a shared store's foreign identically named
 * rows, and never skips or leaves alone a legacy document that still
 * lacks the required scope.
 */
class DocumentSynchronizerScopeTest {

	private static final String KNOWLEDGEBASE = "kb-a";
	private static final String ORGANIZATION = "ou-a";
	private static final String NAME = "doc.txt";
	private static final String TEXT = "Hello scoped world.";

	private final ObjectMapper mapper = new ObjectMapper();

	private IDriver driver;
	private org.springframework.ai.vectorstore.VectorStore vectorStore;
	private DocumentSynchronizer synchronizer;

	// The chunks the mocked embedding store has been given.
	private final List<Chunk> embedded = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		this.driver = mock(IDriver.class);
		this.vectorStore = mock(
			org.springframework.ai.vectorstore.VectorStore.class
		);
		when(this.driver.vectorStore()).thenReturn(this.vectorStore);
		org.mockito.Mockito.doAnswer(invocation -> {
			List<org.springframework.ai.document.Document> documents =
				invocation.getArgument(0);
			for( org.springframework.ai.document.Document document
					: documents ) {
				this.embedded.add(this.toChunk(document));
			}
			return null;
		}).when(this.vectorStore).add(anyList());
		when(this.driver.getChunks(NAME)).thenAnswer(invocation -> {
			// The stored chunks: whatever was embedded, plus whatever
			// the test preset as pre-existing.
			List<Chunk> stored = new ArrayList<>(this.preset);
			stored.addAll(this.embedded);
			return stored;
		});
		when(this.driver.getDocumentChunks(any(
			io.labber.kbadm.model.Document.class
		))).thenReturn(List.of());
		when(this.driver.getDocuments(NAME)).thenReturn(List.of());

		this.synchronizer = new DocumentSynchronizer(
			mock(IStore.class), this.driver, 0, 0, 0, 0, true
		);
	}

	// Chunks the driver reports as already stored.
	private final List<Chunk> preset = new ArrayList<>();

	private Chunk toChunk(
		org.springframework.ai.document.Document document
	) throws Exception {
		Chunk chunk = new Chunk();
		chunk.setId(UUID.randomUUID().toString());
		chunk.setContent(document.getText());
		chunk.setMetadata(
			mapper.writeValueAsString(document.getMetadata())
		);
		return chunk;
	}

	private ImportContext scopedContext(
		boolean sharedStore
	) {
		return new ImportContext()
			.withKnowledgebase(KNOWLEDGEBASE)
			.withOrganization(ORGANIZATION)
			.withSharedStore(sharedStore)
			.withModified(new Timestamp(System.currentTimeMillis()));
	}

	private io.labber.kbadm.model.Document registryRow(
		String id,
		String status,
		Timestamp modified,
		String knowledgebase,
		String organization
	) {
		io.labber.kbadm.model.Document document =
			new io.labber.kbadm.model.Document();
		document.setId(id);
		document.setName(NAME);
		document.setStatus(status);
		document.setModified(modified);
		document.setKnowledgebase(knowledgebase);
		document.setOrganization(organization);
		return document;
	}

	private Chunk storedChunk(
		String parent,
		String content,
		String knowledgebase,
		String organization
	) throws Exception {
		Chunk chunk = new Chunk();
		chunk.setId(UUID.randomUUID().toString());
		chunk.setContent(content);
		Map<String, Object> metadata = new HashMap<>();
		metadata.put("source", NAME);
		metadata.put("parent_document_id", parent);
		metadata.put("chunk_index", 0);
		metadata.put("total_chunks", 1);
		if( knowledgebase != null ) {
			metadata.put("knowledgebase", knowledgebase);
		}
		if( organization != null ) {
			metadata.put("organization", organization);
		}
		chunk.setMetadata(mapper.writeValueAsString(metadata));
		return chunk;
	}

	@Test
	void scopedIngestStampsKbAndOrgEverywhere() throws Exception {
		io.labber.kbadm.model.Document result = this.synchronizer
			.synchronizeText(NAME, TEXT, this.scopedContext(true));

		assertNotNull(result);
		assertTrue(this.embedded.size() > 0);
		for( Chunk chunk : this.embedded ) {
			Map<?, ?> metadata = mapper.readValue(
				chunk.getMetadata(), Map.class
			);
			assertEquals(KNOWLEDGEBASE, metadata.get("knowledgebase"));
			assertEquals(ORGANIZATION, metadata.get("organization"));
			assertEquals(NAME, metadata.get("source"));
		}

		// The document row carries the scope too, canonically.
		ArgumentCaptor<io.labber.kbadm.model.Document> inserted =
			ArgumentCaptor.forClass(
				io.labber.kbadm.model.Document.class
			);
		verify(this.driver).insertDocument(inserted.capture());
		assertEquals("kb-a", inserted.getValue().getKnowledgebase());
		assertEquals(ORGANIZATION, inserted.getValue().getOrganization());
	}

	@Test
	void kbIdentityIsStampedCanonically() throws Exception {
		ImportContext context = this.scopedContext(true)
			.withKnowledgebase(" KB-A ");

		this.synchronizer.synchronizeText(NAME, TEXT, context);

		ArgumentCaptor<io.labber.kbadm.model.Document> inserted =
			ArgumentCaptor.forClass(
				io.labber.kbadm.model.Document.class
			);
		verify(this.driver).insertDocument(inserted.capture());
		assertEquals("kb-a", inserted.getValue().getKnowledgebase());
	}

	@Test
	void foreignNameMatchesAreNeverReconciled() throws Exception {
		// A shared store holds an identically named row of another
		// organization; the scoped import must ingest fresh instead.
		String foreignId = UUID.randomUUID().toString();
		when(this.driver.getDocuments(NAME)).thenReturn(List.of(
			this.registryRow(
				foreignId, Status.COMPLETE.getStatus(),
				new Timestamp(System.currentTimeMillis()),
				"kb-b", "ou-b"
			)
		));
		this.preset.add(
			this.storedChunk(foreignId, "Foreign content.", "kb-b", "ou-b")
		);

		this.synchronizer.synchronizeText(
			NAME, TEXT, this.scopedContext(true)
		);

		// Fresh scoped chunks were embedded...
		assertTrue(this.embedded.size() > 0);
		// ...and the foreign document was neither reconciled nor
		// deleted.
		verify(this.driver, never()).deleteDocument(any());
		verify(this.driver, never()).deleteDocumentChunks(any());
		verify(this.driver, never()).deleteChunks(anyList());
		verify(this.driver).insertDocument(any());
	}

	@Test
	void legacyCompleteDocumentIsNotSkippedInASharedStore() throws Exception {
		// The classic skip case - Complete at the same modified time
		// - must not skip when the row still lacks the scope the
		// import carries. In a shared store the legacy row is out of
		// scope, so the import ingests fresh chunks and leaves the
		// legacy row and its chunks for their own scope's migration:
		// a scoped import never adopts or destroys another scope's
		// rows.
		String rowId = UUID.randomUUID().toString();
		Timestamp modified = new Timestamp(System.currentTimeMillis());
		when(this.driver.getDocuments(NAME)).thenReturn(
			List.of(
				this.registryRow(
					rowId, Status.COMPLETE.getStatus(), modified,
					null, null
				)
			)
		);
		this.preset.add(
			this.storedChunk(rowId, TEXT, null, null)
		);

		ImportContext context = this.scopedContext(true)
			.withModified(modified);
		this.synchronizer.synchronizeText(NAME, TEXT, context);

		// The document was ingested with the scope, not skipped...
		assertTrue(this.embedded.size() > 0);
		for( Chunk chunk : this.embedded ) {
			Map<?, ?> metadata = mapper.readValue(
				chunk.getMetadata(), Map.class
			);
			assertEquals(KNOWLEDGEBASE, metadata.get("knowledgebase"));
			assertEquals(ORGANIZATION, metadata.get("organization"));
		}
		// ...the scoped registration was inserted...
		verify(this.driver).insertDocument(any());
		// ...and the legacy row and chunks were left alone.
		verify(this.driver, never()).deleteDocument(any());
		verify(this.driver, never()).deleteDocumentChunks(any());
		verify(this.driver, never()).deleteChunks(anyList());
	}

	@Test
	void legacyDocumentInAPrivateStoreIsLeftAlone() throws Exception {
		// In a private store the legacy row and chunk stay in scope
		// so the unchanged re-import is still skipped without
		// a new embedding.
		String rowId = UUID.randomUUID().toString();
		Timestamp modified = new Timestamp(System.currentTimeMillis());
		when(this.driver.getDocuments(NAME)).thenReturn(
			List.of(
				this.registryRow(
					rowId, Status.COMPLETE.getStatus(), modified,
					null, null
				)
			)
		);
		this.preset.add(
			this.storedChunk(rowId, TEXT, null, null)
		);

		ImportContext context = this.scopedContext(false)
			.withModified(modified);
		io.labber.kbadm.model.Document result =
			this.synchronizer.synchronizeText(NAME, TEXT, context);

		assertEquals(rowId, result.getId());
		assertTrue(this.embedded.isEmpty());
		verify(this.driver, never()).insertDocument(any());
		verify(this.vectorStore, never()).add(anyList());
	}

	@Test
	void unscopedImportKeepsTheLegacyBehavior() throws Exception {
		// A context without scope stamps nothing and behaves as
		// before.
		this.synchronizer.synchronizeText(
			NAME, TEXT, new ImportContext()
		);

		assertTrue(this.embedded.size() > 0);
		for( Chunk chunk : this.embedded ) {
			Map<?, ?> metadata = mapper.readValue(
				chunk.getMetadata(), Map.class
			);
			assertTrue(!metadata.containsKey("knowledgebase"));
			assertTrue(!metadata.containsKey("organization"));
		}
		verify(this.driver).insertDocument(any());
	}

	@Test
	void scopedChunksOfTheSameDocumentMatch() throws Exception {
		// A scoped re-import over already scoped, unchanged chunks
		// is a no-op: the chunks match and carry the scope.
		String rowId = UUID.randomUUID().toString();
		Timestamp modified = new Timestamp(System.currentTimeMillis());

		// Pre-store chunks exactly as a scoped import would have.
		Collection<Chunk> stored = List.of(
			this.storedChunk(rowId, TEXT, KNOWLEDGEBASE, ORGANIZATION)
		);
		when(this.driver.getDocuments(NAME)).thenReturn(
			List.of(
				this.registryRow(
					rowId, Status.COMPLETE.getStatus(), modified,
					KNOWLEDGEBASE, ORGANIZATION
				)
			)
		);
		when(this.driver.getChunks(NAME)).thenReturn(stored);

		ImportContext context = this.scopedContext(true)
			.withModified(modified);
		io.labber.kbadm.model.Document result =
			this.synchronizer.synchronizeText(NAME, TEXT, context);

		assertEquals(rowId, result.getId());
		assertTrue(this.embedded.isEmpty());
		verify(this.driver, never()).deleteChunks(anyList());
	}

}