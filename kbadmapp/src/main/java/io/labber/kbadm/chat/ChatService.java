
//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

// import org.neo4j.driver.AuthTokens;
// import org.neo4j.driver.Driver;
// import org.neo4j.driver.GraphDatabase;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
// import org.springframework.ai.chat.memory.ChatMemoryRepository;
// import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.TokenCountBatchingStrategy;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.ai.vectorstore.VectorStore;
// import org.springframework.ai.vectorstore.neo4j.Neo4jVectorStore;
// import org.springframework.ai.vectorstore.neo4j.Neo4jVectorStore.Neo4jDistanceType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;

import reactor.core.publisher.Flux;

import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
// import io.labber.kbadm.impl.neo4j.Neo4jStoreConfigLoader;
import io.labber.kbadm.impl.pgvector.PgVectorStoreConfigLoader;

/**
 * 
 * @author john
 *
 */
@Component
public class ChatService {

	public static final int RE2_ADVISOR_ORDER = 1;
	public static final int MEM_ADVISOR_ORDER = 2;
	public static final int KB_ADVISOR_ORDER = 3;
	public static final int SUGG_ADVISOR_ORDER = 99;
	public static final int LOG_ADVISOR_ORDER = 100;

	protected boolean started = false;
	protected boolean thinking = false;
	protected boolean texting = false;

	protected ChatClient chatClient = null;
	protected VectorStore vectorStore = null;

	protected QuestionAnswerAdvisor vectorStoreAdvisor = null;
	protected MessageChatMemoryAdvisor chatMemoryAdvisor = null;

	@Autowired
	protected ConfigLoader configLoader = null;

	// PgVectorStoreConfigLoader loader = null;
	protected PgVectorStoreConfigLoader loader = null;

	// protected String kb = "kbzero";
	protected String kb = "intervaldata";

	/**
	 * 
	 * @return
	 * @throws Exception
	 */
	@PostConstruct
	public void init() throws Exception {
		if( this.loader == null ) {
			Config config = configLoader.loadConfig();
			this.loader = new PgVectorStoreConfigLoader(
				this.kb, 
				config
			);
		}
	}

	/**
	 * 
	 * @return
	 */
	public ChatClient chatClient() {

		if( this.chatClient != null ) {
			return this.chatClient;
		}

		/*
		OllamaApi ollamaApi = OllamaApi.builder().baseUrl(
			url
		).build();

		OllamaChatModel chatModel = OllamaChatModel.builder().ollamaApi(
			ollamaApi
		// ).defaultOptions(
		).options(
			OllamaChatOptions.builder().model(
				model
			).enableThinking().build()
		).build();

		ChatClient chatClient = ChatClient.builder(
			chatModel
		).build();
		*/

		ChatClient chatClient = this.loader.driver().chatClient();

		this.chatClient = chatClient;

		return chatClient;
	}

	/**
	 * 
	 * @return
	 */
	public VectorStore vectorStore() {

		if( this.vectorStore != null ) {
			return this.vectorStore;
		}

		/*
		String databaseName = "neo4j";

		// String indexType = null;
		String indexName = "custom-index";
		String labelName = "Document";
		String embeddingProperty = "embedding";
		Neo4jDistanceType distanceType = Neo4jDistanceType.COSINE;

		int dimensions = 1536; // 1024;

		OllamaApi ollamaApi = OllamaApi.builder().baseUrl(
			url
		).build();

		// Driver neo4jDriver = GraphDatabase.driver("neo4j://10.88.88.194:7687",
		Driver neo4jDriver = GraphDatabase.driver("neo4j://10.88.88.195:7687",
			AuthTokens.basic("neo4j", "neo4j"));

		EmbeddingModel embeddingModel = OllamaEmbeddingModel.builder().ollamaApi(
			ollamaApi
		// ).defaultOptions(
		).options(
			OllamaEmbeddingOptions.builder().model(
				model
			).build()
		).build();

		VectorStore vectorStore = Neo4jVectorStore.builder(
			neo4jDriver, 
			embeddingModel
		)
		.distanceType(
			distanceType // this.config.getDistanceType()
		).embeddingDimension(
			dimensions // this.config.getDimensions()
		).label(
			labelName // this.config.getLabelName()
		).embeddingProperty(
			embeddingProperty // this.config.getEmbeddingProperty()
		).indexName(
			indexName // this.config.getIndexName()
		).initializeSchema(
			false // this.config.isInitializeSchema()
		).batchingStrategy(
			new TokenCountBatchingStrategy()
		).build();
		*/

		VectorStore vectorStore = this.loader.driver().vectorStore();

		this.vectorStore = vectorStore;

		return vectorStore;
	}

	/**
	 * 
	 * @return
	 */
	public QuestionAnswerAdvisor vectorStoreAdvisor() {

		if( this.vectorStoreAdvisor != null ) {
			return this.vectorStoreAdvisor;
		}

		QuestionAnswerAdvisor vectorStoreAdvisor = QuestionAnswerAdvisor.builder(
			this.vectorStore()
		)
		.order(KB_ADVISOR_ORDER)
		.build();

		this.vectorStoreAdvisor = vectorStoreAdvisor;

		return vectorStoreAdvisor;
	}

	/**
	 * 
	 * @return
	 */
	public MessageChatMemoryAdvisor chatMemoryAdvisor(
		
	) {

		if( this.chatMemoryAdvisor != null ) {
			return this.chatMemoryAdvisor;
		}

		// 
		// ChatMemoryRepository chatMemoryRepository = new InMemoryChatMemoryRepository();
		ChatMemoryRepository chatMemoryRepository = new ChatMemoryRepository();

		// 
		ChatMemory chatMemory = MessageWindowChatMemory.builder()
			.chatMemoryRepository(chatMemoryRepository)
			.maxMessages(20)
			.build();

		MessageChatMemoryAdvisor chatMemoryAdvisor = MessageChatMemoryAdvisor.builder(
			chatMemory
		)
		.order(MEM_ADVISOR_ORDER)
		.build();

		this.chatMemoryAdvisor = chatMemoryAdvisor;

		return chatMemoryAdvisor;
	}

	/**
	 * 
	 * @param delta
	 * @return
	 */
	public ChatChunkResponse map(String delta) {
		return new ChatChunkResponse(delta);
	}

	/**
	 * 
	 * @param response
	 * @return
	 */
	public ChatTypeResponse map(ChatResponse response) {
		if( response.getResult().getMetadata().containsKey("thinking")) {
			return new ChatTypeResponse(
				"message", 
				"reasoning-1", 
				"reasoning", 
				response.getResult().getOutput().getText()
			);
		}
		return new ChatTypeResponse(
			"message", 
			"text-1", 
			"text", 
			response.getResult().getOutput().getText()
		);
	}

	/**
	 * 
	 * @param response
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> flatMap(ChatResponse response) {

		if( this.started == false ) {
			this.started = true;
			return Flux.just(
				ServerSentEvent.<ChatTypeResponse>builder()
				.id("message")
				.event("start")
				.data(
					new ChatTypeResponse(
						"message", 
						"text-1", 
						"start", 
						response.getResult().getOutput().getText()
					)
				)
				.build()
			);
		}

		if( response.getResult().getMetadata().containsKey("thinking")) {

			if( this.thinking == false ) {
				this.thinking = true;
				return Flux.just(
					ServerSentEvent.<ChatTypeResponse>builder()
						.id("message")
						.event("reasoning-start")
						.data(
							new ChatTypeResponse(
								"message", 
								"reasoning-1", 
								"reasoning-start", 
								// response.getResult().getOutput().getText()
								response.getResult().getMetadata().get("thinking").toString()
							)
						)
						.build(), 
					ServerSentEvent.<ChatTypeResponse>builder()
						.id("message")
						.event("reasoning-delta")
						.data(
							new ChatTypeResponse(
								"message", 
								"reasoning-1", 
								"reasoning-delta", 
								// response.getResult().getOutput().getText()
								response.getResult().getMetadata().get("thinking").toString()
							)
						)
						.build()
				);
			} else {
				return Flux.just(
					ServerSentEvent.<ChatTypeResponse>builder()
						.id("message")
						.event("reasoning-delta")
						.data(
							new ChatTypeResponse(
								"message", 
								"reasoning-1", 
								"reasoning-delta", 
								// response.getResult().getOutput().getText()
								response.getResult().getMetadata().get("thinking").toString()
							)
						)
						.build()
				);
			}

		}

		if( response.getMetadata().containsKey("done") ) {
			if( Boolean.parseBoolean(
				response.getMetadata().get("done").toString()
			)) {
				this.started = false;
				this.thinking = false;
				this.texting = false;
				return Flux.just(
					ServerSentEvent.<ChatTypeResponse>builder()
						.id("message")
						.event("text-end")
						.data(
							new ChatTypeResponse(
								"message", 
								"text-1", 
								"text-end", 
								response.getResult().getOutput().getText()
							)
						)
						.build(), 
					ServerSentEvent.<ChatTypeResponse>builder()
						.id("message")
						.event("finish")
						.data(
							new ChatTypeResponse(
								"message", 
								"text-1", 
								"finish", 
								response.getResult().getOutput().getText()
							)
						)
						.build()
				);
			}
		}

		if( this.texting == false ) {
			this.thinking = false;
			this.texting = true;
			return Flux.just(
				ServerSentEvent.<ChatTypeResponse>builder()
				.id("message")
				.event("reasoning-end")
				.data(
					new ChatTypeResponse(
						"message", 
						"reasoning-1", 
						"reasoning-end", 
						// response.getResult().getOutput().getText()
						// response.getResult().getMetadata().get("thinking").toString()
						null
					)
				)
				.build(), 
				ServerSentEvent.<ChatTypeResponse>builder()
					.id("message")
					.event("text-start")
					.data(
						new ChatTypeResponse(
							"message", 
							"text-1", 
							"text-start", 
							response.getResult().getOutput().getText()
						)
					)
					.build(), 
				ServerSentEvent.<ChatTypeResponse>builder()
					.id("message")
					.event("text-delta")
					.data(
						new ChatTypeResponse(
							"message", 
							"text-1", 
							"text-delta", 
							response.getResult().getOutput().getText()
						)
					)
					.build()
			);
		} else {
			return Flux.just(
				ServerSentEvent.<ChatTypeResponse>builder()
					.id("message")
					.event("text-delta")
					.data(
						new ChatTypeResponse(
							"message", 
							"text-1", 
							"text-delta", 
							response.getResult().getOutput().getText()
						)
					)
					.build()
			);
		}

	}

	/**
	 * 
	 * @param prompt
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt
	) {

		// // 
		// // ChatMemoryRepository chatMemoryRepository = new InMemoryChatMemoryRepository();
		// ChatMemoryRepository chatMemoryRepository = new ChatMemoryRepository();

		// // 
		// ChatMemory chatMemory = MessageWindowChatMemory.builder()
		// 	.chatMemoryRepository(chatMemoryRepository)
		// 	.maxMessages(20)
		// 	.build();

		// return chatClient.prompt()
		return this.chatClient().prompt()
			.advisors(
				this.vectorStoreAdvisor(), 
				// MessageChatMemoryAdvisor.builder(
				// 	chatMemory
				// ) .build(), 
				this.chatMemoryAdvisor(), 
				new ReReadingAdvisor().withOrder(RE2_ADVISOR_ORDER), 
				new SuggestionGeneratingAdvisor2().withOrder(SUGG_ADVISOR_ORDER), 
				new SimpleLoggerAdvisor().withOrder(LOG_ADVISOR_ORDER)
			)
			.advisors(
				a -> a.param(
					ChatMemory.CONVERSATION_ID, 
					"conversation1"
				)
			)
			.user(userMessage -> userMessage.text(prompt))
			.stream()
			.chatResponse()
			// .filter(response -> response.getResult() != null)
			// .map(response -> response.getResult().getOutput().getText())
			// .filter(text -> text != null && !text.isEmpty())
			// .filter(text -> !text.isEmpty())
			// .map(text -> ServerSentEvent.<ChatChunkResponse>builder()
			// .map(response -> ServerSentEvent.<ChatTypeResponse>builder()
			// 	.id("message")
			// 	.event("text-delta")
			// 	.data(this.map(response))
			// 	.build()
			// );
			.flatMap(response -> this.flatMap(response));
			// .distinctUntilChanged();
	}

}
