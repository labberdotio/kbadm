
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.impl.pgvector;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collection;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore.PgDistanceType;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore.PgIndexType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;

import io.labber.kbadm.KBException;
import io.labber.kbadm.driver.Driver;
import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.model.rowmapper.ChunkRowMapper;
import io.labber.kbadm.model.rowmapper.DocumentChunkRowMapper;
import io.labber.kbadm.model.rowmapper.DocumentRowMapper;

/**
 * 
 * @author john
 *
 */
public class PgVectorStoreDriverImpl extends Driver {

	private PgVectorStoreImpl store;
	private PgVectorStoreConfigImpl config;
	private PgVectorStoreMetadataImpl metadata;

	private DataSource dataSource = null;
	private JdbcTemplate jdbcTemplate;

	// private OllamaApi ollamaApi = null;
	private ChatClient chatClient = null;
	private VectorStore vectorStore = null;

	// private EmbeddingModel embeddingModel = null;

	/**
	 * 
	 * @param jdbcTemplate
	 * @param chatClient
	 * @param vectorStore
	 * @param store
	 * @throws KBException
	 */
	public PgVectorStoreDriverImpl(
		JdbcTemplate jdbcTemplate, 
		ChatClient chatClient, 
		VectorStore vectorStore, 
		PgVectorStoreImpl store
	) throws KBException {

		super(store);

		this.store = store;
		this.config = store.getConfig();
		this.metadata = store.getMetadata();
		this.jdbcTemplate = jdbcTemplate;
		this.chatClient = chatClient;
		this.vectorStore = vectorStore;

		this.init();

	}

	/**
	 * 
	 * @throws KBException
	 */
	public void init() throws KBException {

		// this.createSchema(
		this.initSchema();

	}

	/**
	 * 
	 * @throws KBException
	 */
	public void close() throws KBException {

		// 

	}

//	public void init() throws KBException {
//
//		/*
//		 * Main table
//		 */
//		try(
//			Connection conn = this.jdbcTemplate.getDataSource().getConnection();
//			Statement stmt = conn.createStatement();
//		) {
//			stmt.executeUpdate(
//					"CREATE TABLE IF NOT EXISTS " + this.getStoreTableName() + " ("
//							+ " id SERIAL PRIMARY KEY,"
//							+ " name VARCHAR(255) NOT NULL"
//							+ ");"
//			);
//		} catch( SQLException e ) {
//			e.printStackTrace();
//		}
//
//	}

	/**
	 * 
	 * @return
	 */
	public JdbcTemplate jdbcTemplate() {
		return this.jdbcTemplate;
	}

	/**
	 * 
	 * @return
	 */
	public ChatClient chatClient() {
		return this.chatClient;
	}

	/**
	 * 
	 * @return
	 */
	public VectorStore vectorStore() {
		return this.vectorStore;
	}

	/**
	 * 
	 * @throws KBException
	 */
	public void createSchema() throws KBException {
		this.createTable(
			"CREATE TABLE IF NOT EXISTS " + this.getStoreTableName() + " ("
					+ " id SERIAL PRIMARY KEY,"
					+ " name VARCHAR(255) NOT NULL"
					+ ");"
		);
	}

	/**
	 * 
	 * @throws KBException
	 */
	public void destroySchema() throws KBException {
		this.dropTable(
			"DROP TABLE IF EXISTS " + this.getStoreTableName() + ";"
		);
	}

	/**
	 * 
	 */
	public void initSchema() throws KBException {

		this.jdbcTemplate().execute(String.format("CREATE SCHEMA IF NOT EXISTS %s", this.getSchemaName()));

		// Remove existing VectorStoreTable
		// if (this.removeExistingVectorStoreTable) {
		// 	this.jdbcTemplate().execute(String.format("DROP TABLE IF EXISTS %s", this.getFullyQualifiedTableName(schema, table)));
		// }

		this.jdbcTemplate().execute(String.format("""
				CREATE TABLE IF NOT EXISTS %s (
					id %s PRIMARY KEY,
					content text,
					metadata json,
					embedding vector(%d)
				)
				""", this.getFullyQualifiedTableName(), this.getColumnTypeName(), this.embeddingDimensions()));

		// if (this.createIndexMethod != PgIndexType.NONE) {
			this.jdbcTemplate().execute(String.format("""
					CREATE INDEX IF NOT EXISTS %s ON %s USING %s (embedding %s)
					""", this.getVectorIndexName(), this.getFullyQualifiedTableName(), this.createIndexMethod(),
					this.getDistanceType().index));
		// }

	}

	/**
	 * 
	 * @param table
	 * @return
	 */
	protected String getTableName(String table) {
		// TODO: Clean up to only generate valid PostgreSQL table names.
		// return this.config.getName().toLowerCase() + "_" + table;
		return table;
	}

	/**
	 * 
	 * @return
	 */
	protected String getStoreTableName() {
		return this.config.getName().toLowerCase();
	}

	/**
	 * 
	 * @return
	 */
	protected String getStoreConfigTableName() {
		return this.getTableName("config");
	}

	/**
	 * 
	 * @return
	 */
	protected String getStoreMetadataTableName() {
		return this.getTableName("metadata");
	}

	/**
	 * 
	 * @return
	 */
	protected String getStoreDocumentsTableName() {
		return this.getTableName("documents");
	}

	/**
	 * 
	 * @return
	 */
	protected String getStoreChunksTableName() {
		return this.getTableName("chunks");
	}

	/**
	 * 
	 * @return
	 */
	protected String getVectorStoreTableName() {
		return this.getTableName(
			this.config.getVectorTableName() // PgVectorStore.DEFAULT_TABLE_NAME // "vector_store"
		);
	}

	/**
	 * 
	 * @return
	 */
	public String getSchemaName() {
		return this.config.getSchemaName();
	}

	/**
	 * 
	 * @return
	 */
	public String getVectorTableName() {
		return this.getTableName(
			this.config.getVectorTableName() // PgVectorStore.DEFAULT_TABLE_NAME // "vector_store"
		);
	}

	/**
	 * 
	 * @return
	 */
	public String getFullyQualifiedTableName() {
		return this.getSchemaName() + "." + this.getVectorTableName();
	}

	/**
	 * The fully qualified name of the document registry table inside
	 * this store's schema. The lifecycle tables are schema-qualified
	 * like the vector table so knowledge bases sharing a database each
	 * keep their own document registrations.
	 * 
	 * @return
	 */
	public String getDocumentStoreTableName() {
		return this.getSchemaName() + ".document_store";
	}

	/**
	 * The fully qualified name of the document chunk link table inside
	 * this store's schema.
	 * 
	 * @return
	 */
	public String getDocumentChunkTableName() {
		return this.getSchemaName() + ".document_chunk";
	}

	/**
	 * 
	 * @return
	 */
	public String getColumnTypeName() {
		// TODO
		// return this.config.getColumnTypeName();
		return "uuid";
	}

	/**
	 * 
	 * @return
	 */
	public int embeddingDimensions() {
		return this.config.getDimensions();
	}

	/**
	 * 
	 * @return
	 */
	public String getVectorIndexName() {
		String vectorTableName = this.getVectorTableName();
		String vectorIndexName = vectorTableName.equals(PgVectorStore.DEFAULT_TABLE_NAME) ? PgVectorStore.DEFAULT_VECTOR_INDEX_NAME
			: vectorTableName + "_index";
		return vectorIndexName;
	}

	/**
	 * 
	 * @return
	 */
	public PgIndexType createIndexMethod() {
		return this.config.getIndexType();
	}

	/**
	 * 
	 * @return
	 */
	public PgDistanceType getDistanceType() {
		return this.config.getDistanceType();
	}

	/**
	 * 
	 * @param createTableSQL
	 * @return
	 * @throws KBException
	 */
	protected boolean createTable(String createTableSQL) throws KBException {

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
			throw new KBException(e);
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
	 * @throws KBException
	 */
	protected boolean dropTable(String dropTableSQL) throws KBException {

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
			throw new KBException(e);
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
	protected Collection<DocumentChunk> runDocumentChunkStatement(String statment) throws SQLException {

		Connection conn = null;
		PreparedStatement stmt = null;
		ResultSet rs = null;
		Collection<DocumentChunk> list = null;
		try {

			JdbcTemplate tmpl = this.jdbcTemplate;
			PreparedStatementCreator psc = new PreparedStatementCreator() {
				@Override
				public PreparedStatement createPreparedStatement(Connection con) throws SQLException {
					PreparedStatement ps = con.prepareCall(statment);
					return ps;
				}
			};

			list = tmpl.query(psc, new DocumentChunkRowMapper());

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
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Collection<Document> getDocuments(
		String document
	) throws KBException {
		try {
			return this.runDocumentStatement(
				"SELECT * FROM " + this.getDocumentStoreTableName() +
					" WHERE name = '" + document.replace("'", "''") + "';"
			);
		} catch( SQLException e ) {
			throw new KBException(e);
		}
	}

	/**
	 * List all documents registered in this store's document registry,
	 * newest first.
	 * 
	 * @return
	 * @throws KBException
	 */
	public Collection<Document> listDocuments() throws KBException {
		try {
			return this.runDocumentStatement(
				"SELECT * FROM " + this.getDocumentStoreTableName() +
					" ORDER BY created DESC, name ASC;"
			);
		} catch( SQLException e ) {
			throw new KBException(e);
		}
	}

	/**
	 * Find one registered document by its UUID, or null when the id is
	 * not registered in this store.
	 * 
	 * @param id the document UUID
	 * @return
	 * @throws KBException
	 */
	public Document findDocument(
		String id
	) throws KBException {
		Collection<Document> documents = null;
		try {
			documents = this.runDocumentStatement(
				"SELECT * FROM " + this.getDocumentStoreTableName() +
					" WHERE id = '" + UUID.fromString(id).toString() + "';"
			);
		} catch( SQLException e ) {
			throw new KBException(e);
		}
		return documents.isEmpty() ? null : documents.iterator().next();
	}

	/**
	 * 
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Collection<Chunk> getChunks(
		String document
	) throws KBException {
		try {
			return this.runChunkStatement(
				"SELECT * FROM " + this.getFullyQualifiedTableName() +
					" WHERE metadata->>'source' = '" + document.replace("'", "''") + "';"
			);
		} catch( SQLException e ) {
			throw new KBException(e);
		}
	}

	/**
	 * 
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Collection<Chunk> getChunks(
		Document document
	) throws KBException {
		try {
			return this.runChunkStatement(
				"SELECT * FROM " + this.getFullyQualifiedTableName() +
					" WHERE metadata->>'parent_document_id' = '" + document.getId().replace("'", "''") + "';"
			);
		} catch( SQLException e ) {
			throw new KBException(e);
		}
	}

	/**
	 * 
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Collection<DocumentChunk> getDocumentChunks(
		Document document
	) throws KBException {
		try {
			return this.runDocumentChunkStatement(
				"SELECT * FROM " + this.getDocumentChunkTableName() +
					" WHERE document_id = '" + document.getId().replace("'", "''") + "';"
			);
		} catch( SQLException e ) {
			throw new KBException(e);
		}
	}

	/**
	 * Insert a document row into the document store, registering the
	 * document with its validator verdict. Uses a prepared statement
	 * with bound parameters.
	 *
	 * @param document
	 * @throws KBException
	 */
	public void insertDocument(
		Document document
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document is invalid, skip insert");
		}

		if( document.getId() == null ) {
			throw new KBException("Document is invalid, skip insert");
		}

		if( document.getName() == null ) {
			throw new KBException("Document is invalid, skip insert");
		}

		String SQL_INSERT = "INSERT INTO " + this.getDocumentStoreTableName() +
			"(id, name, description, chunks, total, status, reason, created, modified, timestamp) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

		try {

			Date date = new Date(System.currentTimeMillis());

			this.jdbcTemplate.update(
				SQL_INSERT, 
				UUID.fromString(document.getId()), 
				document.getName(), 
				document.getDescription(), 
				document.getChunks(), 
				document.getTotal(), 
				document.getStatus(), 
				document.getReason(), 
				date, 
				date, 
				date
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * Insert one document chunk link row, linking a document to one of
	 * its vector chunks. Uses a prepared statement with bound
	 * parameters.
	 *
	 * @param documentChunk
	 * @throws KBException
	 */
	public void insertDocumentChunk(
		DocumentChunk documentChunk
	) throws KBException {

		if( documentChunk == null ) {
			throw new KBException("Document chunk is invalid, skip insert");
		}

		if( documentChunk.getDocumentId() == null ) {
			throw new KBException("Document chunk is invalid, skip insert");
		}

		if( documentChunk.getVectorId() == null ) {
			throw new KBException("Document chunk is invalid, skip insert");
		}

		String SQL_INSERT = "INSERT INTO " + this.getDocumentChunkTableName() +
			"(document_id, vector_id, timestamp) VALUES(?, ?, ?)";

		try {

			this.jdbcTemplate.update(
				SQL_INSERT, 
				UUID.fromString(documentChunk.getDocumentId()), 
				UUID.fromString(documentChunk.getVectorId()), 
				new Date(System.currentTimeMillis())
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * Delete the document row from the document store. Uses a prepared
	 * statement with a bound parameter.
	 *
	 * @param document
	 * @throws KBException
	 */
	public void deleteDocument(
		Document document
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document is invalid, skip delete");
		}

		if( document.getId() == null ) {
			throw new KBException("Document is invalid, skip delete");
		}

		String SQL_DELETE = "DELETE FROM " + this.getDocumentStoreTableName() + " WHERE id = ?";

		try {

			this.jdbcTemplate.update(
				SQL_DELETE, 
				UUID.fromString(document.getId())
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * Delete the document chunk link rows of a document. Uses a
	 * prepared statement with a bound parameter.
	 *
	 * @param document
	 * @throws KBException
	 */
	public void deleteDocumentChunks(
		Document document
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document is invalid, skip delete");
		}

		if( document.getId() == null ) {
			throw new KBException("Document is invalid, skip delete");
		}

		String SQL_DELETE = "DELETE FROM " + this.getDocumentChunkTableName() + " WHERE document_id = ?";

		try {

			this.jdbcTemplate.update(
				SQL_DELETE, 
				UUID.fromString(document.getId())
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * Delete the vector chunk rows stamped with the given source
	 * document name. Uses a prepared statement with a bound parameter.
	 *
	 * @param document
	 * @throws KBException
	 */
	public void deleteChunks(
		String document
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document is invalid, skip delete");
		}

		String SQL_DELETE = "DELETE FROM " + this.getFullyQualifiedTableName() +
			" WHERE metadata->>'source' = ?";

		try {

			this.jdbcTemplate.update(
				SQL_DELETE, 
				document
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

}
