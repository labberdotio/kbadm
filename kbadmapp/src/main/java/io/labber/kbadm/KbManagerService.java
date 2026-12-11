//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Service;

import io.labber.kbadm.chat.JdbcChatMemoryRepository;
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.DatasourceConfig;
import io.labber.kbadm.config.EndpointConfig;
import io.labber.kbadm.config.KnowledgebaseConfig;
import io.labber.kbadm.config.TextsplitterConfig;
import io.labber.kbadm.config.VectorstoreConfig;
import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.impl.pgvector.PgVectorStoreDriverImpl;
import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.model.Metadata;
import io.labber.kbadm.model.Status;
import io.labber.kbadm.store.StoreDriverBuilder;
import io.labber.kbadm.validator.DocumentValidator;
import io.labber.kbadm.validator.ValidationStatus;

/**
 * The knowledge base manager's service: lists the configured
 * knowledge bases with their store health (which lifecycle tables
 * exist, how many documents and chunks they hold, the validator
 * verdict breakdown), creates new knowledge bases (a PostgreSQL
 * namespace plus the full init schema, persisted as a config entry
 * in the live config file), upgrades existing ones (the idempotent
 * init schema over their store) and repairs them (broken chunk link
 * sets rebuilt from the stored chunks, orphaned chunk groups
 * re-registered as documents).
 *
 * @author john
 *
 */
@Service
public class KbManagerService {

	/**
	 * The lifecycle tables every pgvector knowledge base store
	 * carries besides its vector table.
	 */
	private static final String[] LIFECYCLE_TABLES = {
		"document_store", "document_chunk", "tags", "document_tag"
	};

	/**
	 * The name pattern a knowledge base must follow: it becomes both
	 * the PostgreSQL schema name and the table identifiers in the DDL,
	 * so only lowercase letters, digits and underscores are allowed.
	 */
	private static final String NAME_PATTERN = "[a-z][a-z0-9_]{0,62}";

	@Autowired
	protected ConfigLoader configLoader;

	@Autowired
	protected StoreDriverBuilder storeDriverBuilder;

	/**
	 * Light-weight JDBC templates for the status checks, one per
	 * datasource: a status check must not build a store driver (its
	 * constructor would run the init schema and mask the missing
	 * tables), so it queries through a plain unpooled datasource.
	 */
	private final ConcurrentHashMap<String, JdbcTemplate> templates = new ConcurrentHashMap<String, JdbcTemplate>();

	/**
	 * List every configured knowledge base with its store health:
	 * which lifecycle tables exist in its schema, the document,
	 * vector and link counts, the validator verdict breakdown and
	 * the chat history tables' presence on its datasource.
	 *
	 * @return one health row per knowledge base
	 * @throws Exception
	 */
	public List<Map<String, Object>> listStatuses() throws Exception {

		Config config = configLoader.loadConfig();

		List<Map<String, Object>> statuses = new ArrayList<Map<String, Object>>();

		for( KnowledgebaseConfig knowledgebase : config.getKnowledgebases() ) {
			if( (knowledgebase == null) || (knowledgebase.getName() == null) ) {
				continue;
			}
			statuses.add(statusOf(knowledgebase.getName(), config));
		}

		return statuses;

	}

	/**
	 * The creation options the manager's new-knowledge-base form
	 * offers: the configured endpoints with their chat and embedding
	 * models, the datasources and the textsplitters.
	 *
	 * @return the option lists
	 * @throws Exception
	 */
	public Map<String, Object> creationOptions() throws Exception {

		Config config = configLoader.loadConfig();

		Map<String, Object> options = new LinkedHashMap<String, Object>();

		List<Map<String, Object>> endpoints = new ArrayList<Map<String, Object>>();
		for( EndpointConfig endpoint : config.getEndpoints() ) {
			if( (endpoint == null) || (endpoint.getName() == null) ) {
				continue;
			}
			Map<String, Object> row = new LinkedHashMap<String, Object>();
			row.put("name", endpoint.getName());
			Map<String, Object> endpointConfig = endpoint.getConfig();
			if( endpointConfig != null ) {
				row.put("model", endpointConfig.get("model"));
				row.put("models", endpointConfig.get("models"));
				row.put("embeddingModel", endpointConfig.get("embeddingModel"));
				row.put("embeddingModels", endpointConfig.get("embeddingModels"));
			}
			endpoints.add(row);
		}
		options.put("endpoints", endpoints);

		List<String> datasources = new ArrayList<String>();
		for( DatasourceConfig datasource : config.getDatasources() ) {
			if( (datasource != null) && (datasource.getName() != null) ) {
				datasources.add(datasource.getName());
			}
		}
		options.put("datasources", datasources);

		List<String> textsplitters = new ArrayList<String>();
		for( TextsplitterConfig textsplitter : config.getTextsplitters() ) {
			if( (textsplitter != null) && (textsplitter.getName() != null) ) {
				textsplitters.add(textsplitter.getName());
			}
		}
		options.put("textsplitters", textsplitters);

		return options;

	}

	/**
	 * Create a new knowledge base: a PostgreSQL namespace (schema)
	 * in the chosen datasource's database, the full init schema over
	 * it, and the vectorstore + knowledgebase config entries appended
	 * to the live config file so the knowledge base survives restarts
	 * and is picked up by every request.
	 *
	 * @param body the request: "name" (required), and optionally
	 * "datasource", "endpoint", "textsplitter", "embeddingModel",
	 * "model", "dimensions" and "defaultChunkSize"
	 * @return the created knowledge base with its schema and tables
	 * @throws Exception
	 */
	public Map<String, Object> createKnowledgebase(
		Map<String, Object> body
	) throws Exception {

		String name = body == null ? null : trimToNull(String.valueOf(body.get("name")));
		if( (name == null) || !name.matches(NAME_PATTERN) ) {
			throw new IllegalArgumentException(
				"A knowledge base name of lowercase letters, digits and underscores is required."
			);
		}

		Config config = configLoader.loadConfig();

		if( config.getKnowledgebaseConfig(name) != null ) {
			throw new KBException("Knowledge base " + name + " already exists.");
		}

		// The defaults fall back down the config: the requested
		// entry, else the first configured one of its kind.
		EndpointConfig endpoint = pickEndpoint(config, body);
		DatasourceConfig datasource = pickDatasource(config, body);
		TextsplitterConfig textsplitter = pickTextsplitter(config, body);
		if( (endpoint == null) || (datasource == null) || (textsplitter == null) ) {
			throw new KBException(
				"The configuration has no endpoints, datasources or textsplitters to build on."
			);
		}

		String vectorTableName = "vector_store";
		int dimensions = intFrom(body, "dimensions", 768);
		String embeddingModel = stringFrom(body, "embeddingModel");
		if( (embeddingModel == null) && (endpoint.getConfig() != null) ) {
			embeddingModel = trimToNull(
				String.valueOf(endpoint.getConfig().get("embeddingModel"))
			);
		}
		if( embeddingModel == null ) {
			embeddingModel = "nomic-embed-text";
		}
		String model = stringFrom(body, "model");
		if( (model == null) && (endpoint.getConfig() != null) ) {
			model = trimToNull(
				String.valueOf(endpoint.getConfig().get("model"))
			);
		}
		int defaultChunkSize = intFrom(body, "defaultChunkSize", 400);

		// The namespace first: a failure here must not leave a config
		// entry pointing at a schema that was never created.
		JdbcTemplate jdbc = template(datasource);
		jdbc.execute("CREATE SCHEMA IF NOT EXISTS " + name);

		// Append the config entries and persist them to the live file.
		Map<String, Object> vectorstoreConfigMap = new LinkedHashMap<String, Object>();
		vectorstoreConfigMap.put("indexType", "HNSW");
		vectorstoreConfigMap.put("distanceType", "COSINE_DISTANCE");
		vectorstoreConfigMap.put("dimensions", dimensions);
		vectorstoreConfigMap.put("schemaName", name);
		vectorstoreConfigMap.put("vectorTableName", vectorTableName);

		VectorstoreConfig vectorstore = new VectorstoreConfig();
		vectorstore.setName(name);
		vectorstore.setDatasource(datasource.getName());
		vectorstore.setConfig(vectorstoreConfigMap);
		config.getVectorstores().add(vectorstore);

		Map<String, Object> knowledgebaseConfigMap = new LinkedHashMap<String, Object>();
		knowledgebaseConfigMap.put("endpoint", endpoint.getName());
		knowledgebaseConfigMap.put("model", model);
		knowledgebaseConfigMap.put("embeddingModel", embeddingModel);
		knowledgebaseConfigMap.put("defaultChunkSize", defaultChunkSize);

		KnowledgebaseConfig knowledgebase = new KnowledgebaseConfig();
		knowledgebase.setName(name);
		knowledgebase.setEndpoint(endpoint.getName());
		knowledgebase.setVectorstore(name);
		knowledgebase.setTextsplitter(textsplitter.getName());
		knowledgebase.setConfig(knowledgebaseConfigMap);
		config.getKnowledgebases().add(knowledgebase);

		writeLiveConfig(config);

		// The driver build runs the init schema, creating the vector
		// table with its index and the lifecycle tables.
		IDriver driver = storeDriverBuilder.getDriver(
			name, 
			configLoader.loadConfig()
		);

		List<String> tables = new ArrayList<String>(driverTables(driver, name));

		Map<String, Object> result = new LinkedHashMap<String, Object>();
		result.put("name", name);
		result.put("schema", name);
		result.put("datasource", datasource.getName());
		result.put("embeddingModel", embeddingModel);
		result.put("model", model);
		result.put("tables", tables);
		result.put("configPath", configLoader.liveConfigPath());

		return result;

	}

	/**
	 * Upgrade a knowledge base's store: the idempotent init schema
	 * runs over it again, so a store that predates a lifecycle table
	 * or column gains the missing pieces. Returns the tables the
	 * upgrade created, if any.
	 *
	 * @param kb the knowledge base name
	 * @return the upgrade result with the created tables
	 * @throws Exception
	 */
	public Map<String, Object> upgradeKnowledgebase(
		String kb
	) throws Exception {

		Config config = configLoader.loadConfig();
		if( config.getKnowledgebaseConfig(kb) == null ) {
			throw new KBException("Knowledge base " + kb + " is not configured.");
		}

		IDriver driver = storeDriverBuilder.getDriver(kb, config);

		Set<String> before = driverTables(driver, kb);

		// The cached driver already ran the init schema when it was
		// first built; running it again is what upgrades a store
		// that has fallen behind the current lifecycle.
		if( driver instanceof PgVectorStoreDriverImpl ) {
			((PgVectorStoreDriverImpl)driver).initSchema();
		}

		Set<String> after = driverTables(driver, kb);
		List<String> created = new ArrayList<String>(after);
		created.removeAll(before);

		Map<String, Object> result = new LinkedHashMap<String, Object>();
		result.put("kb", kb);
		result.put("created", created);
		result.put("tables", new ArrayList<String>(after));

		return result;

	}

	/**
	 * Repair a knowledge base's store. Two kinds of breakage are
	 * healed without re-embedding: a registered document whose chunk
	 * links are broken while its stored chunks are intact gets its
	 * link set rebuilt and its verdict re-registered, and a group of
	 * stored chunks whose document registration is gone entirely
	 * (orphaned chunks) is re-registered as a document from its own
	 * chunk metadata. Chunks whose metadata is itself inconsistent
	 * are reported, never touched - healing those needs the original
	 * content.
	 *
	 * @param kb the knowledge base name
	 * @return the repair summary with per-document details
	 * @throws Exception
	 */
	public Map<String, Object> repairKnowledgebase(
		String kb
	) throws Exception {

		Config config = configLoader.loadConfig();
		if( config.getKnowledgebaseConfig(kb) == null ) {
			throw new KBException("Knowledge base " + kb + " is not configured.");
		}

		IDriver driver = storeDriverBuilder.getDriver(kb, config);

		Map<String, Object> result = new LinkedHashMap<String, Object>();
		List<Map<String, Object>> details = new ArrayList<Map<String, Object>>();

		int ok = 0;
		int repaired = 0;
		int reconstructed = 0;
		int failed = 0;

		// 1. Re-register orphaned chunk groups: stored chunks whose
		// parent document id names no registered document. The chunk
		// metadata carries the source name and the chunk count, so a
		// consistent group can be rebuilt as a document row and its
		// link set without touching a single vector.
		for( String parentId : orphanParentIds(driver, kb, config) ) {

			Collection<Chunk> chunks = driver.getChunks(
				new Document().withId(parentId)
			);

			String source = null;
			int total = 0;
			Set<Integer> indexes = new HashSet<Integer>();
			boolean intact = true;

			for( Chunk chunk : chunks ) {
				Metadata metadata = new Metadata(chunk);
				if( source == null ) {
					source = metadata.getSource();
				}
				if( (metadata.getTotalChunks() != chunks.size()) ||
					!parentId.equalsIgnoreCase(metadata.getParentDocumentId()) ||
					!indexes.add(metadata.getChunkIndex())
				) {
					intact = false;
					break;
				}
				total = metadata.getTotalChunks();
			}

			if( chunks.isEmpty() || (source == null) || !intact ) {
				failed++;
				details.add(failedDetail(
					parentId, 
					"orphaned chunks with inconsistent metadata", 
					chunks.size()
				));
				continue;
			}

			// The chunk indexes must cover 0..n-1 for the group to
			// re-register as Complete.
			boolean complete = (indexes.size() == chunks.size());
			for( int i = 0; i < chunks.size(); i++ ) {
				if( !indexes.contains(i) ) {
					complete = false;
					break;
				}
			}

			Timestamp now = new Timestamp(System.currentTimeMillis());

			Document document = new Document()
				.withId(parentId)
				.withName(source)
				.withChunks(chunks.size())
				.withTotal(total)
				.withStatus(
					complete ? Status.COMPLETE.getStatus() : Status.INCOMPLETE.getStatus()
				)
				.withReason("Reconstructed from stored chunks")
				.withCreated(now)
				.withModified(now)
				.withTimestamp(now);

			driver.insertDocument(document);

			for( Chunk chunk : chunks ) {
				driver.insertDocumentChunk(
					new DocumentChunk()
						.withDocumentId(parentId)
						.withVectorId(chunk.getId())
				);
			}

			reconstructed++;
			Map<String, Object> detail = failedDetail(
				source, 
				"re-registered from its chunks", 
				chunks.size()
			);
			detail.put("status", document.getStatus());
			details.add(detail);

		}

		// 2. Repair registered documents: the validator judges each
		// one, and a document whose chunks are intact but whose link
		// set is broken gets the links rebuilt from the chunks.
		Set<String> registered = new HashSet<String>();
		for( Document document : driver.listDocuments() ) {
			registered.add(document.getId());
		}

		for( Document document : driver.listDocuments() ) {

			Collection<Chunk> chunks = driver.getChunks(document);
			Collection<DocumentChunk> links = driver.getDocumentChunks(document);

			ValidationStatus validation = new DocumentValidator(
				document, 
				chunks, 
				links
			).status();

			if( validation.getStatus() == Status.COMPLETE ) {
				ok++;
				continue;
			}

			if( (chunks.size() > 0) && chunksIntact(document, chunks) &&
				(links.size() != chunks.size())
			) {
				// The chunks are intact and the links are broken:
				// rebuild the link set from the chunks and
				// re-register the verdict.
				driver.deleteDocumentChunks(document);
				for( Chunk chunk : chunks ) {
					driver.insertDocumentChunk(
						new DocumentChunk()
							.withDocumentId(document.getId())
							.withVectorId(chunk.getId())
					);
				}
				document.setChunks(chunks.size());
				document.setTotal(chunks.size());
				document.setStatus(Status.COMPLETE.getStatus());
				document.setReason("Repaired chunk links");
				driver.updateDocument(document);
				repaired++;
				Map<String, Object> detail = failedDetail(
					document.getName(), 
					"chunk links rebuilt", 
					chunks.size()
				);
				detail.put("status", Status.COMPLETE.getStatus());
				details.add(detail);
				continue;
			}

			failed++;
			details.add(failedDetail(
				document.getName(), 
				validation.getStatus().getStatus() + ": " + validation.getReason(), 
				chunks.size()
			));

		}

		result.put("kb", kb);
		result.put("documents", registered.size());
		result.put("ok", ok);
		result.put("repaired", repaired);
		result.put("reconstructed", reconstructed);
		result.put("failed", failed);
		result.put("details", details);

		return result;

	}

	/**
	 * The health row of one knowledge base: its binding, the
	 * lifecycle tables present in its schema, the document, vector
	 * and link counts, the verdict breakdown, the orphaned vector
	 * count and the chat history tables on its datasource. The check
	 * queries through a plain datasource on purpose: building the
	 * store driver would run the init schema and mask the missing
	 * tables.
	 *
	 * @param kb the knowledge base name
	 * @param config the loaded configuration
	 * @return the health row
	 * @throws Exception
	 */
	protected Map<String, Object> statusOf(
		String kb, 
		Config config
	) throws Exception {

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(kb);
		VectorstoreConfig vectorstore = config.getVectorstoreConfig(kb, knowledgebase);
		DatasourceConfig datasource = config.getDatasourceConfig(kb, vectorstore);

		Map<String, Object> row = new LinkedHashMap<String, Object>();
		row.put("name", kb);
		row.put("endpoint", knowledgebase.getEndpoint());
		row.put("vectorstore", knowledgebase.getVectorstore());
		row.put("textsplitter", knowledgebase.getTextsplitter());
		row.put("datasource", datasource == null ? null : datasource.getName());

		if( vectorstore == null ) {
			row.put("status", "unconfigured");
			row.put("missing", List.of("vector store not configured"));
			return row;
		}

		Map<String, Object> vsConfig = vectorstore.getConfig();
		String schema = vsConfig == null ? null : trimToNull(String.valueOf(vsConfig.get("schemaName")));
		String vectorTableName = vsConfig == null ? null : trimToNull(String.valueOf(vsConfig.get("vectorTableName")));
		if( vectorTableName == null ) {
			vectorTableName = "vector_store";
		}
		row.put("schema", schema);
		row.put("table", vectorTableName);
		row.put("dimensions", vsConfig == null ? null : vsConfig.get("dimensions"));
		row.put(
			"embeddingModel", 
			knowledgebase.getConfig() == null ? null : knowledgebase.getConfig().get("embeddingModel")
		);

		JdbcTemplate jdbc = template(datasource);

		// Which tables the schema holds.
		Set<String> present = new TreeSet<String>(
			jdbc.queryForList(
				"SELECT table_name FROM information_schema.tables WHERE table_schema = ? AND table_type = 'BASE TABLE'", 
				String.class, 
				schema
			)
		);

		Set<String> expected = new LinkedHashSet<String>();
		expected.add(vectorTableName);
		for( String table : LIFECYCLE_TABLES ) {
			expected.add(table);
		}

		List<String> missing = new ArrayList<String>();
		for( String table : expected ) {
			if( !present.contains(table) ) {
				missing.add(table);
			}
		}
		row.put("missing", missing);

		// The chat history tables are unqualified DDL on the
		// datasource, so they live in the connection's default
		// schema and are shared by the knowledge bases on it.
		List<Map<String, Object>> chatTables = jdbc.queryForList(
			"SELECT table_schema, table_name FROM information_schema.tables " +
			"WHERE table_name IN (?, ?) AND table_schema NOT IN ('pg_catalog', 'information_schema')", 
			JdbcChatMemoryRepository.TABLE_NAME, 
			JdbcChatMemoryRepository.SOURCE_TABLE_NAME
		);
		row.put("chatTables", chatTables);

		// The counts, only over the tables that exist.
		long documents = 0;
		long vectors = 0;
		long links = 0;
		long orphans = 0;
		Map<String, Long> verdicts = new LinkedHashMap<String, Long>();

		if( present.contains(vectorTableName) ) {
			vectors = count(jdbc, schema + "." + vectorTableName);
		}
		if( present.contains("document_store") ) {
			documents = count(jdbc, schema + ".document_store");
			for( Map<String, Object> entry : jdbc.queryForList(
				"SELECT status, COUNT(*) AS n FROM " + schema + ".document_store GROUP BY status"
			) ) {
				verdicts.put(
					String.valueOf(entry.get("status")), 
					((Number)entry.get("n")).longValue()
				);
			}
		}
		if( present.contains("document_chunk") ) {
			links = count(jdbc, schema + ".document_chunk");
		}
		if( (present.contains(vectorTableName)) && (present.contains("document_store")) ) {
			orphans = jdbc.queryForObject(
				"SELECT COUNT(*) FROM " + schema + "." + vectorTableName + " v " +
				"WHERE v.metadata->>'parent_document_id' IS NULL " +
				"OR NOT EXISTS (SELECT 1 FROM " + schema + ".document_store d " +
				"WHERE d.id::text = v.metadata->>'parent_document_id')", 
				Long.class
			);
		}

		row.put("documents", documents);
		row.put("vectors", vectors);
		row.put("links", links);
		row.put("orphans", orphans);
		row.put("verdicts", verdicts);

		// The overall verdict: missing tables first, then broken
		// documents, then the orphaned chunks the repair heals.
		String status = "ok";
		if( !missing.isEmpty() ) {
			status = "missing-tables";
		} else {
			long broken = verdicts.getOrDefault(Status.INCOMPLETE.getStatus(), 0L)
				+ verdicts.getOrDefault(Status.INCONSISTENT.getStatus(), 0L)
				+ verdicts.getOrDefault(Status.FAILED.getStatus(), 0L);
			if( (broken > 0) || (orphans > 0) ) {
				status = "needs-repair";
			}
		}
		row.put("status", status);

		return row;

	}

	/**
	 * The parent document ids of stored chunks that name no
	 * registered document - the orphaned chunk groups the repair
	 * re-registers.
	 *
	 * @param driver the knowledge base's driver
	 * @param kb the knowledge base name
	 * @param config the loaded configuration
	 * @return the orphaned parent ids
	 * @throws Exception
	 */
	protected List<String> orphanParentIds(
		IDriver driver, 
		String kb, 
		Config config
	) throws Exception {

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(kb);
		VectorstoreConfig vectorstore = config.getVectorstoreConfig(kb, knowledgebase);
		Map<String, Object> vsConfig = vectorstore.getConfig();
		String schema = trimToNull(String.valueOf(vsConfig.get("schemaName")));
		String vectorTableName = trimToNull(String.valueOf(vsConfig.get("vectorTableName")));
		if( vectorTableName == null ) {
			vectorTableName = "vector_store";
		}

		return driver.jdbcTemplate().queryForList(
			"SELECT DISTINCT metadata->>'parent_document_id' AS pid FROM " +
			schema + "." + vectorTableName +
			" WHERE metadata->>'parent_document_id' IS NOT NULL" +
			" AND metadata->>'parent_document_id' <> ''" +
			" AND metadata->>'parent_document_id' NOT IN (" +
			" SELECT id::text FROM " + schema + ".document_store)", 
			String.class
		);

	}

	/**
	 * Whether a document's stored chunks are internally consistent:
	 * every chunk names the document as its parent and source,
	 * carries the chunk count as its total, and the chunk indexes
	 * are unique. Mirrors the checks the DocumentRepairer runs.
	 *
	 * @param document the registered document
	 * @param chunks its stored chunks
	 * @return whether the chunk set is intact
	 * @throws Exception
	 */
	protected boolean chunksIntact(
		Document document, 
		Collection<Chunk> chunks
	) throws Exception {

		Set<Integer> indexes = new HashSet<Integer>();

		for( Chunk chunk : chunks ) {
			Metadata metadata = new Metadata(chunk);
			if( !document.getId().equalsIgnoreCase(metadata.getParentDocumentId()) ||
				!document.getName().equalsIgnoreCase(metadata.getSource()) ||
				(metadata.getTotalChunks() != chunks.size()) ||
				!indexes.add(metadata.getChunkIndex())
			) {
				return false;
			}
		}

		return true;

	}

	/**
	 * The tables the knowledge base's schema holds, sorted.
	 *
	 * @param driver the knowledge base's driver
	 * @param kb the knowledge base name
	 * @return the schema's table names
	 * @throws Exception
	 */
	protected Set<String> driverTables(
		IDriver driver, 
		String kb
	) throws Exception {
		return new TreeSet<String>(
			driver.jdbcTemplate().queryForList(
				"SELECT table_name FROM information_schema.tables " +
				"WHERE table_schema = ? AND table_type = 'BASE TABLE'", 
				String.class, 
				kb
			)
		);
	}

	/**
	 * The light-weight JDBC template of a datasource, cached per
	 * datasource name: unpooled and cheap, for the status checks
	 * that must not build a store driver.
	 *
	 * @param datasource the datasource config
	 * @return the template over the datasource
	 * @throws Exception
	 */
	protected JdbcTemplate template(
		DatasourceConfig datasource
	) throws Exception {

		if( datasource == null ) {
			throw new KBException("No datasource configured for the check.");
		}

		return templates.computeIfAbsent(
			datasource.getName(), 
			name -> {
				Map<String, Object> config = datasource.getConfig();
				DriverManagerDataSource dataSource = new DriverManagerDataSource(
					String.valueOf(config.get("url")), 
					String.valueOf(config.get("username")), 
					String.valueOf(config.get("password"))
				);
				dataSource.setDriverClassName(String.valueOf(config.get("driver")));
				return new JdbcTemplate(dataSource);
			}
		);

	}

	/**
	 * Count the rows of a table, defensively returning 0 when the
	 * table cannot be read.
	 *
	 * @param jdbc the datasource's template
	 * @param table the fully qualified table name
	 * @return the row count
	 * @throws Exception
	 */
	protected long count(
		JdbcTemplate jdbc, 
		String table
	) throws Exception {
		try {
			Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
			return (count == null) ? 0 : count;
		} catch( Exception e ) {
			return 0;
		}
	}

	/**
	 * The endpoint a new knowledge base binds: the requested one,
	 * else the first configured.
	 */
	protected EndpointConfig pickEndpoint(
		Config config, 
		Map<String, Object> body
	) {
		String name = stringFrom(body, "endpoint");
		for( EndpointConfig endpoint : config.getEndpoints() ) {
			if( (endpoint == null) || (endpoint.getName() == null) ) {
				continue;
			}
			if( (name == null) || endpoint.getName().equalsIgnoreCase(name) ) {
				return endpoint;
			}
		}
		return null;
	}

	/**
	 * The datasource a new knowledge base's store lives in: the
	 * requested one, else the first configured.
	 */
	protected DatasourceConfig pickDatasource(
		Config config, 
		Map<String, Object> body
	) {
		String name = stringFrom(body, "datasource");
		for( DatasourceConfig datasource : config.getDatasources() ) {
			if( (datasource == null) || (datasource.getName() == null) ) {
				continue;
			}
			if( (name == null) || datasource.getName().equalsIgnoreCase(name) ) {
				return datasource;
			}
		}
		return null;
	}

	/**
	 * The textsplitter a new knowledge base splits with: the
	 * requested one, else the first configured.
	 */
	protected TextsplitterConfig pickTextsplitter(
		Config config, 
		Map<String, Object> body
	) {
		String name = stringFrom(body, "textsplitter");
		for( TextsplitterConfig textsplitter : config.getTextsplitters() ) {
			if( (textsplitter == null) || (textsplitter.getName() == null) ) {
				continue;
			}
			if( (name == null) || textsplitter.getName().equalsIgnoreCase(name) ) {
				return textsplitter;
			}
		}
		return null;
	}

	/**
	 * Serialize the config and write it to the live config file the
	 * ConfigLoader prefers over the packaged one, so the new
	 * knowledge base survives restarts.
	 *
	 * @param config the updated configuration
	 * @throws Exception
	 */
	protected void writeLiveConfig(
		Config config
	) throws Exception {

		Gson gson = new GsonBuilder()
			.setPrettyPrinting()
			.disableHtmlEscaping()
			.create();

		java.nio.file.Files.writeString(
			java.nio.file.Path.of(configLoader.liveConfigPath()), 
			gson.toJson(config)
		);

	}

	/**
	 * One repair detail row: the document's name (or the orphaned
	 * chunk group's parent id), what happened to it and its chunk
	 * count.
	 */
	protected Map<String, Object> failedDetail(
		String name, 
		String reason, 
		int chunks
	) {
		Map<String, Object> detail = new LinkedHashMap<String, Object>();
		detail.put("name", name);
		detail.put("reason", reason);
		detail.put("chunks", chunks);
		return detail;
	}

	/**
	 * A trimmed string from a request map, null when absent or the
	 * literal "null" string.
	 */
	protected static String stringFrom(
		Map<String, Object> body, 
		String key
	) {
		if( body == null ) {
			return null;
		}
		Object value = body.get(key);
		return (value == null) ? null : trimToNull(String.valueOf(value));
	}

	/**
	 * An int from a request map with a default.
	 */
	protected static int intFrom(
		Map<String, Object> body, 
		String key, 
		int fallback
	) {
		String value = stringFrom(body, key);
		if( value == null ) {
			return fallback;
		}
		try {
			return Integer.parseInt(value);
		} catch( NumberFormatException e ) {
			return fallback;
		}
	}

	/**
	 * The string trimmed, null when blank.
	 */
	protected static String trimToNull(
		String value
	) {
		if( (value == null) || value.trim().isEmpty() || "null".equals(value) ) {
			return null;
		}
		return value.trim();
	}

}