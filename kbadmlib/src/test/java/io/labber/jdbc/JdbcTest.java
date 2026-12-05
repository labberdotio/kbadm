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
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.rowmapper.ChunkRowMapper;
import io.labber.test.TestKnowledgeBase;
import io.labber.test.TestKnowledgeBaseTest;

/**
 * Integration test for reading chunks from the vector store through
 * JDBC and the ChunkRowMapper.
 *
 * The test runs against a dedicated "testkb_jdbctest" schema on the
 * pgsql02 test database, created fresh for every test and destroyed
 * afterwards; nothing outside the schema is touched. It seeds synthetic
 * chunks with stamped metadata and asserts the read paths see them.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
// public class JdbcTest extends TestCase {
public class JdbcTest extends TestKnowledgeBaseTest {

	/**
	 * The dedicated test schema; created before each test and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb_jdbctest";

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

	// @Test
	public void testSimple() throws SQLException {

		try {

			PreparedStatement ps = jdbcTemplate
				.getDataSource()
				.getConnection()
				.prepareStatement("SELECT * FROM vector_store LIMIT 100;");
			ResultSet rs = ps.executeQuery();
			while (rs.next()) {
				System.out.println(rs.getString(1));
			}
			rs.close();
			ps.close();

		} catch (Exception e) {
			e.printStackTrace();
		}

	}

	// @Test
	public void testSimple2() throws SQLException {

		Collection<Map<String, Object>> rsdata = this.runStatement("SELECT * FROM vector_store LIMIT 100;");
		Iterator<Map<String, Object>> rsiter = rsdata.iterator();
		while(rsiter.hasNext()) {
			System.out.println(
				rsiter.next().keySet()
			);
		}

	}

	// @Test
	public void testSimple3() throws SQLException {

		Collection<Chunk> list = this.runChunkStatement("SELECT * FROM vector_store LIMIT 100;");
		Iterator<Chunk> listiter = list.iterator();
		while(listiter.hasNext()) {
			Chunk chunk = listiter.next();
			System.out.println(chunk);
			System.out.println(chunk.getId());
			System.out.println(chunk.getMetadata());
			System.out.println(chunk.getEmbedding());
			System.out.println(chunk.getContent());
		}

	}

	/**
	 * The seeded chunks are readable through the raw map conversion.
	 *
	 * @throws SQLException
	 */
	@Test
	public void testSimple4() throws SQLException {

		String documentName = "JdbcTest Document.txt";
		int chunkCount = 3;

		TestKnowledgeBase.insertTestDocument(
			this.jdbcTemplate, 
			documentName, 
			chunkCount
		);

		Collection<Map<String, Object>> rsdata = this.runStatement(
			"SELECT * FROM vector_store WHERE metadata->>'source' = '" + documentName + "';"
		);

		assertNotNull(rsdata);
		assertEquals(chunkCount, rsdata.size());

	}

	/**
	 * The seeded chunks are readable through the ChunkRowMapper and the
	 * stamped metadata round-trips.
	 *
	 * @throws SQLException
	 */
	@Test
	public void testSimple5() throws SQLException {

		String documentName = "JdbcTest Mapped Document.txt";
		int chunkCount = 4;

		TestKnowledgeBase.insertTestDocument(
			this.jdbcTemplate, 
			documentName, 
			chunkCount
		);

		Collection<Chunk> list = this.runChunkStatement(
			"SELECT * FROM vector_store WHERE metadata->>'source' = '" + documentName + "';"
		);

		assertNotNull(list);
		assertEquals(chunkCount, list.size());

		for( Chunk chunk : list ) {

			assertNotNull(chunk.getId());
			assertNotNull(chunk.getMetadata());
			assertNotNull(chunk.getEmbedding());
			assertNotNull(chunk.getContent());

			assertTrue(chunk.getMetadata().contains("\"source\": \"" + documentName + "\""));

		}

	}

}