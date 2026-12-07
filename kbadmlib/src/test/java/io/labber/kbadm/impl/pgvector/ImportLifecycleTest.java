//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.impl.pgvector;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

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
import io.labber.kbadm.impl.pgvector.PgVectorStoreConfigImpl;
import io.labber.kbadm.impl.pgvector.PgVectorStoreDriverImpl;
import io.labber.kbadm.impl.pgvector.PgVectorStoreImpl;
import io.labber.kbadm.impl.pgvector.PgVectorStoreMetadataImpl;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.Metadata;
import io.labber.kbadm.model.Status;
import io.labber.kbadm.synchronize.DocumentSynchronizer;
import io.labber.kbadm.synchronize.ImportContext;
import io.labber.test.TestEmbeddingModel;
import io.labber.test.TestKnowledgeBase;
import io.labber.test.TestKnowledgeBaseTest;

/**
 * Integration test for the import lifecycle of DocumentSynchronizer
 * against the pgvector backend: an ImportContext carrying path-derived
 * tags, the file's own created/modified timestamps, and the SHA-256
 * content hash is threaded through the full file synchronization and
 * verified in all three tables of the lifecycle.
 *
 * The test runs against a dedicated "testkb_importlifecycle" schema on
 * the pgsql02 test database, created fresh for every test and destroyed
 * afterwards; nothing outside the schema is touched.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class ImportLifecycleTest extends TestKnowledgeBaseTest {

	/**
	 * The dedicated test schema; created before each test and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb_importlifecycle";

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

	/**
	 * A synchronizer with a small chunk size so the ingest tests get
	 * several chunks out of a short document.
	 *
	 * @return
	 * @throws KBException
	 */
	public DocumentSynchronizer getSynchronizer() throws KBException {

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
	 * Write a short multi-sentence text file for the import tests.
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
	 * The SHA-256 hex digest of a file's content.
	 *
	 * @param file the file to hash
	 * @return
	 * @throws Exception
	 */
	protected String sha256(
		File file
	) throws Exception {

		java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
		try( java.io.InputStream in = Files.newInputStream(file.toPath()) ) {
			byte[] buffer = new byte[65536];
			int read;
			while( (read = in.read(buffer)) >= 0 ) {
				digest.update(buffer, 0, read);
			}
		}
		StringBuilder hex = new StringBuilder();
		for( byte b : digest.digest() ) {
			hex.append(String.format("%02x", b));
		}
		return hex.toString();

	}

	/**
	 * Synchronizing a file with an import context stamps the file's
	 * own created/modified timestamps, the content hash, and the tags
	 * into the document row, registers the tags in the normalized tag
	 * tables, and stamps the tags into every chunk's metadata.
	 *
	 * @throws Exception
	 */
	@Test
	public void testImportContextLifecycle() throws Exception {

		String documentName = "ImportLifecycleTest Document.pdf";

		File file = this.writeTestDocument(documentName);
		try {

			Timestamp created = Timestamp.valueOf("2019-03-14 15:09:26");
			Timestamp modified = Timestamp.valueOf("2024-11-02 08:30:00");

			ImportContext context = new ImportContext()
				.withName(documentName)
				.withTags(Arrays.asList("Books", "Computing", "Shell"))
				.withCreated(created)
				.withModified(modified)
				.withSha256(this.sha256(file));

			DocumentSynchronizer synchronizer = this.getSynchronizer();

			Document document = synchronizer.synchronize(file, context);
			assertEquals(Status.COMPLETE.getStatus(), document.getStatus());

			PgVectorStoreDriverImpl driver = this.getDriver();

			// The document row carries the file's own timestamps, the
			// content hash, and the tag list.
			Collection<Document> documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());

			Document stored = documents.iterator().next();
			assertEquals(created, stored.getCreated());
			assertEquals(modified, stored.getModified());
			assertNotNull(stored.getTimestamp());
			assertEquals(context.getSha256(), stored.getSha256());
			assertNotNull(stored.getTags());
			assertEquals(Arrays.asList("Books", "Computing", "Shell"), stored.getTags());

			// The description carries the import time so versions
			// of the same document stay distinguishable.
			assertNotNull(stored.getDescription());
			assertTrue(
				"Imported ".length() + stored.getDescription(),
				stored.getDescription().startsWith("Imported ")
			);

			// The tags are registered in the normalized tag tables.
			Collection<String> tags = driver.getTags(stored);
			assertEquals(3, tags.size());
			assertTrue(tags.contains("Books"));
			assertTrue(tags.contains("Computing"));
			assertTrue(tags.contains("Shell"));

			// Every embedded chunk carries the tags alongside the
			// lifecycle metadata.
			Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);
			assertEquals(stored.getChunks(), chunks.size());

			for( io.labber.kbadm.model.Chunk chunk : chunks ) {
				Metadata metadata = new Metadata(chunk);
				assertEquals(documentName, metadata.getSource());
				assertEquals(stored.getId(), metadata.getParentDocumentId());
				assertNotNull(metadata.getTags());
				assertEquals(Arrays.asList("Books", "Computing", "Shell"), metadata.getTags());
			}

			// The hash lookup finds the registered document.
			Document byHash = driver.findDocumentBySha256(context.getSha256());
			assertNotNull(byHash);
			assertEquals(stored.getId(), byHash.getId());

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

	/**
	 * Synchronizing a file whose content hash is already registered
	 * Complete is a content-level dedup hit: the document is skipped
	 * and the registered document is returned, even under a different
	 * name.
	 *
	 * @throws Exception
	 */
	@Test
	public void testImportSha256Dedup() throws Exception {

		String documentName = "ImportLifecycleTest Dedup Source.pdf";

		File file = this.writeTestDocument(documentName);
		try {

			ImportContext context = new ImportContext()
				.withName(documentName)
				.withTags(Arrays.asList("Books"))
				.withCreated(Timestamp.valueOf("2019-03-14 15:09:26"))
				.withModified(Timestamp.valueOf("2024-11-02 08:30:00"))
				.withSha256(this.sha256(file));

			DocumentSynchronizer synchronizer = this.getSynchronizer();

			Document document = synchronizer.synchronize(file, context);
			assertEquals(Status.COMPLETE.getStatus(), document.getStatus());

			// The very same content posted under a different name is
			// a dedup hit: no second document row is created.
			ImportContext copy = new ImportContext()
				.withName("ImportLifecycleTest Dedup Copy.pdf")
				.withTags(Arrays.asList("ToSort"))
				.withCreated(Timestamp.valueOf("2025-01-01 00:00:00"))
				.withModified(Timestamp.valueOf("2025-01-01 00:00:00"))
				.withSha256(this.sha256(file));

			Document same = synchronizer.synchronize(file, copy);
			assertEquals(Status.COMPLETE.getStatus(), same.getStatus());
			assertEquals(document.getId(), same.getId());

			PgVectorStoreDriverImpl driver = this.getDriver();

			Collection<Document> copies = driver.getDocuments("ImportLifecycleTest Dedup Copy.pdf");
			assertTrue((copies == null) || (copies.isEmpty()));

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

	/**
	 * Synchronizing a file whose name and modified time match a
	 * Complete registration is skipped without repair: the ToSort
	 * re-import rule. The stored row is left exactly as it is.
	 *
	 * @throws Exception
	 */
	@Test
	public void testImportNameAndModifiedDedup() throws Exception {

		String documentName = "ImportLifecycleTest Resorted Document.pdf";

		File file = this.writeTestDocument(documentName);
		try {

			Timestamp modified = Timestamp.valueOf("2024-11-02 08:30:00");

			ImportContext context = new ImportContext()
				.withName(documentName)
				.withTags(Arrays.asList("Books"))
				.withCreated(Timestamp.valueOf("2019-03-14 15:09:26"))
				.withModified(modified);

			DocumentSynchronizer synchronizer = this.getSynchronizer();

			Document document = synchronizer.synchronize(file, context);
			assertEquals(Status.COMPLETE.getStatus(), document.getStatus());

			PgVectorStoreDriverImpl driver = this.getDriver();

			Collection<Document> documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());
			Document stored = documents.iterator().next();

			Collection<io.labber.kbadm.model.Chunk> chunks = driver.getChunks(documentName);

			// The same file version, posted again from ToSort under a
			// different tag set: the document is skipped, its chunk
			// rows stay the very same, and its row is untouched.
			ImportContext resorted = new ImportContext()
				.withName(documentName)
				.withTags(Arrays.asList("ToSort"))
				.withCreated(Timestamp.valueOf("2019-03-14 15:09:26"))
				.withModified(modified);

			Document same = synchronizer.synchronize(file, resorted);
			assertEquals(Status.COMPLETE.getStatus(), same.getStatus());
			assertEquals(stored.getId(), same.getId());

			Collection<io.labber.kbadm.model.Chunk> chunksAfter = driver.getChunks(documentName);
			assertEquals(chunks.size(), chunksAfter.size());

			documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());
			assertEquals(modified, documents.iterator().next().getModified());

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

	/**
	 * Re-synchronizing a registered document whose content changed
	 * reconciles it: the fresh chunks replace the stale ones, and the
	 * document row is updated in place with the new import
	 * metadata.
	 *
	 * @throws Exception
	 */
	@Test
	public void testImportChangedContentUpdatesRow() throws Exception {

		String documentName = "ImportLifecycleTest Changed Document.pdf";

		File file = this.writeTestDocument(documentName);
		try {

			Timestamp modified = Timestamp.valueOf("2024-11-02 08:30:00");

			ImportContext context = new ImportContext()
				.withName(documentName)
				.withTags(Arrays.asList("Books", "Computing"))
				.withCreated(Timestamp.valueOf("2019-03-14 15:09:26"))
				.withModified(modified)
				.withSha256(this.sha256(file));

			DocumentSynchronizer synchronizer = this.getSynchronizer();

			synchronizer.synchronize(file, context);

			// Overwrite the file with different content and a new
			// modified time: the reconcile step re-ingests it and the
			// document row is updated with the fresh metadata.
			Files.writeString(
				file.toPath(), 
				"Entirely new content for the changed document, written after the first synchronization ran against the original file content.", 
				StandardCharsets.UTF_8
			);

			Timestamp changed = Timestamp.valueOf("2025-06-01 12:00:00");

			ImportContext updated = new ImportContext()
				.withName(documentName)
				.withTags(Arrays.asList("Books", "Computing", "Updated"))
				.withCreated(Timestamp.valueOf("2019-03-14 15:09:26"))
				.withModified(changed)
				.withSha256(this.sha256(file));

			Document document = synchronizer.synchronize(file, updated);
			assertEquals(Status.COMPLETE.getStatus(), document.getStatus());

			PgVectorStoreDriverImpl driver = this.getDriver();

			Collection<Document> documents = driver.getDocuments(documentName);
			assertEquals(1, documents.size());

			Document stored = documents.iterator().next();
			assertEquals(changed, stored.getModified());
			assertEquals(updated.getSha256(), stored.getSha256());

			List<String> tags = new java.util.ArrayList<String>(driver.getTags(stored));
			assertTrue(tags.contains("Updated"));

		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

}