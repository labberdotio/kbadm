//
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.impl.pgvector;

import java.sql.SQLException;
import java.text.SimpleDateFormat;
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
import io.labber.kbadm.validator.DocumentValidator;
import io.labber.test.TestKnowledgeBase;
import io.labber.test.TestKnowledgeBaseTest;

/**
 * Integration test for the document validator against the pgvector
 * backend.
 *
 * The test runs against a dedicated "testkb_validatortest" schema on
 * the pgsql02 test database, created fresh for every test and destroyed
 * afterwards; nothing outside the schema is touched. It seeds synthetic
 * documents through the driver's document writes and checks the
 * validator verdicts: Complete for a fully linked document,
 * Inconsistent when a chunk link is missing.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class ValidatorTest extends TestKnowledgeBaseTest {

	/**
	 * The dedicated test schema; created before each test and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb_validatortest";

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
	// public ValidatorTest(String testName) {
	// 	super(testName);
	// }

	/**
	 * @return the suite of tests being tested
	 */
	// public static Test suite() {
	// 	return new TestSuite(ValidatorTest.class);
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
	 * store are not used by the validator tests.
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
			null, // the chat client is not used by the validator tests
			null, // the vector store is not used by the validator tests
			new PgVectorStoreImpl(
				config, 
				new PgVectorStoreMetadataImpl()
			)
		);

		return driver;
	}

	/**
	 * Seed a synthetic document in the clean namespace: chunks in the
	 * vector store, a document_store row, and one document_chunk link
	 * per chunk, all registered through the driver.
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

	public Document checkDocument(
		Document document, 
		Collection<Chunk> chunks, 
		Collection<DocumentChunk> documentChunks
	) throws SQLException, KBException {

		System.out.println(" Chunk check for document: " + document.getName() + ", " + document.getId());
		System.out.println(chunks.size());
		System.out.println(documentChunks.size());

		DocumentValidator validator = new DocumentValidator(
			document, 
			chunks, 
			documentChunks
		);

		// return 
		Document check = validator.validate();

		SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
		System.out.println(" Chunk check for document: " + document + ": " + check.getStatus().toString() + ", " + check.getReason().toString() + ", " + dateFormat.format(check.getTimestamp()));

		return check;
	}

	public Collection<Document> checkDocument(
			String documentName
		) throws SQLException, KBException {

		PgVectorStoreDriverImpl driver = this.getDriver();

		Collection<Document> checks = new ArrayList<Document>();

		if( documentName == null ) {
			return checks;
		}

		Collection<Document> documents = driver.getDocuments(documentName);
		if( (documents != null) && (documents.size() > 0) ) {
			for( Document document : documents ) {
				if( (document != null) && (document.getName() != null) && (document.getId() != null) ) {
					Document check = this.checkDocument(
						document, 
						driver.runChunkStatement(
							"SELECT * FROM vector_store WHERE metadata->>'source' = '" + document.getName().replace("'", "''") + "';"
						), 
						driver.runDocumentChunkStatement(
							"SELECT * FROM document_chunk WHERE document_id = '" + document.getId().replace("'", "''") + "';"
						)
					);
					checks.add(check);
				}
			}
		}

		return checks;
	}

	/**
	 * The validator judges a fully seeded document Complete: one
	 * document_store row, one link per chunk, and matching chunk
	 * metadata.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testValidateDocument() throws SQLException, KBException {

		String documentName = "ValidatorTest Document.txt";

		String documentId = this.seedDocument(documentName, 3);

		Collection<Document> checks = this.checkDocument(documentName);
		assertNotNull(checks);
		assertEquals(1, checks.size());

		Document check = checks.iterator().next();
		assertEquals(Status.COMPLETE.getStatus(), check.getStatus());

		// The seeded row is the only one the check ran against.
		assertEquals(documentId, check.getId());

	}

	/**
	 * A document missing a chunk link is judged Inconsistent, which is
	 * the repairable verdict the repairer works with.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testValidateInconsistentDocument() throws SQLException, KBException {

		String documentName = "ValidatorTest Broken Document.txt";

		String documentId = this.seedDocument(documentName, 3);

		// Drop one chunk link so the link count no longer matches the
		// chunk count.
		this.jdbcTemplate.update(
			"DELETE FROM document_chunk WHERE document_id = ? AND vector_id = (SELECT id FROM vector_store WHERE metadata->>'parent_document_id' = ? LIMIT 1)", 
			UUID.fromString(documentId), 
			documentId
		);

		Collection<Document> checks = this.checkDocument(documentName);
		assertNotNull(checks);
		assertEquals(1, checks.size());

		Document check = checks.iterator().next();
		assertEquals(Status.INCONSISTENT.getStatus(), check.getStatus());

	}

	/**
	 * An unknown document name yields no checks.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testValidateUnknownDocument() throws SQLException, KBException {

		Collection<Document> checks = this.checkDocument("NoSuch Document.txt");
		assertNotNull(checks);
		assertEquals(0, checks.size());

	}

}