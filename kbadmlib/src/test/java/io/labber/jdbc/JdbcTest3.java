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
import java.util.List;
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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import io.labber.kbadm.KBException;
import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.Metadata;
import io.labber.kbadm.model.rowmapper.ChunkRowMapper;
import io.labber.test.TestKnowledgeBase;
import io.labber.test.TestKnowledgeBaseTest;

/**
 * Integration test for the chunk metadata consistency audit: every
 * chunk of a document must carry a chunk_index/total_chunks pair that
 * agrees with the number of chunks actually stored, with no duplicate
 * indexes.
 *
 * The test runs against a dedicated "testkb_jdbctest3" schema on the
 * pgsql02 test database, created fresh for every test and destroyed
 * afterwards; nothing outside the schema is touched. It seeds synthetic
 * documents with stamped metadata and runs the audit against them.
 *
 * @author john
 *
 */
@RunWith(SpringJUnit4ClassRunner.class)
@ContextConfiguration(loader = AnnotationConfigContextLoader.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
// public class JdbcTest3 extends TestCase {
public class JdbcTest3 extends TestKnowledgeBaseTest {

	/**
	 * The dedicated test schema; created before each test and destroyed
	 * afterwards, together with every table inside it.
	 */
	public static final String TEST_SCHEMA = "testkb_jdbctest3";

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

	public String[] getDocumentNames() {

		String[] documents = {
			"JdbcTest3 Document One.txt", 
			"JdbcTest3 Document Two.txt", 
			"JdbcTest3 Document Three.txt", 
		};

		return documents;
	}

	/**
	 * The seeded chunks of a document carry consistent metadata: the
	 * total_chunks stamp agrees with the stored chunk count and every
	 * chunk_index is present exactly once.
	 *
	 * @throws SQLException
	 * @throws JsonMappingException
	 * @throws JsonProcessingException
	 */
	@Test
	public void testSimple4() throws SQLException, JsonMappingException, JsonProcessingException {

		ObjectMapper mapper = new ObjectMapper();

		String documentName = "JdbcTest3 Document.txt";
		int chunkCount = 5;

		TestKnowledgeBase.insertTestDocument(
			this.jdbcTemplate, 
			documentName, 
			chunkCount
		);

		Collection<Chunk> list = this.runChunkStatement(
			"SELECT * FROM vector_store WHERE metadata->>'source' = '" + documentName + "';"
		);

		assertEquals(chunkCount, list.size());

		int total_chunks = 0;
		int chunk_index = 0;

		List<Integer> chunk_indexes = new ArrayList<Integer>();

		Iterator<Chunk> listiter = list.iterator();
		while(listiter.hasNext()) {
			Chunk chunk = listiter.next();
			Map<String, Object> metadata = mapper.readValue(chunk.getMetadata(), Map.class);
			total_chunks = Integer.parseInt(metadata.get("total_chunks").toString());
			chunk_index = Integer.parseInt(metadata.get("chunk_index").toString());
			if( total_chunks != chunkCount ) {
				assertTrue("differing lengths: " + total_chunks + " != " + chunkCount, false);
			}
			if( chunk_indexes.contains(chunk_index) ) {
				assertTrue("duplicate chunk index: " + chunk_index, false);
			}
			chunk_indexes.add(chunk_index);
		}
		assertEquals(chunkCount, chunk_indexes.size());

	}

	public boolean checkDocument(String document) throws SQLException, JsonMappingException, JsonProcessingException {

		ObjectMapper mapper = new ObjectMapper();

		int chunk_count = 0;
		int total_chunks = 0;
		int chunk_index = 0;

		List<Integer> chunk_indexes = new ArrayList<Integer>();

		Collection<Chunk> list = this.runChunkStatement(
			"SELECT * FROM vector_store WHERE metadata->>'source' = '" + document.replace("'", "''") + "';"
		);
		
		if( list == null ) {
			System.out.println(" Chunk check failed for document: " + document + ", no chunks found");
			return false;
		}

		chunk_count = list.size();
		if( chunk_count == 0 ) {
			System.out.println(" Chunk check failed for document: " + document + ", no chunks found");
			return false;
		}

		Iterator<Chunk> listiter = list.iterator();
		while( listiter.hasNext() ) {

			Chunk chunk = listiter.next();
			Map<String, Object> metadata = mapper.readValue(chunk.getMetadata(), Map.class);
			total_chunks = Integer.parseInt(metadata.get("total_chunks").toString());
			chunk_index = Integer.parseInt(metadata.get("chunk_index").toString());

			if( total_chunks != chunk_count ) {
				System.out.println(" Chunk check failed for document: " + document + ", chunk count mismatch: found: " + chunk_count + ", total: " + total_chunks + ", index: " + chunk_index);
				return false;
			}

			if( chunk_indexes.contains(chunk_index) ) {
				System.out.println(" Chunk check failed for document: " + document + ", chunk count mismatch: index already present: " + chunk_index);
				return false;
			}

			chunk_indexes.add(chunk_index);
		}

		if( chunk_indexes.size() != chunk_count ) {
			System.out.println(" Chunk check failed for document: " + document + ", chunk count mismatch: found: " + chunk_count + ", indexes: " + chunk_indexes.size());
			return false;
		}

		if( chunk_indexes.size() != total_chunks ) {
			System.out.println(" Chunk check failed for document: " + document + ", chunk count mismatch: total: " + total_chunks + ", indexes: " + chunk_indexes.size());
			return false;
		}

		return true;
	}

	/**
	 * Every seeded document passes the consistency audit, and the
	 * stamped metadata round-trips through the Metadata model.
	 *
	 * @throws SQLException
	 * @throws JsonMappingException
	 * @throws JsonProcessingException
	 */
	@Test
	public void testSimple5() throws SQLException, JsonMappingException, JsonProcessingException, KBException {

		String[] documents = this.getDocumentNames();

		int[] chunkCounts = { 3, 5, 8 };

		for( int i = 0; i < documents.length; i++ ) {
			TestKnowledgeBase.insertTestDocument(
				this.jdbcTemplate, 
				documents[i], 
				chunkCounts[i]
			);
		}

		for( String document : documents ) {
			boolean check = this.checkDocument(document);
			assertTrue("chunk check failed for document: " + document, check);
		}

		// The stamped metadata round-trips through the Metadata model.
		Collection<Chunk> list = this.runChunkStatement(
			"SELECT * FROM vector_store WHERE metadata->>'source' = '" + documents[0] + "';"
		);
		assertNotNull(list);
		assertEquals(3, list.size());
		for( Chunk chunk : list ) {
			Metadata metadata = new Metadata(chunk.getMetadata());
			assertNotNull(metadata.getParentDocumentId());
			assertEquals(documents[0], metadata.getSource());
			assertEquals(3, metadata.getTotalChunks());
		}

	}

	@Test
	public void testSimple6() throws SQLException, JsonMappingException, JsonProcessingException {

		String[] documents = this.getDocumentNames();

		
		for( String document : documents ) {
			
		}

	}

}