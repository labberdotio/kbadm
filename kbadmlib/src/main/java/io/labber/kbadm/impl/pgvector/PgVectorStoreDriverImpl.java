
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.impl.pgvector;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
	 * Initialize the store's schema idempotently: the vector table
	 * with its index, the document registry and chunk link tables of
	 * the document lifecycle, and the normalized tag tables of the
	 * import lifecycle. Existing tables and columns are left alone,
	 * so running this over a knowledge base that predates the new
	 * lifecycle columns only adds the missing pieces.
	 *
	 * @throws KBException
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

		this.jdbcTemplate().execute(String.format("""
				CREATE TABLE IF NOT EXISTS %s (
					id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
					name VARCHAR(255) NOT NULL,
					description TEXT,
					chunks INT,
					total INT,
					status VARCHAR(255),
					reason TEXT,
					sha256 CHAR(64),
					tags TEXT,
					knowledgebase VARCHAR(255),
					organization VARCHAR(255),
					created TIMESTAMPTZ,
					modified TIMESTAMPTZ,
					timestamp TIMESTAMPTZ
				)
				""", this.getDocumentStoreTableName()));

		// The content hash, the tag list, and the organization retrieval
		// scope were added after the first document registries; older
		// schemas only gain the columns, never new data. Legacy rows
		// keep NULL scope and stay readable only in private stores,
		// where the retrieval wrapper accepts them.
		this.jdbcTemplate().execute(String.format(
			"ALTER TABLE %s ADD COLUMN IF NOT EXISTS sha256 CHAR(64)",
			this.getDocumentStoreTableName()
		));
		this.jdbcTemplate().execute(String.format(
			"ALTER TABLE %s ADD COLUMN IF NOT EXISTS tags TEXT",
			this.getDocumentStoreTableName()
		));
		this.jdbcTemplate().execute(String.format(
			"ALTER TABLE %s ADD COLUMN IF NOT EXISTS knowledgebase VARCHAR(255)",
			this.getDocumentStoreTableName()
		));
		this.jdbcTemplate().execute(String.format(
			"ALTER TABLE %s ADD COLUMN IF NOT EXISTS organization VARCHAR(255)",
			this.getDocumentStoreTableName()
		));
		this.jdbcTemplate().execute(String.format(
			"CREATE INDEX IF NOT EXISTS %s ON %s (sha256)",
			this.getDocumentStoreTableName().replace(".", "_") + "_sha256_idx",
			this.getDocumentStoreTableName()
		));

		this.jdbcTemplate().execute(String.format("""
				CREATE TABLE IF NOT EXISTS %s (
					document_id UUID REFERENCES %s(id) NOT NULL,
					vector_id UUID REFERENCES %s(id) NOT NULL,
					timestamp TIMESTAMPTZ
				)
				""", this.getDocumentChunkTableName(), this.getDocumentStoreTableName(), this.getFullyQualifiedTableName()));

		this.jdbcTemplate().execute(String.format("""
				CREATE TABLE IF NOT EXISTS %s (
					name VARCHAR(255) PRIMARY KEY
				)
				""", this.getTagTableName()));

		this.jdbcTemplate().execute(String.format("""
				CREATE TABLE IF NOT EXISTS %s (
					document_id UUID REFERENCES %s(id) NOT NULL,
					tag VARCHAR(255) REFERENCES %s(name) NOT NULL,
					PRIMARY KEY (document_id, tag)
				)
				""", this.getDocumentTagTableName(), this.getDocumentStoreTableName(), this.getTagTableName()));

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
	 * The fully qualified name of the tag table inside this store's
	 * schema; every distinct tag is one row.
	 * 
	 * @return
	 */
	public String getTagTableName() {
		return this.getSchemaName() + ".tags";
	}

	/**
	 * The fully qualified name of the document tag link table inside
	 * this store's schema, linking documents to their tags.
	 * 
	 * @return
	 */
	public String getDocumentTagTableName() {
		return this.getSchemaName() + ".document_tag";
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
	 * Find one registered document by the SHA-256 hex digest of its
	 * content, for content-level dedup, or null when no document
	 * with that hash is registered. Uses a prepared statement with
	 * a bound parameter.
	 *
	 * @param sha256 the content hash
	 * @return
	 * @throws KBException
	 */
	public Document findDocumentBySha256(
		String sha256
	) throws KBException {

		if( (sha256 == null) || (sha256.trim().isEmpty()) ) {
			return null;
		}

		String SQL_SELECT = "SELECT * FROM " + this.getDocumentStoreTableName() +
			" WHERE sha256 = ? ORDER BY created DESC LIMIT 1";

		try {

			List<Document> documents = this.jdbcTemplate.query(
				SQL_SELECT, 
				new DocumentRowMapper(), 
				sha256.trim().toLowerCase()
			);

			return documents.isEmpty() ? null : documents.get(0);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * Replace the tag links of a document: every tag is registered
	 * in the store's tag table and linked to the document,
	 * replacing the document's previous link set. Uses prepared
	 * statements with bound parameters.
	 *
	 * @param document the registered document
	 * @param tags the document's tags
	 * @throws KBException
	 */
	public void saveTags(
		Document document, 
		Collection<String> tags
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document is invalid, skip tag save");
		}

		if( document.getId() == null ) {
			throw new KBException("Document is invalid, skip tag save");
		}

		try {

			UUID documentId = UUID.fromString(document.getId());

			this.jdbcTemplate.update(
				"DELETE FROM " + this.getDocumentTagTableName() + " WHERE document_id = ?", 
				documentId
			);

			if( tags == null ) {
				return;
			}

			for( String tag : tags ) {
				if( (tag == null) || (tag.trim().isEmpty()) ) {
					continue;
				}
				String name = tag.trim();
				this.jdbcTemplate.update(
					"INSERT INTO " + this.getTagTableName() + "(name) VALUES(?) ON CONFLICT (name) DO NOTHING", 
					name
				);
				this.jdbcTemplate.update(
					"INSERT INTO " + this.getDocumentTagTableName() + "(document_id, tag) VALUES(?, ?) ON CONFLICT DO NOTHING", 
					documentId, 
					name
				);
			}

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * The tags linked to a registered document, in alphabetical
	 * order. Uses a prepared statement with a bound parameter.
	 *
	 * @param document the registered document
	 * @return
	 * @throws KBException
	 */
	public Collection<String> getTags(
		Document document
	) throws KBException {

		if( (document == null) || (document.getId() == null) ) {
			return new ArrayList<String>();
		}

		String SQL_SELECT = "SELECT tag FROM " + this.getDocumentTagTableName() +
			" WHERE document_id = ? ORDER BY tag";

		try {

			return this.jdbcTemplate.query(
				SQL_SELECT, 
				(rs, rowNum) -> rs.getString("tag"), 
				UUID.fromString(document.getId())
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * The tags registered in this store's tag table, each with the
	 * number of documents linked to it, keyed by tag name. Every
	 * registered tag is counted, including the ones no document
	 * carries any more. Uses a prepared statement.
	 *
	 * @return tag name to document count
	 * @throws KBException
	 */
	public Map<String, Long> tagCounts(
	) throws KBException {

		String SQL_SELECT = "SELECT t.name, COUNT(dt.document_id) AS documents FROM " +
			this.getTagTableName() + " t LEFT JOIN " +
			this.getDocumentTagTableName() + " dt ON dt.tag = t.name " +
			"GROUP BY t.name ORDER BY t.name";

		try {

			Map<String, Long> counts = new LinkedHashMap<String, Long>();

			this.jdbcTemplate.query(
				SQL_SELECT,
				(rs, rowNum) -> {
					counts.put(
						rs.getString("name"),
						rs.getLong("documents")
					);
					return null;
				}
			);

			return counts;

		} catch( Exception e ) {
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
	 * document with its validator verdict. The document's own
	 * created/modified timestamps (the file's birth and modification
	 * times) and its ingest timestamp, content hash, and tags are
	 * bound as they are; a missing timestamp falls back to the
	 * current time. Uses a prepared statement with bound parameters.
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
			"(id, name, description, chunks, total, status, reason, sha256, tags, knowledgebase, organization, created, modified, timestamp) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

		try {

			Timestamp now = new Timestamp(System.currentTimeMillis());

			Timestamp created = (document.getCreated() != null) ? document.getCreated() : now;
			Timestamp modified = (document.getModified() != null) ? document.getModified() : now;
			Timestamp timestamp = (document.getTimestamp() != null) ? document.getTimestamp() : now;

			String sha256 = (document.getSha256() != null) ? document.getSha256().trim().toLowerCase() : null;

			String tags = null;
			if( (document.getTags() != null) && !document.getTags().isEmpty() ) {
				tags = String.join(",", document.getTags());
			}

			String knowledgebase = (document.getKnowledgebase() != null) ? document.getKnowledgebase().trim() : null;
			String organization = (document.getOrganization() != null) ? document.getOrganization().trim() : null;

			this.jdbcTemplate.update(
				SQL_INSERT, 
				UUID.fromString(document.getId()), 
				document.getName(), 
				document.getDescription(), 
				document.getChunks(), 
				document.getTotal(), 
				document.getStatus(), 
				document.getReason(), 
				sha256, 
				tags, 
				knowledgebase, 
				organization, 
				created, 
				modified, 
				timestamp
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * Update an already registered document row in place: the
	 * validator verdict and the import metadata, with the
	 * created/modified/timestamp timestamps and the content hash
	 * bound only when the document carries them, so null values
	 * leave the stored values alone. The tags follow the same rule,
	 * but an empty (non-null) tag list clears the stored tags
	 * instead of leaving them alone. Uses a prepared statement
	 * with bound parameters.
	 *
	 * @param document the document row to update
	 * @throws KBException
	 */
	public void updateDocument(
		Document document
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document is invalid, skip update");
		}

		if( document.getId() == null ) {
			throw new KBException("Document is invalid, skip update");
		}

		String SQL_UPDATE = "UPDATE " + this.getDocumentStoreTableName() +
			" SET description = ?, chunks = ?, total = ?, status = ?, reason = ?,"
				+ " sha256 = COALESCE(?, sha256), tags = COALESCE(?, tags),"
				+ " knowledgebase = COALESCE(?, knowledgebase), organization = COALESCE(?, organization),"
				+ " created = COALESCE(?, created), modified = COALESCE(?, modified),"
				+ " timestamp = COALESCE(?, timestamp)"
				+ " WHERE id = ?";

		try {

			String sha256 = (document.getSha256() != null) ? document.getSha256().trim().toLowerCase() : null;

			// A null tag list leaves the stored tags alone; an empty
			// one binds the empty string, which clears the column.
			String tags = null;
			if( document.getTags() != null ) {
				tags = String.join(",", document.getTags());
			}

			String knowledgebase = (document.getKnowledgebase() != null) ? document.getKnowledgebase().trim() : null;
			String organization = (document.getOrganization() != null) ? document.getOrganization().trim() : null;

			this.jdbcTemplate.update(
				SQL_UPDATE, 
				document.getDescription(), 
				document.getChunks(), 
				document.getTotal(), 
				document.getStatus(), 
				document.getReason(), 
				sha256, 
				tags, 
				knowledgebase, 
				organization, 
				document.getCreated(), 
				document.getModified(), 
				document.getTimestamp(), 
				UUID.fromString(document.getId())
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
				new Timestamp(System.currentTimeMillis())
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

	/**
	 * Delete the document row from the document store, together
	 * with its tag links: the document_tag table references the
	 * document row, so its links go first. Uses prepared statements
	 * with bound parameters.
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
				"DELETE FROM " + this.getDocumentTagTableName() + " WHERE document_id = ?", 
				UUID.fromString(document.getId())
			);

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

	/**
	 * Delete the vector chunk rows with the given ids. The
	 * copy-on-write reconcile path embeds the fresh chunks before
	 * dropping the superseded ones, and the fresh rows carry the
	 * same source name, so the stale rows have to be named by id.
	 * Uses a prepared statement with one bound parameter per id.
	 *
	 * @param ids the vector row ids
	 * @throws KBException
	 */
	public void deleteChunks(
		Collection<String> ids
	) throws KBException {

		if( (ids == null) || (ids.isEmpty()) ) {
			return;
		}

		List<Object> params = new ArrayList<Object>();
		StringBuilder SQL_DELETE = new StringBuilder(
			"DELETE FROM " + this.getFullyQualifiedTableName() + " WHERE id IN ("
		);

		for( String id : ids ) {
			SQL_DELETE.append( params.isEmpty() ? "?" : ", ?" );
			params.add(UUID.fromString(id));
		}

		SQL_DELETE.append(");");

		try {

			this.jdbcTemplate.update(
				SQL_DELETE.toString(), 
				params.toArray()
			);

		} catch( Exception e ) {
			throw new KBException(e);
		}

	}

}
