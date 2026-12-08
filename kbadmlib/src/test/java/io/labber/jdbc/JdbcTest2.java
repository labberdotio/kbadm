//
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.jdbc;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;
import org.springframework.test.context.support.AnnotationConfigContextLoader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.labber.test.TestKnowledgeBase;

/**
 * Integration test for the document store DDL: it creates the
 * document_store, document_chunk, and vector_store tables and verifies
 * they exist.
 *
 * The test runs against a dedicated "testkb_jdbctest2" schema on the
 * pgsql02 test database, created fresh for every test and destroyed
 * afterwards; nothing outside the schema is touched. The DDL itself is
 * schema-qualified with the test schema.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
// public class JdbcTest2 extends TestCase {
public class JdbcTest2 {

	/**
	 * The dedicated test schema; created before each test and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb_jdbctest2";

	@Configuration
	static class ContextConfiguration {

		// Bean definitions go here.

		@Bean
		public DataSource dataSource() {

			// Pin every connection to the test schema; the DDL and test
			// SQL use unqualified table names.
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
	 * Drop any leftover test schema before each test.
	 *
	 * @throws SQLException
	 */
	@Before
	public void resetSchema() throws SQLException {

		TestKnowledgeBase.runSetupStatement(
			"DROP SCHEMA IF EXISTS " + TEST_SCHEMA + " CASCADE"
		);

	}

	/**
	 * Destroy the test schema after each test.
	 *
	 * @throws SQLException
	 */
	@After
	public void cleanSchema() throws SQLException {

		TestKnowledgeBase.runSetupStatement(
			"DROP SCHEMA IF EXISTS " + TEST_SCHEMA + " CASCADE"
		);

	}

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
	 * @param createTableSQL
	 * @return
	 * @throws SQLException
	 */
	protected boolean createTable(String createTableSQL) throws SQLException {

		/*
		 * 
		 */
		Connection conn = null;
		Statement stmt = null;
		ResultSet rs = null;
		try {
			conn = this.jdbcTemplate.getDataSource().getConnection();
			stmt = conn.createStatement();
			stmt.executeUpdate(createTableSQL);
			return true;
		} catch( SQLException e ) {
			throw e;
			// return false;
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

	}

	/**
	 * 
	 * @param dropTableSQL
	 * @return
	 * @throws SQLException
	 */
	protected boolean dropTable(String dropTableSQL) throws SQLException {

		/*
		 * 
		 */
		Connection conn = null;
		Statement stmt = null;
		ResultSet rs = null;
		try {
			conn = this.jdbcTemplate.getDataSource().getConnection();
			stmt = conn.createStatement();
			stmt.executeUpdate(dropTableSQL);
			return true;
		} catch( SQLException e ) {
			throw e;
			// return false;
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

	}

	/**
	 * Count how many of the knowledge base tables exist in the test
	 * schema.
	 *
	 * @return
	 * @throws SQLException
	 */
	protected int countTables() throws SQLException {

		Collection<Map<String, Object>> rsdata = this.runStatement(
			"SELECT table_name FROM information_schema.tables WHERE table_schema = '" + TEST_SCHEMA + "';"
		);

		return (rsdata == null) ? 0 : rsdata.size();

	}

	/**
	 * Create the knowledge base tables in the test schema: the vector
	 * store first (the document chunk links reference it), then the
	 * document store and the document chunk link table, with the
	 * columns added incrementally as in the original script.
	 *
	 * @throws SQLException
	 */
	public void createSchema() throws SQLException {

		this.createTable(
			"CREATE SCHEMA IF NOT EXISTS " + TEST_SCHEMA + ";"
		);

		this.createTable(
			"CREATE TABLE IF NOT EXISTS " + TEST_SCHEMA + ".vector_store ("
					+ " id UUID DEFAULT gen_random_uuid() PRIMARY KEY,"
					+ " content TEXT,"
					+ " metadata JSON,"
					+ " embedding VECTOR(" + TestKnowledgeBase.DIMENSIONS + ")"
					+ ");"
		);

		this.createTable(
			"CREATE TABLE IF NOT EXISTS " + TEST_SCHEMA + ".document_store ("
					+ " id UUID DEFAULT gen_random_uuid() PRIMARY KEY,"
					+ " name VARCHAR(255) NOT NULL,"
					+ " description text"
					+ ");"
		);

		this.createTable(
			"CREATE TABLE IF NOT EXISTS " + TEST_SCHEMA + ".document_chunk ("
					+ " document_id UUID REFERENCES " + TEST_SCHEMA + ".document_store(id) NOT NULL,"
					+ " vector_id UUID REFERENCES " + TEST_SCHEMA + ".vector_store(id) NOT NULL"
					+ ");"
		);

		/*
		 * 
		 */

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_chunk ALTER COLUMN document_id SET NOT NULL;"
		);

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_chunk ALTER COLUMN vector_id SET NOT NULL;"
		);

		/*
		 * 
		 */

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_store ADD COLUMN created TIMESTAMPTZ;"
		);

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_store ADD COLUMN modified TIMESTAMPTZ;"
		);

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_store ADD COLUMN timestamp TIMESTAMPTZ;"
		);

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_chunk ADD COLUMN timestamp TIMESTAMPTZ;"
		);

		/*
		 * 
		 */

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_store ADD COLUMN chunks int;"
		);

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_store ADD COLUMN total int;"
		);

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_store ADD COLUMN status VARCHAR(255);"
		);

		this.createTable(
			"ALTER TABLE " + TEST_SCHEMA + ".document_store ADD COLUMN reason text;"
		);

	}

	/**
	 * Destroy the test schema and everything in it.
	 *
	 * @throws SQLException
	 */
	public void destroySchema() throws SQLException {

		this.dropTable(
			"DROP SCHEMA IF EXISTS " + TEST_SCHEMA + " CASCADE;"
		);

	}

	/**
	 * The DDL creates all three knowledge base tables in the test
	 * schema.
	 *
	 * @throws SQLException
	 */
	@Test
	public void testCreateSchema() throws SQLException {

		assertEquals(0, this.countTables());

		this.createSchema();

		assertEquals(3, this.countTables());

	}

	/**
	 * Dropping the schema removes all three tables.
	 *
	 * @throws SQLException
	 */
	@Test
	public void testDestroySchema() throws SQLException {

		this.createSchema();

		assertEquals(3, this.countTables());

		this.destroySchema();

		assertEquals(0, this.countTables());

	}

	/**
	 * The created tables accept and return the lifecycle columns.
	 *
	 * @throws SQLException
	 */
	@Test
	public void testDocumentStoreRoundTrip() throws SQLException {

		this.createSchema();

		String documentId = java.util.UUID.randomUUID().toString();

		this.jdbcTemplate.update(
			"INSERT INTO document_store(id, name, description, chunks, total, status, reason) VALUES(?, ?, ?, ?, ?, ?, ?)", 
			java.util.UUID.fromString(documentId), 
			"JdbcTest2 Document.txt", 
			"JdbcTest2 Document.txt", 
			1, 
			1, 
			"Complete", 
			"1 of 1 chunks linked"
		);

		Collection<Map<String, Object>> rsdata = this.runStatement(
			"SELECT * FROM document_store WHERE name = 'JdbcTest2 Document.txt';"
		);

		assertEquals(1, rsdata.size());

		Map<String, Object> row = rsdata.iterator().next();
		assertTrue(row.containsKey("status"));
		assertTrue(row.containsKey("reason"));
		assertEquals("Complete", row.get("status"));

	}

}