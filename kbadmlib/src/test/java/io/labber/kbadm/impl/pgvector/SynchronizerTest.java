//
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.impl.pgvector;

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

import io.labber.kbadm.KBException;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.model.Status;
import io.labber.kbadm.synchronize.DocumentSynchronizer;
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

	}

	// Bean references go here.

	@Autowired
	DataSource dataSource;

	@Autowired
	JdbcTemplate jdbcTemplate;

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
			null, // the vector store is not used for document synchronization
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

}