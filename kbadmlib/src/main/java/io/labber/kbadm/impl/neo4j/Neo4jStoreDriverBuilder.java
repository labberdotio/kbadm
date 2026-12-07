
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.impl.neo4j;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.TokenCountBatchingStrategy;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.neo4j.Neo4jVectorStore;
import org.springframework.ai.vectorstore.neo4j.Neo4jVectorStore.Neo4jDistanceType;

import io.labber.kbadm.KBException;
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.DatasourceConfig;
import io.labber.kbadm.config.EndpointConfig;
import io.labber.kbadm.config.KnowledgebaseConfig;
import io.labber.kbadm.config.TextsplitterConfig;
import io.labber.kbadm.config.VectorstoreConfig;
import io.labber.kbadm.store.StoreDriverBuilder;

/**
 * 
 * @author john
 *
 */
public class Neo4jStoreDriverBuilder extends StoreDriverBuilder {

	/**
	 * Cache of the drivers built per knowledge base. Every built driver
	 * holds a Neo4j driver connection, so drivers must be reused instead
	 * of being rebuilt on each request. The config is loaded from the
	 * classpath and is static for the lifetime of the application.
	 */
	private final ConcurrentHashMap<String, Neo4jStoreDriverImpl> drivers = new ConcurrentHashMap<>();

	/**
	 * 
	 * @param kb
	 * @param config
	 */
	public Neo4jStoreDriverImpl getDriver(
		String kb, 
		Config config
	) throws KBException {

		// Cache per knowledge base to avoid leaking a Neo4j connection
		// per request.
		try {
			return this.drivers.computeIfAbsent(
				kb, 
				name -> {
					try {
						return this.getDriverUncached(name, config);
					} catch( KBException e ) {
						throw new IllegalStateException(e);
					}
				}
			);
		} catch( IllegalStateException e ) {
			if( e.getCause() instanceof KBException ) {
				throw (KBException)e.getCause();
			}
			throw e;
		}

	}

	/**
	 * Builds a fresh driver without consulting the cache.
	 * 
	 * @param kb
	 * @param config
	 * @return
	 * @throws KBException
	 */
	private Neo4jStoreDriverImpl getDriverUncached(
		String kb, 
		Config config
	) throws KBException {

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(kb);
		EndpointConfig endpoint = config.getEndpointConfig(kb, knowledgebase);
		VectorstoreConfig vectorstore = config.getVectorstoreConfig(kb, knowledgebase);
		DatasourceConfig datasource = config.getDatasourceConfig(kb, vectorstore);
		TextsplitterConfig textsplitter = config.getTextsplitterConfig(kb, knowledgebase);

		return this.getDriver(
			kb, 
			endpoint, 
			datasource, 
			textsplitter, 
			vectorstore, 
			knowledgebase
		);

	}

	/**
	 * 
	 * @param kb
	 * @param endpoint
	 * @param datasource
	 * @param textsplitter
	 * @param vectorstore
	 * @param knowledgebase
	 */
	public Neo4jStoreDriverImpl getDriver(
		String kb, 
		EndpointConfig endpoint, 
		DatasourceConfig datasource, 
		TextsplitterConfig textsplitter, 
		VectorstoreConfig vectorstore, 
		KnowledgebaseConfig knowledgebase
	) throws KBException {
		return this.buildDriver(
			kb, 
			endpoint, 
			datasource, 
			textsplitter, 
			vectorstore, 
			knowledgebase
		);
	}

	/**
	 * 
	 * @param kb
	 * @param endpoint
	 * @param datasource
	 * @param textsplitter
	 * @param vectorstore
	 * @param knowledgebase
	 */
	public Neo4jStoreDriverImpl buildDriver(
		String kb, 
		EndpointConfig endpoint, 
		DatasourceConfig datasource, 
		TextsplitterConfig textsplitter, 
		VectorstoreConfig vectorstore, 
		KnowledgebaseConfig knowledgebase
	) throws KBException {

		// String databaseName = null;

		// String indexType = null;
		String indexName = null;
		String labelName = null;
		String embeddingProperty = null;
		Neo4jDistanceType distanceType = Neo4jDistanceType.COSINE;

		int dimensions;

		// String model;
		// String embeddingModel;

		Driver neo4jDriver = null;

		OllamaApi ollamaApi = null;
		ChatClient chatClient = null;
		VectorStore vectorStore = null;

		EmbeddingModel embeddingModel = null;

		Neo4jStoreDriverImpl driver = null;

		// databaseName = "neo4j";

		// indexType = null;
		indexName = "custom-index";
		labelName = "Document";
		embeddingProperty = "embedding";
		distanceType = Neo4jDistanceType.COSINE;

		dimensions = Integer.parseInt(vectorstore.getConfig().get("dimensions").toString());

		// neo4jDriver = GraphDatabase.driver("neo4j://10.88.88.194:7687",
		neo4jDriver = GraphDatabase.driver("neo4j://10.88.88.195:7687",
            AuthTokens.basic("neo4j", "neo4j"));

		ollamaApi = OllamaApi.builder().baseUrl(
			endpoint.getConfig().get("url").toString()
		).build();

		OllamaChatModel chatModel = OllamaChatModel.builder().ollamaApi(
			ollamaApi
		// ).defaultOptions(
		).options(
			OllamaChatOptions.builder().model(
				// endpoint.getConfig().get("model").toString()
				knowledgebase.getConfig().get("model").toString()
			).build()
		).build();

		chatClient = ChatClient.builder(
			chatModel
		).build();

		embeddingModel = OllamaEmbeddingModel.builder().ollamaApi(
			ollamaApi
		// ).defaultOptions(
		).options(
			OllamaEmbeddingOptions.builder().model(
				// endpoint.getConfig().get("embeddingModel").toString()
				knowledgebase.getConfig().get("embeddingModel").toString()
			).build()
		).build();

		// // createSchema(
		// initSchema();

		vectorStore = Neo4jVectorStore.builder(
			neo4jDriver, 
			embeddingModel
		)
		// .databaseName(
		// 	databaseName // config.getDatabaseName()
		// )
		.distanceType(
			distanceType // config.getDistanceType()
		).embeddingDimension(
			dimensions // config.getDimensions()
		).label(
			labelName // config.getLabelName()
		).embeddingProperty(
			embeddingProperty // config.getEmbeddingProperty()
		).indexName(
			indexName // config.getIndexName()
		).initializeSchema(
			false // config.isInitializeSchema()
		).batchingStrategy(
			new TokenCountBatchingStrategy()
		).build();

		Map<String, Object> properties = new HashMap<String, Object>();
		properties.put("name", "");

		properties.put("dimensions", 768);
		properties.put("schemaName", "kbtwo");
		properties.put("vectorTableName", "vector_store");
		properties.put("initializeSchema", false);
		properties.put("recreateSchema", false);

		driver = new Neo4jStoreDriverImpl(
			neo4jDriver, 
			chatClient, 
			vectorStore, 
			new Neo4jStoreImpl(
				new Neo4jStoreConfigImpl(properties), 
				new Neo4jStoreMetadataImpl()
			)
		);

		return driver;
	}

}
