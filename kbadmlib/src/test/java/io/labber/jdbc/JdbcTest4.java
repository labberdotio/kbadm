//
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.jdbc;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;
import org.springframework.test.context.support.AnnotationConfigContextLoader;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import io.labber.kbadm.KBException;
import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.Metadata;
import io.labber.kbadm.model.Status;
import io.labber.kbadm.model.rowmapper.ChunkRowMapper;
import io.labber.kbadm.model.rowmapper.DocumentRowMapper;
import io.labber.kbadm.validator.DocumentValidator;
import io.labber.test.TestKnowledgeBase;
import io.labber.test.TestKnowledgeBaseTest;

/**
 * Integration test for the reference document write path: validate the
 * chunks of a document with DocumentValidator, register the document in
 * document_store, and link every chunk in document_chunk.
 *
 * The test runs against a dedicated "testkb_jdbctest4" schema on the
 * pgsql02 test database, created fresh for every test and destroyed
 * afterwards; nothing outside the schema is touched. It seeds synthetic
 * chunks with stamped metadata and runs the check/insert flow against
 * them.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
// public class JdbcTest4 extends TestCase {
public class JdbcTest4 extends TestKnowledgeBaseTest {

	/**
	 * The dedicated test schema; created before each test and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb_jdbctest4";

	@Configuration
	static class ContextConfiguration {

		// Bean definitions go here.

		@Bean
		public DataSource dataSource() {

			// Pin every connection to the test schema; the test SQL uses
			// unqualified table names.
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

	/**
	 * Create the test case
	 *
	 * @param testName name of the test case
	 */
	// public JdbcTest(String testName) {
	// 	super(testName);
	// }

	/**
	 * @return the suite of tests being tested
	 */
	// public static Test suite() {
	// 	return new TestSuite(JdbcTest.class);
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

	/**
	 * 
	 * @param resultSet
	 * @return
	 * @throws SQLException
	 */
	protected Collection<Map<String, Object>> convert(ResultSet resultSet) throws SQLException {

		// long startTime = System.currentTimeMillis();

		ResultSet contentrs = resultSet;
		ResultSetMetaData contentrsmd = contentrs.getMetaData();

		Collection<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
		while (contentrs.next()) {

			Map<String, Object> row = null;
			row = new HashMap<String, Object>();

			for (int i = 1; i <= contentrsmd.getColumnCount(); i++) {
				row.put(contentrsmd.getColumnName(i), contentrs.getObject(i));
			}

			rows.add(row);
		}

		// String pctx = "convert";
		// this.fnPerformanceTiming(pctx, startTime, state);

		return rows;
	}

	/**
	 * 
	 * @param statment
	 * @return
	 * @throws SQLException
	 */
	protected Collection<Map<String, Object>> runStatement(String statment) throws SQLException {

		Connection conn = null;
		PreparedStatement stmt = null;
		ResultSet rs = null;
		Collection<Map<String, Object>> rsdata = null;
		try {
			conn = this.jdbcTemplate.getDataSource().getConnection();
			stmt = conn.prepareStatement(statment);
			rs = stmt.executeQuery();
			rsdata = this.convert(rs);
		} catch (Exception e) {
			e.printStackTrace();
		} finally {
			if( rs != null ) {
				try { rs.close(); } catch (SQLException e) { /* log error */ }
			}
			if( stmt != null ) {
				try { stmt.close(); } catch (SQLException e) { /* log error */ }
			}
			if( conn != null ) {
				try { conn.close(); } catch (SQLException e) { /* log error */ }
			}
		}

		return rsdata;
	}

	/**
	 * 
	 * @param statment
	 * @return
	 * @throws SQLException
	 */
	protected Collection<Chunk> runChunkStatement(String statment) throws SQLException {

		Connection conn = null;
		PreparedStatement stmt = null;
		ResultSet rs = null;
		Collection<Chunk> list = null;
		try {

			JdbcTemplate tmpl = this.jdbcTemplate;
			PreparedStatementCreator psc = new PreparedStatementCreator() {
				@Override
				public PreparedStatement createPreparedStatement(Connection con) throws SQLException {
					PreparedStatement ps = con.prepareCall(statment);
					return ps;
				}
			};

			list = tmpl.query(psc, new ChunkRowMapper());

		} catch (Exception e) {
			e.printStackTrace();
		} finally {
			if( rs != null ) {
				try { rs.close(); } catch (SQLException e) { /* log error */ }
			}
			if( stmt != null ) {
				try { stmt.close(); } catch (SQLException e) { /* log error */ }
			}
			if( conn != null ) {
				try { conn.close(); } catch (SQLException e) { /* log error */ }
			}
		}

		return list;
	}

	/**
	 * 
	 * @param statment
	 * @return
	 * @throws SQLException
	 */
	protected Collection<Document> runDocumentStatement(String statment) throws SQLException {

		Connection conn = null;
		PreparedStatement stmt = null;
		ResultSet rs = null;
		Collection<Document> list = null;
		try {

			JdbcTemplate tmpl = this.jdbcTemplate;
			PreparedStatementCreator psc = new PreparedStatementCreator() {
				@Override
				public PreparedStatement createPreparedStatement(Connection con) throws SQLException {
					PreparedStatement ps = con.prepareCall(statment);
					return ps;
				}
			};

			list = tmpl.query(psc, new DocumentRowMapper());

		} catch (Exception e) {
			e.printStackTrace();
		} finally {
			if( rs != null ) {
				try { rs.close(); } catch (SQLException e) { /* log error */ }
			}
			if( stmt != null ) {
				try { stmt.close(); } catch (SQLException e) { /* log error */ }
			}
			if( conn != null ) {
				try { conn.close(); } catch (SQLException e) { /* log error */ }
			}
		}

		return list;
	}

	public String[] getDocumentNames() {

		String[] documents = {
			"JdbcTest4 Document One.txt", 
			"JdbcTest4 Document Two.txt", 
			"JdbcTest4 Document Three.txt", 
		};

		return documents;
	}

	public Document checkDocument(String document) throws SQLException, KBException {

		String documentName = document;
		String documentId = null;

		Collection<Chunk> list = this.runChunkStatement(
			"SELECT * FROM vector_store WHERE metadata->>'source' = '" + document.replace("'", "''") + "';"
		);

		if( (list != null) && (!list.isEmpty()) ) {
			documentId = new Metadata(list.iterator().next().getMetadata()).getParentDocumentId();
		}

		DocumentValidator validator = new DocumentValidator(
			new Document().withName(documentName).withDescription(documentName).withId(documentId), 
			list
		);

		// return 
		Document doc = validator.validate();

		DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
		SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
		System.out.println(" Chunk check for document: " + document + ": " + doc.getStatus().toString() + ", " + doc.getReason().toString() + ", " + dateFormat.format(doc.getTimestamp()));

		Collection<Document> list2 = this.runDocumentStatement("SELECT * FROM document_store WHERE name = '" + document.replace("'", "''") + "' LIMIT 100;");
		if( (list2 != null) && (list2.size() > 0) ) {
			System.out.println(" Document " + document + " already exists, skip insert");
		} else {
			System.out.println(" Document " + document + " does not exist, inserting");
			this.insertDocument(doc, list);
		}

		return doc;
	}

	public void insertDocument(Document document, Collection<Chunk> list) {

		if( document == null ) {
			System.out.println(" Document is invalid, skip insert");
			return;
		}

		if( document.getName() == null ) {
			System.out.println(" Document is invalid, skip insert");
			return;
		}

		if( document.getId() == null ) {
			System.out.println(" Document is invalid, skip insert");
			return;
		}

		if( list == null ) {
			System.out.println(" Document is empty, skip insert");
			return;
		}

		if( list.size() == 0 ) {
			System.out.println(" Document is empty, skip insert");
			return;
		}

		for( Chunk chunk : list ) {

			if( chunk == null ) {
				System.out.println(" Document chunk is invalid, skip insert");
				return;
			}

			if( chunk.getId() == null ) {
				System.out.println(" Document chunk is invalid, skip insert");
				return;
			}

		}

		String SQL_INSERT1 = "INSERT INTO document_store(id, name, description, chunks, total, status, reason, created, modified, timestamp) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

		try (
			Connection conn = this.jdbcTemplate.getDataSource().getConnection();
			PreparedStatement pstmt = conn.prepareStatement(SQL_INSERT1, Statement.RETURN_GENERATED_KEYS)
		) {

			Date date1 = new Date(System.currentTimeMillis());

			pstmt.setObject(1, UUID.fromString(document.getId()));
			pstmt.setString(2, document.getName());
			pstmt.setString(3, document.getDescription());
			pstmt.setInt(4, document.getChunks());
			pstmt.setInt(5, document.getTotal());
			pstmt.setString(6, document.getStatus());
			pstmt.setString(7, document.getReason());
			pstmt.setDate(8, date1); // document.getCreated());
			pstmt.setDate(9, date1); // document.getModified());
			pstmt.setDate(10, date1); // document.getTimestamp());

			int affectedRows = pstmt.executeUpdate();
			System.out.println(affectedRows + " document insert row(s) affected.");

		} catch (SQLException e) {
			e.printStackTrace();
		}

		for( Chunk chunk : list ) {

			String SQL_INSERT2 = "INSERT INTO document_chunk(document_id, vector_id, timestamp) VALUES(?, ?, ?)";

			try (
				Connection conn = this.jdbcTemplate.getDataSource().getConnection();
				PreparedStatement pstmt = conn.prepareStatement(SQL_INSERT2, Statement.RETURN_GENERATED_KEYS)
			) {

				Date date2 = new Date(System.currentTimeMillis());

				pstmt.setObject(1, UUID.fromString(document.getId()));
				pstmt.setObject(2, UUID.fromString(chunk.getId()));
				pstmt.setDate(3, date2); // chunk.getTimestamp());

				int affectedRows = pstmt.executeUpdate();
				System.out.println(affectedRows + " chunk insert row(s) affected.");

			} catch (SQLException e) {
				e.printStackTrace();
			}

		}

	}

	/**
	 * The check/insert flow registers every seeded document: the
	 * validator verdict is Complete, one document_store row exists, and
	 * every chunk is linked in document_chunk.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testSimple5() throws SQLException, KBException {

		String[] documents = this.getDocumentNames();

		int[] chunkCounts = { 2, 3, 4 };

		DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
		SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

		for( int i = 0; i < documents.length; i++ ) {
			TestKnowledgeBase.insertTestDocument(
				this.jdbcTemplate, 
				documents[i], 
				chunkCounts[i]
			);
		}

		for( int i = 0; i < documents.length; i++ ) {

			String document = documents[i];

			Document check = this.checkDocument(document);

			// if( !check.getStatus().toString().equalsIgnoreCase(Status.COMPLETE.toString()) ) {
			System.out.println(" Chunk check for document: " + document + ": " + check.getStatus().toString() + ", " + check.getReason().toString() + ", " + dateFormat.format(check.getTimestamp()));
			// }

			assertEquals(Status.COMPLETE.getStatus(), check.getStatus());

			Collection<Document> stored = this.runDocumentStatement(
				"SELECT * FROM document_store WHERE name = '" + document.replace("'", "''") + "';"
			);
			assertNotNull(stored);
			assertEquals(1, stored.size());

			Collection<Map<String, Object>> links = this.runStatement(
				"SELECT * FROM document_chunk WHERE document_id = '" + stored.iterator().next().getId() + "';"
			);
			assertNotNull(links);
			assertEquals(chunkCounts[i], links.size());

		}

	}

	/**
	 * Running the check/insert flow a second time skips the insert: no
	 * duplicate document_store rows and no duplicate chunk links.
	 *
	 * @throws SQLException
	 * @throws KBException
	 */
	@Test
	public void testSimple6() throws SQLException, KBException {

		String document = "JdbcTest4 Twice Document.txt";
		int chunkCount = 3;

		TestKnowledgeBase.insertTestDocument(
			this.jdbcTemplate, 
			document, 
			chunkCount
		);

		this.checkDocument(document);
		this.checkDocument(document);

		Collection<Document> stored = this.runDocumentStatement(
			"SELECT * FROM document_store WHERE name = '" + document + "';"
		);
		assertNotNull(stored);
		assertEquals(1, stored.size());

		Collection<Map<String, Object>> links = this.runStatement(
			"SELECT * FROM document_chunk WHERE document_id = '" + stored.iterator().next().getId() + "';"
		);
		assertNotNull(links);
		assertEquals(chunkCount, links.size());

	}

}