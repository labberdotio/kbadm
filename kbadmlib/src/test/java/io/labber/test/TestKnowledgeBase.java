//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.test;

import java.util.Collections;

import javax.sql.DataSource;

import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.jdbc.core.JdbcTemplate;

import com.zaxxer.hikari.HikariDataSource;

/**
 * Helper that gives each test suite a clean, self-contained knowledge
 * base namespace: a dedicated Postgres schema on the test database with
 * a freshly created vector store, document store, and document chunk
 * link table. Every suite creates its schema on setup and destroys it
 * on teardown, so suites never see each other's data and never touch
 * the live knowledge bases in the public schema.
 *
 * The kbadm driver SQL uses unqualified table names, so the test
 * datasource pins the connection search_path to the schema (with public
 * as fallback so the vector type from the pgvector extension resolves).
 *
 * @author john
 *
 */
public class TestKnowledgeBase {

	/**
	 * The test database connection parameters, shared by every suite.
	 */
	public static final String DB_HOST = "10.88.88.197";
	public static final String DB_PORT = "5432";
	public static final String DB_NAME = "pgvector_db";
	public static final String DB_USER = "postgres";
	public static final String DB_PASS = "postgres";

	/**
	 * The embedding dimension count for the test knowledge bases. The
	 * tests control the schema, so they do not depend on the dimensions
	 * of any live knowledge base.
	 */
	public static final int DIMENSIONS = 768;

	private String schemaName;

	/**
	 *
	 * @param schemaName
	 */
	public TestKnowledgeBase(
		String schemaName
	) {
		this.schemaName = schemaName;
	}

	/**
	 *
	 * @return
	 */
	public String getSchemaName() {
		return this.schemaName;
	}

	/**
	 * The base JDBC URL without any schema pinning; used for the setup
	 * and teardown statements, which fully qualify every name.
	 *
	 * @return
	 */
	public static String getBaseUrl() {
		return "jdbc:postgresql://" + DB_HOST + ":" + DB_PORT + "/" + DB_NAME;
	}

	/**
	 * A datasource pinned to the given schema; the driver's SQL uses
	 * unqualified table names, so the search_path does the routing.
	 *
	 * @param schemaName
	 * @return
	 */
	public static DataSource createPinnedDataSource(
		String schemaName
	) {

		DataSourceBuilder dataSourceBuilder = DataSourceBuilder.create();
		dataSourceBuilder.driverClassName("org.postgresql.Driver");
		dataSourceBuilder.url(
			getBaseUrl() + "?currentSchema=" + schemaName + ",public"
		);
		dataSourceBuilder.username(DB_USER);
		dataSourceBuilder.password(DB_PASS);

		return TestKnowledgeBase.limitPool(dataSourceBuilder.build(), schemaName);

	}

	/**
	 * Cap the connection pool; the test database has a low connection
	 * limit and the suites run one after another, so every pool must
	 * stay small.
	 *
	 * @param dataSource
	 * @param poolName
	 * @return
	 */
	public static DataSource limitPool(
		DataSource dataSource, 
		String poolName
	) {

		if( dataSource instanceof HikariDataSource ) {
			HikariDataSource hikari = (HikariDataSource) dataSource;
			hikari.setMaximumPoolSize(3);
			hikari.setPoolName(poolName);
		}

		return dataSource;

	}

	/**
	 * A JdbcTemplate for the schema setup and teardown; it connects
	 * with the default search_path, so every statement against it must
	 * be fully qualified.
	 *
	 * @return
	 */
	public static JdbcTemplate createSetupJdbcTemplate() {

		DataSourceBuilder dataSourceBuilder = DataSourceBuilder.create();
		dataSourceBuilder.driverClassName("org.postgresql.Driver");
		dataSourceBuilder.url(getBaseUrl());
		dataSourceBuilder.username(DB_USER);
		dataSourceBuilder.password(DB_PASS);

		HikariDataSource dataSource = (HikariDataSource) dataSourceBuilder.build();
		dataSource.setMaximumPoolSize(2);
		dataSource.setPoolName("testkb_setup");

		return new JdbcTemplate(dataSource);

	}

	/**
	 * Run a fully qualified setup statement and close the setup pool
	 * afterwards; the pools must not pile up across suites and tests.
	 *
	 * @param sql
	 */
	public static void runSetupStatement(
		String sql
	) {

		JdbcTemplate setup = createSetupJdbcTemplate();
		try {
			setup.execute(sql);
		} finally {
			((HikariDataSource) setup.getDataSource()).close();
		}

	}

	/**
	 * Create the schema with a complete knowledge base: the vector
	 * store, the document store with the import lifecycle columns
	 * (content hash and tags), the document chunk link table, and
	 * the normalized tag tables. Drops any leftover schema from a
	 * previous run first.
	 *
	 * @throws Exception
	 */
	public void create() throws Exception {

		JdbcTemplate setup = createSetupJdbcTemplate();
		try {
			setup.execute("DROP SCHEMA IF EXISTS " + this.schemaName + " CASCADE");
			setup.execute("CREATE SCHEMA " + this.schemaName);
			setup.execute("CREATE EXTENSION IF NOT EXISTS vector");

			setup.execute(
				"CREATE TABLE " + this.schemaName + ".vector_store ("
					+ " id UUID DEFAULT gen_random_uuid() PRIMARY KEY,"
					+ " content TEXT,"
					+ " metadata JSON,"
					+ " embedding VECTOR(" + DIMENSIONS + ")"
					+ ")"
			);

			setup.execute(
				"CREATE TABLE " + this.schemaName + ".document_store ("
					+ " id UUID DEFAULT gen_random_uuid() PRIMARY KEY,"
					+ " name VARCHAR(255) NOT NULL,"
					+ " description TEXT,"
					+ " chunks INT,"
					+ " total INT,"
					+ " status VARCHAR(255),"
					+ " reason TEXT,"
					+ " sha256 CHAR(64),"
					+ " tags TEXT,"
					+ " created TIMESTAMPTZ,"
					+ " modified TIMESTAMPTZ,"
					+ " timestamp TIMESTAMPTZ"
					+ ")"
			);

			setup.execute(
				"CREATE TABLE " + this.schemaName + ".document_chunk ("
					+ " document_id UUID REFERENCES " + this.schemaName + ".document_store(id) NOT NULL,"
					+ " vector_id UUID REFERENCES " + this.schemaName + ".vector_store(id) NOT NULL,"
					+ " timestamp TIMESTAMPTZ"
					+ ")"
			);

			setup.execute(
				"CREATE TABLE " + this.schemaName + ".tags ("
					+ " name VARCHAR(255) PRIMARY KEY"
					+ ")"
			);

			setup.execute(
				"CREATE TABLE " + this.schemaName + ".document_tag ("
					+ " document_id UUID REFERENCES " + this.schemaName + ".document_store(id) NOT NULL,"
					+ " tag VARCHAR(255) REFERENCES " + this.schemaName + ".tags(name) NOT NULL,"
					+ " PRIMARY KEY (document_id, tag)"
					+ ")"
			);
		} finally {
			((HikariDataSource) setup.getDataSource()).close();
		}

	}

	/**
	 * Destroy the schema and everything in it.
	 *
	 * @throws Exception
	 */
	public void destroy() throws Exception {

		JdbcTemplate setup = createSetupJdbcTemplate();
		try {
			setup.execute("DROP SCHEMA IF EXISTS " + this.schemaName + " CASCADE");
		} finally {
			((HikariDataSource) setup.getDataSource()).close();
		}

	}

	/**
	 * A dummy embedding for synthetic test chunks; the code under test
	 * links rows and reads metadata, it never reads the vectors.
	 *
	 * @return
	 */
	public static String dummyEmbedding() {
		return "[" + String.join(",", Collections.nCopies(DIMENSIONS, "0.01")) + "]";
	}

	/**
	 * Insert a synthetic chunk into the test vector store, stamped with
	 * the source/parent_document_id/chunk_index/total_chunks metadata
	 * the document lifecycle expects.
	 *
	 * @param jdbcTemplate a template on a datasource pinned to the schema
	 * @param documentName the source document name
	 * @param documentId the parent document id
	 * @param chunkIndex the zero-based chunk index
	 * @param totalChunks the total number of chunks for the document
	 * @return the id of the inserted chunk
	 */
	public static String insertTestChunk(
		JdbcTemplate jdbcTemplate,
		String documentName,
		String documentId,
		int chunkIndex,
		int totalChunks
	) {

		String chunkId = java.util.UUID.randomUUID().toString();

		String metadata = String.format(
			"{\"source\": \"%s\", \"parent_document_id\": \"%s\", \"chunk_index\": %d, \"total_chunks\": %d}",
			documentName,
			documentId,
			chunkIndex,
			totalChunks
		);

		jdbcTemplate.update(
			"INSERT INTO vector_store(id, content, metadata, embedding) VALUES(?, ?, ?::json, ?::vector)",
			java.util.UUID.fromString(chunkId),
			"Test chunk " + chunkIndex + " for " + documentName,
			metadata,
			dummyEmbedding()
		);

		return chunkId;

	}

	/**
	 * Insert synthetic chunks for a document and return the document
	 * id the chunk metadata was stamped with.
	 *
	 * @param jdbcTemplate a template on a datasource pinned to the schema
	 * @param documentName the source document name
	 * @param chunkCount the number of chunks to insert
	 * @return the parent document id
	 */
	public static String insertTestDocument(
		JdbcTemplate jdbcTemplate,
		String documentName,
		int chunkCount
	) {

		String documentId = java.util.UUID.randomUUID().toString();

		for( int i = 0; i < chunkCount; i++ ) {
			insertTestChunk(jdbcTemplate, documentName, documentId, i, chunkCount);
		}

		return documentId;

	}

}