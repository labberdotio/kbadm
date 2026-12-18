//
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.impl.pgvector;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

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

import io.labber.kbadm.KBException;
import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.model.Status;
import io.labber.test.TestKnowledgeBase;
import io.labber.test.TestKnowledgeBaseTest;

/**
 * Integration test for the driver's typed document, chunk, and
 * document chunk lookups against the pgvector backend.
 *
 * The test runs against a dedicated "testkb_querytest2" schema on the
 * pgsql02 test database, created fresh for every test and destroyed
 * afterwards; nothing outside the schema is touched. It seeds a
 * synthetic document through the driver's document writes and verifies
 * that the typed lookups return the seeded rows.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class QueryTest2 extends TestKnowledgeBaseTest {

	/**
	 * The dedicated test schema; created before each test and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb_querytest2";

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

	/**
	 * Create the test case
	 *
	 * @param testName name of the test case
	 */
	// public QueryTest2(String testName) {
	// 	super(testName);
	// }

	/**
	 * @return the suite of tests being tested
	 */
	// public static Test suite() {
	// 	return new TestSuite(QueryTest2.class);
	// }

	/**
	 * 
	 */
	// public void setUp() {
	// 	// Configurator.setAllLevels("", Level.ALL); 
	// }

	// @Before
	// public void setUp() {
	// 	Configurator.setAllLevels("", Level.ALL);
	// }

	@Override
	public String getTestSchemaName() {
		return TEST_SCHEMA;
	}

	/**
	 * A driver bound to the test schema; the chat client and the vector
	 * store are not used by the typed lookups.
	 *
	 * @return
	 * @throws KBException
	 */
	public PgVectorStoreDriverImpl getDriver() throws KBException {

		PgVectorStoreConfigImpl config = new PgVectorStoreConfigImpl();
		config.schemaName = TEST_SCHEMA;
		config.dimensions = TestKnowledgeBase.DIMENSIONS;

		PgVectorStoreDriverImpl driver = new PgVectorStoreDriverImpl(
			this.jdbcTemplate, 
			null, // the chat client is not used by the typed lookups
			null, // the vector store is not used by the typed lookups
			new PgVectorStoreImpl(
				config, 
				new PgVectorStoreMetadataImpl()
			)
		);

		return driver;
	}

	/**
	 * Seed a complete synthetic document in the clean namespace: chunks
	 * in the vector store, a document_store row, and one document_chunk
	 * link per chunk, all registered through the driver.
	 *
	 * @param documentName the source document name
	 * @param chunkCount the number of chunks to seed
	 * @return the id of the seeded document
	 * @throws KBException
	 */
	public String seedDocument(
		String documentName, 
		int chunkCount
	) throws KBException {

		PgVectorStoreDriverImpl driver = this.getDriver();

		String documentId = UUID.randomUUID().toString();

		List<String> chunkIds = new ArrayList<String>();
		for( int i = 0; i < chunkCount; i++ ) {
			chunkIds.add(
				TestKnowledgeBase.insertTestChunk(
					this.jdbcTemplate, 
					documentName, 
					documentId, 
					i, 
					chunkCount
				)
			);
		}

		driver.insertDocument(
			new Document()
				.withId(documentId)
				.withName(documentName)
				.withDescription(documentName)
				.withChunks(chunkCount)
				.withTotal(chunkCount)
				.withStatus(Status.COMPLETE.getStatus())
				.withReason("Seeded test document")
		);

		for( String chunkId : chunkIds ) {
			driver.insertDocumentChunk(
				new DocumentChunk()
					.withDocumentId(documentId)
					.withVectorId(chunkId)
			);
		}

		return documentId;

	}

	/**
	 * The typed document lookup finds the seeded document by name and
	 * nothing for an unknown name in the clean namespace.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testDocumentQuery() throws SQLException, KBException {

		PgVectorStoreDriverImpl driver = this.getDriver();

		String documentName = "QueryTest2 Document.txt";

		// The clean namespace sees nothing before the seed.
		assertEquals(0, driver.getDocuments(documentName).size());

		String documentId = this.seedDocument(documentName, 3);

		Collection<Document> list = driver.getDocuments(documentName);
		assertEquals(1, list.size());

		Document document = list.iterator().next();
		assertEquals(documentId, document.getId());
		assertEquals(documentName, document.getName());

	}

	/**
	 * The typed chunk lookup by document name returns the seeded
	 * chunks.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testChunkQuery() throws SQLException, KBException {

		PgVectorStoreDriverImpl driver = this.getDriver();

		String documentName = "QueryTest2 Document.txt";

		this.seedDocument(documentName, 3);

		Collection<Chunk> list = driver.getChunks(documentName);
		assertEquals(3, list.size());

		for( Chunk chunk : list ) {
			assertNotNull(chunk.getId());
			assertNotNull(chunk.getContent());
		}

		// An unknown source finds nothing.
		assertEquals(0, driver.getChunks("NoSuch Document.txt").size());

	}

	/**
	 * The typed chunk lookup by document returns the seeded chunks of
	 * that document.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testChunkQuery2() throws SQLException, KBException {

		PgVectorStoreDriverImpl driver = this.getDriver();

		String documentName = "QueryTest2 Document.txt";

		String documentId = this.seedDocument(documentName, 3);

		Collection<Chunk> list = driver.getChunks(new Document().withId(documentId));
		assertEquals(3, list.size());

		for( Chunk chunk : list ) {
			assertNotNull(chunk.getId());
			assertNotNull(chunk.getContent());
		}

	}

	/**
	 * The typed document chunk lookup returns one link per seeded
	 * chunk.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testDocumentChunkQuery() throws SQLException, KBException {

		PgVectorStoreDriverImpl driver = this.getDriver();

		String documentName = "QueryTest2 Document.txt";

		String documentId = this.seedDocument(documentName, 3);

		Collection<DocumentChunk> list = driver.getDocumentChunks(new Document().withId(documentId));
		assertEquals(3, list.size());

		for( DocumentChunk chunk : list ) {
			assertEquals(documentId, chunk.getDocumentId());
			assertNotNull(chunk.getVectorId());
		}

	}

}