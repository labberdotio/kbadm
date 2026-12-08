//
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.impl.pgvector;

import java.util.Collections;
import java.util.Collection;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;
import org.springframework.test.context.support.AnnotationConfigContextLoader;

import static org.junit.Assert.assertEquals;

import io.labber.kbadm.KBException;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.model.Status;
import io.labber.kbadm.synchronize.DocumentSynchronizer;

/**
 * Integration test for DocumentSynchronizer against the pgvector backend.
 *
 * The test runs against a dedicated "testkb" schema on the pgsql02 test
 * database. It sets up a complete knowledge base from scratch (a vector
 * store plus the document_store and document_chunk tables), inserts
 * synthetic chunks with stamped metadata, synchronizes the document by
 * name, verifies that the document store row and the chunk links are
 * created with a Complete verdict, and finally destroys the whole schema.
 * The driver's SQL is not schema-qualified, so the test datasource pins
 * search_path to testkb; nothing outside the schema is touched.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
public class SynchronizerTest {

	/**
	 * The dedicated test schema; created before the tests and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb";

	/**
	 * The embedding dimension count for the test vector store; the test
	 * controls the schema, so it does not depend on the dimensions of
	 * any live knowledge base.
	 */
	public static final int TEST_DIMENSIONS = 768;

	@Configuration
	static class ContextConfiguration {

		// Bean definitions go here.

		@Bean
		public DataSource dataSource() {

			DataSourceBuilder dataSourceBuilder = DataSourceBuilder.create();
			dataSourceBuilder.driverClassName("org.postgresql.Driver");
			// Pin every connection to the test schema first, with public
			// as fallback so the vector type (installed there by the
			// pgvector extension) resolves; the driver's SQL uses
			// unqualified table names.
			dataSourceBuilder.url(
				"jdbc:postgresql://10.88.88.197:5432/pgvector_db?currentSchema=" + TEST_SCHEMA + ",public"
			);
			dataSourceBuilder.username("postgres");
			dataSourceBuilder.password("postgres");

			return dataSourceBuilder.build();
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
	 * Create the testkb schema with a complete knowledge base: the
	 * vector store, the document store, and the document chunk link
	 * table. Drops any leftover schema from a previous run first.
	 *
	 * @throws Exception
	 */
	@BeforeClass
	public static void setUpKnowledgeBase() throws Exception {

		JdbcTemplate setup = getSetupJdbcTemplate();

		setup.execute("DROP SCHEMA IF EXISTS " + TEST_SCHEMA + " CASCADE");
		setup.execute("CREATE SCHEMA " + TEST_SCHEMA);
		setup.execute("CREATE EXTENSION IF NOT EXISTS vector");

		setup.execute(
			"CREATE TABLE " + TEST_SCHEMA + ".vector_store ("
				+ " id UUID DEFAULT gen_random_uuid() PRIMARY KEY,"
				+ " content TEXT,"
				+ " metadata JSON,"
				+ " embedding VECTOR(" + TEST_DIMENSIONS + ")"
				+ ")"
		);

		setup.execute(
			"CREATE TABLE " + TEST_SCHEMA + ".document_store ("
				+ " id UUID DEFAULT gen_random_uuid() PRIMARY KEY,"
				+ " name VARCHAR(255) NOT NULL,"
				+ " description TEXT,"
				+ " chunks INT,"
				+ " total INT,"
				+ " status VARCHAR(255),"
				+ " reason TEXT,"
				+ " created TIMESTAMPTZ,"
				+ " modified TIMESTAMPTZ,"
				+ " timestamp TIMESTAMPTZ"
				+ ")"
		);

		setup.execute(
			"CREATE TABLE " + TEST_SCHEMA + ".document_chunk ("
				+ " document_id UUID REFERENCES " + TEST_SCHEMA + ".document_store(id) NOT NULL,"
				+ " vector_id UUID REFERENCES " + TEST_SCHEMA + ".vector_store(id) NOT NULL,"
				+ " timestamp TIMESTAMPTZ"
				+ ")"
		);

	}

	/**
	 * Destroy the test schema and everything in it.
	 *
	 * @throws Exception
	 */
	@AfterClass
	public static void tearDownKnowledgeBase() throws Exception {

		JdbcTemplate setup = getSetupJdbcTemplate();

		setup.execute("DROP SCHEMA IF EXISTS " + TEST_SCHEMA + " CASCADE");

	}

	/**
	 * A standalone template for the schema setup and teardown; it must
	 * not depend on the test schema existing, so it connects with the
	 * default search_path and fully qualifies every statement.
	 *
	 * @return
	 */
	public static JdbcTemplate getSetupJdbcTemplate() {

		DataSourceBuilder dataSourceBuilder = DataSourceBuilder.create();
		dataSourceBuilder.driverClassName("org.postgresql.Driver");
		dataSourceBuilder.url("jdbc:postgresql://10.88.88.197:5432/pgvector_db");
		dataSourceBuilder.username("postgres");
		dataSourceBuilder.password("postgres");

		return new JdbcTemplate(dataSourceBuilder.build());

	}

	/**
	 * A dummy embedding for the synthetic test chunks; the synchronizer
	 * never reads the vectors, it only links them.
	 *
	 * @return
	 */
	public String dummyEmbedding() {
		return "[" + String.join(",", Collections.nCopies(TEST_DIMENSIONS, "0.01")) + "]";
	}

	/**
	 * Insert synthetic chunks into the test vector store, stamped with
	 * the source/parent/index metadata the synchronizer expects.
	 *
	 * @param documentName
	 * @param documentId
	 * @param chunkCount
	 */
	public void insertTestChunks(
		String documentName, 
		String documentId, 
		int chunkCount
	) {

		String embedding = this.dummyEmbedding();

		for( int i = 0; i < chunkCount; i++ ) {

			String metadata = String.format(
				"{\"source\": \"%s\", \"parent_document_id\": \"%s\", \"chunk_index\": %d, \"total_chunks\": %d}", 
				documentName, 
				documentId, 
				i, 
				chunkCount
			);

			this.jdbcTemplate.update(
				"INSERT INTO " + TEST_SCHEMA + ".vector_store(id, content, metadata, embedding) VALUES(?, ?, ?::json, ?::vector)", 
				UUID.randomUUID(), 
				"Test chunk " + i + " for " + documentName, 
				metadata, 
				embedding
			);

		}

	}

	public PgVectorStoreImpl getStore() {

		PgVectorStoreConfigImpl config = new PgVectorStoreConfigImpl();
		config.schemaName = TEST_SCHEMA;
		config.dimensions = TEST_DIMENSIONS;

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
		String documentId = UUID.randomUUID().toString();
		int chunkCount = 3;

		this.insertTestChunks(documentName, documentId, chunkCount);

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
		String documentId = UUID.randomUUID().toString();
		int chunkCount = 2;

		this.insertTestChunks(documentName, documentId, chunkCount);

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