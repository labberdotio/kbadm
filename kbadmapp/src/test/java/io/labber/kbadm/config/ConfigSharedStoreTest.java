//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The physical-store sharing decision the retrieval and import
 * scoping relies on: two knowledge bases resolving to one datasource
 * and one schema/table share a physical store, whatever their
 * vectorstore names say; an incomplete chain fails closed.
 */
class ConfigSharedStoreTest {

	private static DatasourceConfig datasource(
		String name,
		String url
	) {
		DatasourceConfig datasource = new DatasourceConfig();
		datasource.setName(name);
		datasource.setConfig(Map.of("url", url));
		return datasource;
	}

	private static VectorstoreConfig vectorstore(
		String name,
		String datasource,
		String schema,
		String table
	) {
		VectorstoreConfig vectorstore = new VectorstoreConfig();
		vectorstore.setName(name);
		vectorstore.setDatasource(datasource);
		vectorstore.setConfig(Map.of(
			"schemaName", schema,
			"vectorTableName", table
		));
		return vectorstore;
	}

	private static KnowledgebaseConfig knowledgebase(
		String name,
		String vectorstore
	) {
		KnowledgebaseConfig knowledgebase = new KnowledgebaseConfig();
		knowledgebase.setName(name);
		knowledgebase.setVectorstore(vectorstore);
		return knowledgebase;
	}

	private static Config config(
		List<KnowledgebaseConfig> knowledgebases,
		List<VectorstoreConfig> vectorstores,
		List<DatasourceConfig> datasources
	) {
		Config config = new Config();
		config.setKnowledgebases(knowledgebases);
		config.setVectorstores(vectorstores);
		config.setDatasources(datasources);
		return config;
	}

	@Test
	void twoKnowledgebasesOnOneTableAreShared() {
		// Different vectorstore names, one physical table.
		Config config = config(
			List.of(
				knowledgebase("kb-a", "store-a"),
				knowledgebase("kb-b", "store-b")
			),
			List.of(
				vectorstore("store-a", "pg", "public", "vector_store"),
				vectorstore("store-b", "pg", "public", "vector_store")
			),
			List.of(datasource("pg", "jdbc:postgresql://host/db"))
		);

		assertTrue(config.isVectorStoreShared(config.getKnowledgebaseConfig("kb-a")));
		assertTrue(config.isVectorStoreShared(config.getKnowledgebaseConfig("kb-b")));
	}

	@Test
	void distinctTablesArePrivate() {
		Config config = config(
			List.of(
				knowledgebase("kb-a", "store-a"),
				knowledgebase("kb-b", "store-b")
			),
			List.of(
				vectorstore("store-a", "pg", "public", "vector_store_a"),
				vectorstore("store-b", "pg", "public", "vector_store_b")
			),
			List.of(datasource("pg", "jdbc:postgresql://host/db"))
		);

		assertFalse(config.isVectorStoreShared(config.getKnowledgebaseConfig("kb-a")));
	}

	@Test
	void distinctSchemasArePrivate() {
		Config config = config(
			List.of(
				knowledgebase("kb-a", "store-a"),
				knowledgebase("kb-b", "store-b")
			),
			List.of(
				vectorstore("store-a", "pg", "schema_a", "vector_store"),
				vectorstore("store-b", "pg", "schema_b", "vector_store")
			),
			List.of(datasource("pg", "jdbc:postgresql://host/db"))
		);

		assertFalse(config.isVectorStoreShared(config.getKnowledgebaseConfig("kb-a")));
	}

	@Test
	void distinctDatasourceUrlsArePrivate() {
		Config config = config(
			List.of(
				knowledgebase("kb-a", "store-a"),
				knowledgebase("kb-b", "store-b")
			),
			List.of(
				vectorstore("store-a", "pg-a", "public", "vector_store"),
				vectorstore("store-b", "pg-b", "public", "vector_store")
			),
			List.of(
				datasource("pg-a", "jdbc:postgresql://host-a/db"),
				datasource("pg-b", "jdbc:postgresql://host-b/db")
			)
		);

		assertFalse(config.isVectorStoreShared(config.getKnowledgebaseConfig("kb-a")));
	}

	@Test
	void anIncompleteChainFailsClosed() {
		// The knowledge base names a vectorstore that does not
		// resolve: the sharing decision cannot be made at all, so it
		// is rejected instead of guessed.
		Config config = config(
			List.of(knowledgebase("kb-a", "missing")),
			List.of(),
			List.of(datasource("pg", "jdbc:postgresql://host/db"))
		);

		assertThrows(
			IllegalStateException.class,
			() -> config.isVectorStoreShared(config.getKnowledgebaseConfig("kb-a"))
		);
	}

	@Test
	void anUnknownKnowledgebaseIsRejected() {
		Config config = config(
			List.of(), List.of(),
			List.of(datasource("pg", "jdbc:postgresql://host/db"))
		);

		assertThrows(
			IllegalStateException.class,
			() -> config.isVectorStoreShared(config.getKnowledgebaseConfig("kb-a"))
		);
	}

	@Test
	void anIncompleteCandidateFailsClosed() {
		// One knowledge base resolves completely, another does not:
		// the unresolved one could point anywhere, so the resolved
		// one is treated as shared.
		Config config = config(
			List.of(
				knowledgebase("kb-a", "store-a"),
				knowledgebase("kb-b", "missing")
			),
			List.of(
				vectorstore("store-a", "pg", "public", "vector_store")
			),
			List.of(datasource("pg", "jdbc:postgresql://host/db"))
		);

		assertTrue(config.isVectorStoreShared(config.getKnowledgebaseConfig("kb-a")));
	}

	@Test
	void kbIdentityIsCanonicalWhenSharingIsDecided() {
		Config config = config(
			List.of(
				knowledgebase("KB-A", "store-a"),
				knowledgebase("kb-b", "store-b")
			),
			List.of(
				vectorstore("store-a", "pg", "public", "vector_store_a"),
				vectorstore("store-b", "pg", "public", "vector_store_b")
			),
			List.of(datasource("pg", "jdbc:postgresql://host/db"))
		);

		// The case variant resolves to the same knowledge base.
		assertFalse(config.isVectorStoreShared(config.getKnowledgebaseConfig(" kb-a ")));
	}

}