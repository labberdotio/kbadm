//
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.impl.pgvector;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collection;

import javax.sql.DataSource;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;
import org.springframework.test.context.support.AnnotationConfigContextLoader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import io.labber.kbadm.KBException;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.model.Status;
import io.labber.kbadm.synchronize.DocumentSynchronizer;
import io.labber.test.TestEmbeddingModel;
import io.labber.test.TestKnowledgeBase;
import io.labber.test.TestKnowledgeBaseTest;

/**
 * Integration test for DocumentSynchronizer against the pgvector backend.
 *
 * The test runs against a dedicated "testkb_synchronizertest" schema on
 * the pgsql02 test database, created fresh for every test and destroyed
 * afterwards; nothing outside the schema is touched. It inserts synthetic
 * chunks with stamped metadata, synchronizes the document by name, and
 * verifies that the document store row and the document chunk links are
 * created and that a second run does not duplicate them.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class SynchronizerTest extends TestKnowledgeBaseTest {

	/**
	 * The dedicated test schema; created before each test and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb_synchronizertest";

	@Configuration
	static class ContextConfiguration {

		// Bean definitions go here.

		@Bean
		public DataSource dataSource() {

			// Pin every connection to the test schema; the driver's SQL
			// uses unqualified table names.
			return TestKnowledgeBase.createPinnedDataSource(TEST_SCHEMA);

		}

		@Bean
		public JdbcTemplate jdbcTemplate() {
			return new JdbcTemplate(this.dataSource());
		}

		@Bean
		public org.springframework.ai.vectorstore.VectorStore vectorStore() {

			// A real vector store on the test schema, backed by a
			// deterministic test embedding model; the schema is created
			// by the test harness, so the store must not touch the DDL.
			return org.springframework.ai.vectorstore.pgvector.PgVectorStore.builder(
				this.jdbcTemplate(), 
				new TestEmbeddingModel()
			).dimensions(
				TestKnowledgeBase.DIMENSIONS
			).schemaName(
				TEST_SCHEMA
			).initializeSchema(
				false
			).removeExistingVectorStoreTable(
				false
			).build();

		}

	}

	// Bean references go here.

	@Autowired
	DataSource dataSource;

	@Autowired
	JdbcTemplate jdbcTemplate;

	@Autowired
	org.springframework.ai.vectorstore.VectorStore vectorStore;

	@Override
	public String getTestSchemaName() {
		return TEST_SCHEMA;
	}

	public PgVectorStoreImpl getStore() {

		PgVectorStoreConfigImpl config = new PgVectorStoreConfigImpl();
		config.schemaName = TEST_SCHEMA;
		config.dimensions = TestKnowledgeBase.DIMENSIONS;

		PgVectorStoreImpl store = new PgVectorStoreImpl(
			config, 
			new PgVectorStoreMetadataImpl()
		);

		return store;
	}

	public PgVectorStoreDriverImpl getDriver() throws KBException {

		PgVectorStoreDriverImpl driver = new PgVectorStoreDriverImpl(
			this.jdbcTemplate, 
			null, // the chat client is not used for document synchronization
			this.vectorStore, 
			this.getStore()
		);

		return driver;
	}

	public DocumentSynchronizer getSynchronizer() throws KBException {

		DocumentSynchronizer synchronizer = new DocumentSynchronizer(
			this.getStore(), 
			this.getDriver()
		);

		return synchronizer;
	}

	/**
	 * A synchronizer with a small chunk size so the ingest tests get
	 * several chunks out of a short document.
	 *
	 * @return
	 * @throws KBException
	 */
	public DocumentSynchronizer getSmallChunkSynchronizer() throws KBException {

		DocumentSynchronizer synchronizer = new DocumentSynchronizer(
			this.getStore(), 
			this.getDriver(), 
			10, // chunkSize
			5, // minChunkSizeChars
			5, // minChunkLengthToEmbed
			100, // maxNumChunks
			true // keepSeparator
		);

		return synchronizer;
	}

	/**
	 * Write a short multi-sentence text file for the ingest tests.
	 *
	 * @param name the file name, which doubles as the source document name
	 * @return the written file
	 * @throws Exception
	 */
	protected File writeTestDocument(
		String name
	) throws Exception {

		StringBuilder text = new StringBuilder();
		for( int i = 0; i < 30; i++ ) {
			text.append("The quick brown fox jumps over the lazy dog. ");
			text.append("Sentence ")
				.append(i)
				.append(" carries a little more text to split on. ");
		}

		File file = new File(
			System.getProperty("java.io.tmpdir"), 
			name
		);
		Files.writeString(
			file.toPath(), 
			text.toString(), 
			StandardCharsets.UTF_8
		);

		return file;

	}

	/**
	 * Synchronize a document whose chunks are already embedded: the
	 * document store row and the chunk links are created and the
	 * validator verdict is Complete.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeDocument() throws Exception {

		String documentName = "SynchronizerTest Document.txt";
		int chunkCount = 3;

		TestKnowledgeBase.insertTestDocument(
			this.jdbcTemplate, 
			documentName, 
			chunkCount
		);

		DocumentSynchronizer synchronizer = this.getSynchronizer();

		Document document = synchronizer.synchronizeDocument(documentName);

		assertEquals(Status.COMPLETE.getStatus(), document.getStatus());

		PgVectorStoreDriverImpl driver = this.getDriver();

		Collection<Document> documents = driver.getDocuments(documentName);
		assertEquals(1, documents.size());

		Collection<DocumentChunk> links = driver.getDocumentChunks(
			documents.iterator().next()
		);
		assertEquals(chunkCount, links.size());

	}

	/**
	 * Synchronizing an already registered document must not create a
	 * second document store row or duplicate the chunk links.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeDocumentTwice() throws Exception {

		String documentName = "SynchronizerTest Twice Document.txt";
		int chunkCount = 2;

		TestKnowledgeBase.insertTestDocument(
			this.jdbcTemplate, 
			documentName, 
			chunkCount
		);

		DocumentSynchronizer synchronizer = this.getSynchronizer();

		synchronizer.synchronizeDocument(documentName);
		synchronizer.synchronizeDocument(documentName);

		PgVectorStoreDriverImpl driver = this.getDriver();

		Collection<Document> documents = driver.getDocuments(documentName);
		assertEquals(1, documents.size());

		Collection<DocumentChunk> links = driver.getDocumentChunks(
			documents.iterator().next()
		);
		assertEquals(chunkCount, links.size());

	}

	/**
	 * Synchronizing a file runs the full ingest lifecycle: the text is
	 * extracted, split, and embedded with stamped chunk metadata, and
	 * the document row and chunk links are registered with the
	 * validator verdict Complete.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeFile() throws Exception {

		String documentName = "SynchronizerTest Ingest Document.txt";

		File file = this.writeTestDocument(documentName);
		try {

			DocumentSynchronizer synchronizer = this.getSmallChunkSynchronizer();

			synchronizer.synchronize(file);

			PgVectorStoreDriverImpl driver = this.getDriver();

			// The document is registered exactly once.
			Collection<Document> documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());

			Document stored = documents.iterator().next();
			assertEquals(Status.COMPLETE.getStatus(), stored.getStatus());
			assertTrue(stored.getChunks() > 0);

			// Every embedded chunk carries the lifecycle metadata and
			// is linked to the registered document.
			Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
			assertEquals(stored.getChunks(), chunks.size());

			for( io.labber.kbadm.model.Chunk chunk : chunks ) {
				io.labber.kbadm.model.Metadata metadata = new io.labber.kbadm.model.Metadata(chunk);
				assertEquals(documentName, metadata.getSource());
				assertEquals(stored.getId(), metadata.getParentDocumentId());
			}

			Collection<DocumentChunk> links = driver.getDocumentChunks(stored);
			assertEquals(chunks.size(), links.size());

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

	/**
	 * Synchronizing an already registered file with unchanged content
	 * must leave it alone: the reconcile step compares the fresh
	 * content with the stored chunks and finds them identical, so the
	 * vector rows, the document store row, and the chunk links all
	 * stay exactly as they are.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeFileTwice() throws Exception {

		String documentName = "SynchronizerTest Ingest Twice Document.txt";

		File file = this.writeTestDocument(documentName);
		try {

			DocumentSynchronizer synchronizer = this.getSmallChunkSynchronizer();

			synchronizer.synchronize(file);

			PgVectorStoreDriverImpl driver = this.getDriver();

			Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
			assertTrue(chunks.size() > 0);

			java.util.Set<String> idsBefore = new java.util.HashSet<String>();
			for( io.labber.kbadm.model.Chunk chunk : chunks ) {
				idsBefore.add(chunk.getId());
			}

			// The second run reconciles against the file, finds the
			// stored chunks identical to the fresh content, and
			// leaves the document alone.
			synchronizer.synchronize(file);

			Collection<io.labber.kbadm.model.Chunk> chunksAfter = driver.getChunks(documentName);
			assertEquals(chunks.size(), chunksAfter.size());

			// Not just the same count: the very same chunk rows.
			java.util.Set<String> idsAfter = new java.util.HashSet<String>();
			for( io.labber.kbadm.model.Chunk chunk : chunksAfter ) {
				idsAfter.add(chunk.getId());
			}
			assertEquals(idsBefore, idsAfter);

			Collection<Document> documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());

			Collection<DocumentChunk> links = driver.getDocumentChunks(
				documents.iterator().next()
			);
			assertEquals(chunks.size(), links.size());

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

	/**
	 * Synchronizing an already registered file whose content changed
	 * re-ingests it: the stale chunk rows are dropped, the fresh
	 * content is split, embedded, and registered again, and the
	 * document ends up Complete with one link per new chunk.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeFileChanged() throws Exception {

		String documentName = "SynchronizerTest Changed Document.txt";

		File file = this.writeTestDocument(documentName);
		try {

			DocumentSynchronizer synchronizer = this.getSmallChunkSynchronizer();

			synchronizer.synchronize(file);

			PgVectorStoreDriverImpl driver = this.getDriver();

			Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
			assertTrue(chunks.size() > 0);

			// Overwrite the file with different content and
			// re-synchronize: the reconcile step sees the fresh
			// content does not match the stored chunks and
			// re-ingests the document.
			Files.writeString(
				file.toPath(), 
				"Entirely new content for the changed document, written after the first synchronization ran against the original file content.", 
				StandardCharsets.UTF_8
			);

			Document document = synchronizer.synchronize(file);
			assertEquals(Status.COMPLETE.getStatus(), document.getStatus());

			Collection<io.labber.kbadm.model.Chunk> chunksAfter = driver.getChunks(documentName);
			assertTrue(chunksAfter.size() > 0);

			// Every stored chunk carries the lifecycle metadata of
			// the re-ingested document.
			Collection<Document> documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());

			Document stored = documents.iterator().next();
			assertEquals(Status.COMPLETE.getStatus(), stored.getStatus());
			assertEquals(chunksAfter.size(), stored.getChunks());

			for( io.labber.kbadm.model.Chunk chunk : chunksAfter ) {
				io.labber.kbadm.model.Metadata metadata = new io.labber.kbadm.model.Metadata(chunk);
				assertEquals(documentName, metadata.getSource());
				assertEquals(stored.getId(), metadata.getParentDocumentId());
			}

			Collection<DocumentChunk> links = driver.getDocumentChunks(stored);
			assertEquals(chunksAfter.size(), links.size());

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

	/**
	 * A registered document whose chunk links were lost is repaired
	 * on re-upload: the chunks are intact, so the reconcile step
	 * drops only the document row and re-registers it with a fresh
	 * set of links, keeping the same chunk rows.
	 *
	 * @throws Exception
	 */
	@Test
	public void testRepairBrokenLinks() throws Exception {

		String documentName = "SynchronizerTest Broken Links Document.txt";

		File file = this.writeTestDocument(documentName);
		try {

			DocumentSynchronizer synchronizer = this.getSmallChunkSynchronizer();

			synchronizer.synchronize(file);

			PgVectorStoreDriverImpl driver = this.getDriver();

			Collection<Document> documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());

			Document stored = documents.iterator().next();
			String documentId = stored.getId();

			Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
			assertTrue(chunks.size() > 0);

			java.util.Set<String> idsBefore = new java.util.HashSet<String>();
			for( io.labber.kbadm.model.Chunk chunk : chunks ) {
				idsBefore.add(chunk.getId());
			}

			// Break the document: delete the chunk links behind the
			// document's back.
			this.jdbcTemplate.update(
				"DELETE FROM document_chunk WHERE document_id = ?", 
				java.util.UUID.fromString(documentId)
			);

			// Re-synchronize the same file: the validator flags the
			// missing links, the repairer says the chunks are intact,
			// and the reconcile step re-registers the document from
			// the stored chunks.
			Document document = synchronizer.synchronize(file);
			assertEquals(Status.COMPLETE.getStatus(), document.getStatus());

			documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());

			stored = documents.iterator().next();

			// The document row was rebuilt from the chunk metadata,
			// so it kept its identity.
			assertEquals(documentId, stored.getId());

			Collection<DocumentChunk> links = driver.getDocumentChunks(stored);
			assertEquals(chunks.size(), links.size());

			// The chunks themselves were never touched.
			Collection<io.labber.kbadm.model.Chunk> chunksAfter = driver.getChunks(documentName);
			assertEquals(chunks.size(), chunksAfter.size());

			java.util.Set<String> idsAfter = new java.util.HashSet<String>();
			for( io.labber.kbadm.model.Chunk chunk : chunksAfter ) {
				idsAfter.add(chunk.getId());
			}
			assertEquals(idsBefore, idsAfter);

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

	/**
	 * Ingesting a document whose text yields no chunks leaves the
	 * vector store, the document store, and the chunk links empty.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeFileWithoutText() throws Exception {

		String documentName = "SynchronizerTest Empty Document.txt";

		File file = new File(
			System.getProperty("java.io.tmpdir"), 
			documentName
		);
		Files.writeString(file.toPath(), "", StandardCharsets.UTF_8);
		try {

			DocumentSynchronizer synchronizer = this.getSynchronizer();

			synchronizer.synchronize(file);

			PgVectorStoreDriverImpl driver = this.getDriver();

			Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
			assertTrue((chunks == null) || (chunks.isEmpty()));

			Collection<Document> documents = driver.getDocuments(documentName);
			assertTrue((documents == null) || (documents.isEmpty()));

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

	/**
	 * SynchronizeText runs the same lifecycle for text that comes
	 * from outside a file, like a scan transcription: the text is
	 * split, embedded with stamped metadata, and the document is
	 * registered Complete with one link per chunk. A second call
	 * with the same text leaves the document alone.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeText() throws Exception {

		String documentName = "SynchronizerTest Transcribed Scan.txt";

		StringBuilder text = new StringBuilder();
		for( int i = 0; i < 30; i++ ) {
			text.append("Transcribed line ").append(i)
				.append(" carries a little more text to split on. ");
		}

		DocumentSynchronizer synchronizer = this.getSmallChunkSynchronizer();

		synchronizer.synchronizeText(documentName, text.toString());

		PgVectorStoreDriverImpl driver = this.getDriver();

		// The document is registered exactly once, Complete.
		Collection<Document> documents = driver.getDocuments(documentName);
		assertEquals(1, documents.size());

		Document stored = documents.iterator().next();
		assertEquals(Status.COMPLETE.getStatus(), stored.getStatus());
		assertTrue(stored.getChunks() > 0);

		// Every embedded chunk carries the lifecycle metadata and
		// is linked to the registered document.
		Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
		assertEquals(stored.getChunks(), chunks.size());

		for( io.labber.kbadm.model.Chunk chunk : chunks ) {
			io.labber.kbadm.model.Metadata metadata = new io.labber.kbadm.model.Metadata(chunk);
			assertEquals(documentName, metadata.getSource());
			assertEquals(stored.getId(), metadata.getParentDocumentId());
		}

		Collection<DocumentChunk> links = driver.getDocumentChunks(stored);
		assertEquals(chunks.size(), links.size());

		// The second call reconciles against the same text, finds
		// the stored chunks identical, and leaves the document
		// alone.
		synchronizer.synchronizeText(documentName, text.toString());

		Collection<io.labber.kbadm.model.Chunk> chunksAfter = driver.getChunks(documentName);
		assertEquals(chunks.size(), chunksAfter.size());

		documents = driver.getDocuments(documentName);
		assertEquals(1, documents.size());

	}

	/**
	 * SynchronizeText against a registered document with different
	 * text re-ingests it: the stale chunks are dropped and the new
	 * text is split, embedded, and registered again, like a
	 * re-scanned document with corrected transcription.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeTextChanged() throws Exception {

		String documentName = "SynchronizerTest Corrected Scan.txt";

		DocumentSynchronizer synchronizer = this.getSmallChunkSynchronizer();

		StringBuilder text = new StringBuilder();
		for( int i = 0; i < 30; i++ ) {
			text.append("Transcribed line ").append(i)
				.append(" carries a little more text to split on. ");
		}

		synchronizer.synchronizeText(documentName, text.toString());

		PgVectorStoreDriverImpl driver = this.getDriver();

		Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
		assertTrue(chunks.size() > 0);

		// Re-synchronize with a corrected, shorter transcription:
		// the stale chunks are dropped and replaced.
		Document document = synchronizer.synchronizeText(
			documentName, 
			"Corrected transcription of the scan, replacing the original one."
		);
		assertEquals(Status.COMPLETE.getStatus(), document.getStatus());

		Collection<io.labber.kbadm.model.Chunk> chunksAfter = driver.getChunks(documentName);
		assertTrue(chunksAfter.size() > 0);
		assertTrue(chunksAfter.size() < chunks.size());

		Collection<Document> documents = driver.getDocuments(documentName);
		assertEquals(1, documents.size());

		Document stored = documents.iterator().next();
		assertEquals(Status.COMPLETE.getStatus(), stored.getStatus());
		assertEquals(chunksAfter.size(), stored.getChunks());

		for( io.labber.kbadm.model.Chunk chunk : chunksAfter ) {
			io.labber.kbadm.model.Metadata metadata = new io.labber.kbadm.model.Metadata(chunk);
			assertEquals(documentName, metadata.getSource());
			assertEquals(stored.getId(), metadata.getParentDocumentId());
		}

		Collection<DocumentChunk> links = driver.getDocumentChunks(stored);
		assertEquals(chunksAfter.size(), links.size());

	}

	/**
	 * Synchronizing empty text leaves the vector store, the document
	 * store, and the chunk links empty.
	 *
	 * @throws Exception
	 */
	@Test
	public void testSynchronizeTextWithoutText() throws Exception {

		String documentName = "SynchronizerTest Empty Transcription.txt";

		DocumentSynchronizer synchronizer = this.getSynchronizer();

		synchronizer.synchronizeText(documentName, "   ");

		PgVectorStoreDriverImpl driver = this.getDriver();

		Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
		assertTrue((chunks == null) || (chunks.isEmpty()));

		Collection<Document> documents = driver.getDocuments(documentName);
		assertTrue((documents == null) || (documents.isEmpty()));

	}

}