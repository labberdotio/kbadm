
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.impl.pgvector;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;

import org.springframework.ai.bedrock.converse.BedrockChatOptions;
import org.springframework.ai.bedrock.converse.BedrockProxyChatModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
// import org.springframework.ai.model.SimpleApiKey;
// import org.springframework.ai.openai.api.OpenAiApi;
// import org.springframework.ai.ollama.OllamaChatModel;
// import org.springframework.ai.ollama.OllamaEmbeddingModel;
// import org.springframework.ai.ollama.api.OllamaApi;
// import org.springframework.ai.ollama.api.OllamaChatOptions;
// import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore.PgDistanceType;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore.PgIndexType;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.jdbc.core.JdbcTemplate;

import software.amazon.awssdk.regions.Region;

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
public class PgVectorStoreDriverBuilder extends StoreDriverBuilder {

	/**
	 * Request timeout applied to the OpenAI-compatible chat and embedding
	 * model options; used as the connect, read, write and overall per-call
	 * timeout of every model request.
	 */
	private Duration timeout = Duration.ofSeconds(600);

	/**
	 * Cache of the drivers built per knowledge base. Building a driver
	 * opens a JDBC connection pool, so drivers must be reused: creating
	 * one per request leaks pools and exhausts the database server's
	 * connection limit. The config is loaded from the classpath and is
	 * static for the lifetime of the application, so a driver built for
	 * a knowledge base never needs to be rebuilt.
	 */
	private final ConcurrentHashMap<String, PgVectorStoreDriverImpl> drivers = new ConcurrentHashMap<>();

	/**
	 * Sets the request timeout applied to the OpenAI-compatible chat and
	 * embedding model options built with this builder. The timeout is used
	 * as the connect, read, write and overall per-call timeout of every
	 * model request, so a streamed generation must complete within it.
	 * 
	 * @param timeout the timeout duration
	 */
	public void setTimeout(
		Duration timeout
	) {
		this.timeout = timeout;
	}

	/**
	 * 
	 * @param kb
	 * @param config
	 */
	public PgVectorStoreDriverImpl getDriver(
		String kb, 
		Config config
	) throws KBException {

		// Cache per knowledge base: every built driver holds a JDBC
		// connection pool, so rebuilding on each request would leak
		// pools until the database server refuses new connections.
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
	private PgVectorStoreDriverImpl getDriverUncached(
		String kb, 
		Config config
	) throws KBException {

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(kb);
		EndpointConfig endpoint = config.getEndpointConfig(kb, knowledgebase);
		EndpointConfig chatEndpoint = config.getChatEndpointConfig(kb, knowledgebase);
		VectorstoreConfig vectorstore = config.getVectorstoreConfig(kb, knowledgebase);
		DatasourceConfig datasource = config.getDatasourceConfig(kb, vectorstore);
		TextsplitterConfig textsplitter = config.getTextsplitterConfig(kb, knowledgebase);

		return this.getDriver(
			kb, 
			endpoint, 
			chatEndpoint, 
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
	public PgVectorStoreDriverImpl getDriver(
		String kb, 
		EndpointConfig endpoint, 
		DatasourceConfig datasource, 
		TextsplitterConfig textsplitter, 
		VectorstoreConfig vectorstore, 
		KnowledgebaseConfig knowledgebase
	) throws KBException {
		return this.getDriver(
			kb, 
			endpoint, 
			null, 
			datasource, 
			textsplitter, 
			vectorstore, 
			knowledgebase
		);
	}

	/**
	 * Builds a driver with an explicit chat endpoint: the chat model
	 * comes from the chat endpoint while the embedding model keeps
	 * coming from the knowledge base's normal endpoint. A null chat
	 * endpoint falls back to the normal endpoint for both.
	 *
	 * @param kb
	 * @param endpoint
	 * @param chatEndpoint
	 * @param datasource
	 * @param textsplitter
	 * @param vectorstore
	 * @param knowledgebase
	 */
	public PgVectorStoreDriverImpl getDriver(
		String kb, 
		EndpointConfig endpoint, 
		EndpointConfig chatEndpoint, 
		DatasourceConfig datasource, 
		TextsplitterConfig textsplitter, 
		VectorstoreConfig vectorstore, 
		KnowledgebaseConfig knowledgebase
	) throws KBException {
		return this.buildDriver(
			kb, 
			endpoint, 
			chatEndpoint, 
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
	public PgVectorStoreDriverImpl buildDriver(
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
			null, 
			datasource, 
			textsplitter, 
			vectorstore, 
			knowledgebase
		);
	}

	/**
	 * Builds a driver with an explicit chat endpoint: the chat model
	 * comes from the chat endpoint while the embedding model keeps
	 * coming from the knowledge base's normal endpoint. A null chat
	 * endpoint falls back to the normal endpoint for both.
	 *
	 * @param kb
	 * @param endpoint
	 * @param chatEndpoint
	 * @param datasource
	 * @param textsplitter
	 * @param vectorstore
	 * @param knowledgebase
	 */
	public PgVectorStoreDriverImpl buildDriver(
		String kb, 
		EndpointConfig endpoint, 
		EndpointConfig chatEndpoint, 
		DatasourceConfig datasource, 
		TextsplitterConfig textsplitter, 
		VectorstoreConfig vectorstore, 
		KnowledgebaseConfig knowledgebase
	) throws KBException {

		String schemaName;
		String vectorTableName;
		String columnTypeName;

		int dimensions;
		PgIndexType indexType = PgIndexType.HNSW;
		PgDistanceType distanceType = PgDistanceType.COSINE_DISTANCE;

		// String model;
		// String embeddingModel;

		DataSource dataSource = null;
		JdbcTemplate jdbcTemplate = null;

		// OllamaApi ollamaApi = null;
		// OpenAiApi openAiApi = null;
		ChatClient chatClient = null;
		VectorStore vectorStore = null;

		EmbeddingModel embeddingModel = null;

		PgVectorStoreDriverImpl driver = null;

		schemaName = vectorstore.getConfig().get("schemaName").toString();
		vectorTableName = vectorstore.getConfig().get("vectorTableName").toString();
		columnTypeName = "uuid";

		dimensions = Integer.parseInt(vectorstore.getConfig().get("dimensions").toString());

		DataSourceBuilder dataSourceBuilder = DataSourceBuilder.create();
		dataSourceBuilder.driverClassName(datasource.getConfig().get("driver").toString());
		dataSourceBuilder.url(datasource.getConfig().get("url").toString());
		dataSourceBuilder.username(datasource.getConfig().get("username").toString());
		dataSourceBuilder.password(datasource.getConfig().get("password").toString());

		// The datasource may cap its pool with an optional
		// "maximumPoolSize" config key; the default is small because
		// the database server is shared with other services.
		int maximumPoolSize = datasource.getConfig().containsKey("maximumPoolSize") ?
			Integer.parseInt(datasource.getConfig().get("maximumPoolSize").toString()) : 5;
		dataSourceBuilder.type(HikariDataSource.class);

		// model = endpoint.getConfig().get("model").toString();
		// model = knowledgebase.getConfig().get("model").toString();

		// embeddingModel = endpoint.getConfig().get("embeddingModel").toString();
		// embeddingModel = knowledgebase.getConfig().get("embeddingModel").toString();

		dataSource = dataSourceBuilder.build();
		// Apply the pool cap before the pool is first used.
		HikariDataSource hikariDataSource = (HikariDataSource)dataSource;
		hikariDataSource.setMaximumPoolSize(maximumPoolSize);

		// The pool is open from here on. A failed build must close
		// it: the driver cache never holds a failed build, so every
		// retry against a broken knowledge base would otherwise leak
		// another pool until the database server refuses connections.
		try {

			jdbcTemplate =  new JdbcTemplate(dataSource);

			// ollamaApi = OllamaApi.builder().baseUrl(
			// 	endpoint.getConfig().get("url").toString()
			// ).build();

			// openAiApi = OpenAiApi.builder().baseUrl(
			// 	endpoint.getConfig().get("url").toString()
			// ).build();

			// OllamaChatModel chatModel = OllamaChatModel.builder().ollamaApi(
			// 	ollamaApi
			// // ).defaultOptions(
			// ).options(
			// 	OllamaChatOptions.builder().model(
			// 		// endpoint.getConfig().get("model").toString()
			// 		knowledgebase.getConfig().get("model").toString()
			// 	).build()
			// ).build();

			// The chat model is built from the knowledge base's chat
			// endpoint: a "bedrock" type endpoint builds the Spring AI
			// Bedrock Converse chat model (Amazon Nova through the
			// Converse API), any other type the OpenAI-compatible one.
			// A null chat endpoint falls back to the knowledge base's
			// normal endpoint. The embedding model below always comes
			// from the normal endpoint: the vector store's dimensions
			// are pinned to its embedding model, so the embeddings
			// must not move with the chat model.
			EndpointConfig chatSource = (chatEndpoint != null) ? chatEndpoint : endpoint;

			if( "bedrock".equalsIgnoreCase(chatSource.getType()) ) {

				// No credentials are configured: the Spring AWS SDK
				// default credentials chain supplies them - the EC2
				// instance role in production, AWS_PROFILE in
				// development and test. The model id must be an
				// inference profile id (us.-prefixed for on-demand
				// Nova); the bare model id is rejected by Bedrock.
				String region = chatSource.getConfig().get("region").toString();
				String model = (knowledgebase.getConfig().containsKey("chatModel")) ?
					knowledgebase.getConfig().get("chatModel").toString() :
					chatSource.getConfig().get("model").toString();

				BedrockProxyChatModel bedrockChatModel = BedrockProxyChatModel.builder()
					.region(
						Region.of(region)
					).timeout(
						timeout
					).options(
						BedrockChatOptions.builder().model(
							model
						).build()
					).build();

				chatClient = ChatClient.builder(
					bedrockChatModel
				).build();

			} else {

				OpenAiChatModel chatModel = OpenAiChatModel.builder().options(
					OpenAiChatOptions.builder().baseUrl(
						endpoint.getConfig().get("url").toString()
					).apiKey(
						"sk-none"
					).model(
						// endpoint.getConfig().get("model").toString()
						knowledgebase.getConfig().get("model").toString()
					).timeout(
						timeout
					// Hybrid-thinking models (qwen3 on llama.cpp) only stream
					// reasoning_content when chat_template_kwargs.thinking is
					// true; extraBody is forwarded as additional request body
					// properties by the OpenAI client.
					).extraBody(
						Map.of("chat_template_kwargs", Map.of("thinking", true))
					// Keep reasoning content out of the replayed history; the
					// llama.cpp template does not need past thinking and it
					// bloats every follow-up request.
					).replayReasoningContent(
						false
					).build()
				).build();

				chatClient = ChatClient.builder(
					chatModel
				).build();

			}

			// embeddingModel = OllamaEmbeddingModel.builder().ollamaApi(
			// 	ollamaApi
			// // ).defaultOptions(
			// ).options(
			// 	OllamaEmbeddingOptions.builder().model(
			// 		// endpoint.getConfig().get("embeddingModel").toString()
			// 		knowledgebase.getConfig().get("embeddingModel").toString()
			// 	).build()
			// ).build();

			embeddingModel = OpenAiEmbeddingModel.builder().metadataMode(
				MetadataMode.EMBED
			).options(
				OpenAiEmbeddingOptions.builder().baseUrl(
					endpoint.getConfig().get("url").toString()
				).apiKey(
					"sk-none"
				).model(
					// endpoint.getConfig().get("embeddingModel").toString()
					knowledgebase.getConfig().get("embeddingModel").toString()
				).timeout(
					timeout
				).build()
			).build();

			// // createSchema(
			// initSchema();

			vectorStore = PgVectorStore.builder(
				jdbcTemplate, 
				embeddingModel
			).indexType(
				indexType
			).distanceType(
				distanceType
			).dimensions(
				dimensions
			).schemaName(
				schemaName
			).vectorTableName(
				vectorTableName
			).initializeSchema(
				false
			).removeExistingVectorStoreTable(
				false
			).build();

			Map<String, Object> properties = new HashMap<String, Object>();
			properties.put("name", "");

			properties.put("dimensions", dimensions);
			properties.put("schemaName", schemaName);
			properties.put("vectorTableName", vectorTableName);
			properties.put("initializeSchema", false);
			properties.put("recreateSchema", false);

			driver = new PgVectorStoreDriverImpl(
				jdbcTemplate, 
				chatClient, 
				vectorStore, 
				new PgVectorStoreImpl(
					new PgVectorStoreConfigImpl(properties), 
					new PgVectorStoreMetadataImpl()
				)
			);

			return driver;

		} catch( Exception e ) {
			// The pool is open: close it so a failed build never
			// leaks its connections back onto the server.
			hikariDataSource.close();
			if( e instanceof KBException ) {
				throw (KBException)e;
			}
			if( e instanceof RuntimeException ) {
				throw (RuntimeException)e;
			}
			throw new KBException(e);
		}
	}

}
