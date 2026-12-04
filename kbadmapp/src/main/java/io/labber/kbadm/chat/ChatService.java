
//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.ArrayList;
import java.util.List;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.content.Media;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;

import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.store.StoreDriverBuilder;
import jakarta.annotation.PostConstruct;
import reactor.core.publisher.Flux;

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

	protected ChatClient chatClient = null;
	protected VectorStore vectorStore = null;

	protected QuestionAnswerAdvisor vectorStoreAdvisor = null;
	protected MessageChatMemoryAdvisor chatMemoryAdvisor = null;

	@Autowired
	protected StoreDriverBuilder storeDriverBuilder;

	@Autowired
	protected ConfigLoader configLoader = null;

	// protected String kb = "kbzero";
	// protected String kb = "intervaldata";

	@Value("${kbadm.chat.kb:intervaldata}")
	protected String kb;

	/**
	 * 
	 * @return
	 * @throws Exception
	 */
	@PostConstruct
	public void init() throws Exception {
		// 
	}

	/**
	 * 
	 * @return
	 */
	public ChatClient chatClient() {

		if( this.chatClient != null ) {
			return this.chatClient;
		}

		try {

			Config config = null;

			config = configLoader.loadConfig();

			ChatClient chatClient = storeDriverBuilder.getDriver(
				kb, 
				config
			).chatClient();

			this.chatClient = chatClient;

			return chatClient;

		} catch( Exception e ) {
			// 
		} finally {
			// 
		}

		return null;
	}

	/**
	 * 
	 * @return
	 */
	public VectorStore vectorStore() {

		if( this.vectorStore != null ) {
			return this.vectorStore;
		}

		Config config = null;

		try {

			config = configLoader.loadConfig();

			VectorStore vectorStore = storeDriverBuilder.getDriver(
				kb, 
				config
			).vectorStore();

			this.vectorStore = vectorStore;

			return vectorStore;

		} catch( Exception e ) {
			// 
		} finally {
			// 
		}

		return null;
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
	 * Streaming state machine state for a single chat request. The chat
	 * service is a singleton, so the flags must not be held as instance
	 * state where they would be shared across concurrent requests.
	 * 
	 * @author john
	 *
	 */
	protected static class StreamState {

		protected boolean started = false;
		protected boolean thinking = false;
		protected boolean texting = false;
		protected boolean finished = false;

		// The reasoning content already forwarded to the client. The
		// OpenAI backend reports the reasoning accumulated over the whole
		// stream on every chunk, so the value emitted per chunk must
		// subtract this prefix; the Ollama backend reports raw per-chunk
		// thinking, which is appended here instead.
		protected String reasoningAccum = "";

	}

	/**
	 * Extract the raw reasoning/thinking content of a streaming
	 * response. The Ollama models expose it under the "thinking"
	 * metadata key as per-chunk deltas, while the OpenAI compatible
	 * models (llama.cpp, Spring AI 2.0.1+) expose it under
	 * "reasoningContent" as the reasoning accumulated over the stream
	 * so far. Use reasoningDelta to turn the raw value into the
	 * fragment to emit for the current chunk.
	 * 
	 * @param response
	 * @return the reasoning content, null if the chunk has none
	 */
	public String reasoning(ChatResponse response) {
		Object thinking = response.getResult().getMetadata().get("thinking");
		if( thinking == null ) {
			thinking = response.getResult().getOutput().getMetadata().get("thinking");
		}
		if( thinking == null ) {
			thinking = response.getResult().getMetadata().get("reasoningContent");
		}
		if( thinking == null ) {
			thinking = response.getResult().getOutput().getMetadata().get("reasoningContent");
		}
		if( thinking == null ) {
			return null;
		}
		String value = thinking.toString();
		return value.isEmpty() ? null : value;
	}

	/**
	 * Turn a raw reasoning value into the new fragment to emit for the
	 * current chunk. An accumulated value (OpenAI backend) yields only
	 * the tail beyond what was already sent; a value that does not
	 * extend what was sent (Ollama raw deltas) is emitted as is.
	 * 
	 * @param raw
	 * @param state
	 * @return the new reasoning fragment, null if nothing new
	 */
	public String reasoningDelta(String raw, StreamState state) {
		if( raw == null || raw.isEmpty() ) {
			return null;
		}
		if( raw.startsWith(state.reasoningAccum) ) {
			String delta = raw.substring(state.reasoningAccum.length());
			state.reasoningAccum = raw;
			return delta.isEmpty() ? null : delta;
		}
		state.reasoningAccum = state.reasoningAccum + raw;
		return raw;
	}

	/**
	 * Build the terminal text-end and finish events, emitted exactly
	 * once per request. Backends that report a done flag (Ollama) fire
	 * these from the done chunk, all other backends (llama.cpp) from
	 * the stream completion.
	 * 
	 * @param state
	 * @return the terminal events, empty if already emitted
	 */
	public List<ServerSentEvent<ChatTypeResponse>> finishEvents(StreamState state) {
		if( state.finished == true ) {
			return List.of();
		}
		state.finished = true;
		return List.of(
			ServerSentEvent.<ChatTypeResponse>builder()
				.id("message")
				.event("text-end")
				.data(
					new ChatTypeResponse(
						"message", 
						"text-1", 
						"text-end", 
						null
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
						null
					)
				)
				.build()
		);
	}

	/**
	 * 
	 * @param response
	 * @param state
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> flatMap(
		ChatResponse response, 
		StreamState state
	) {

		if( state.started == false ) {
			state.started = true;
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

		String reasoning = this.reasoningDelta(this.reasoning(response), state);

		if( reasoning != null ) {

			if( state.thinking == false ) {
				state.thinking = true;
				return Flux.just(
					ServerSentEvent.<ChatTypeResponse>builder()
						.id("message")
						.event("reasoning-start")
						.data(
							new ChatTypeResponse(
								"message", 
								"reasoning-1", 
								"reasoning-start", 
								reasoning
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
								reasoning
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
								reasoning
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
				return Flux.fromIterable(
					this.finishEvents(state)
				);
			}
		}

		String text = response.getResult().getOutput().getText();

		if( text == null || text.isEmpty() ) {
			// role and finish-reason chunks without content; ignore them
			// so they do not open a text section with an empty delta
			return Flux.empty();
		}

		if( state.texting == false ) {
			boolean wasThinking = state.thinking;
			state.thinking = false;
			state.texting = true;

			ServerSentEvent<ChatTypeResponse> textStart =
				ServerSentEvent.<ChatTypeResponse>builder()
					.id("message")
					.event("text-start")
					.data(
						new ChatTypeResponse(
							"message", 
							"text-1", 
							"text-start", 
							text
						)
					)
					.build();

			ServerSentEvent<ChatTypeResponse> textDelta =
				ServerSentEvent.<ChatTypeResponse>builder()
					.id("message")
					.event("text-delta")
					.data(
						new ChatTypeResponse(
							"message", 
							"text-1", 
							"text-delta", 
							text
						)
					)
					.build();

			if( wasThinking == true ) {
				// close the reasoning section before opening the text section
				return Flux.just(
					ServerSentEvent.<ChatTypeResponse>builder()
					.id("message")
					.event("reasoning-end")
					.data(
						new ChatTypeResponse(
							"message", 
							"reasoning-1", 
							"reasoning-end", 
							null
						)
					)
					.build(), 
					textStart, 
					textDelta
				);
			}

			return Flux.just(textStart, textDelta);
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
							text
						)
					)
					.build()
			);
		}

	}

	/**
	 * Turn the request attachments into model media: the decoded image
	 * payloads. Non-images and corrupt payloads are dropped; their file
	 * names still reach the model through the note the client adds to the
	 * prompt text.
	 * 
	 * @param attachments
	 * @return
	 */
	public static List<Media> toMedia(
		List<ChatAttachment> attachments
	) {
		List<Media> media = new ArrayList<Media>();
		if( attachments == null ) {
			return media;
		}
		for( ChatAttachment attachment : attachments ) {
			if( attachment == null || !attachment.isImage() ) {
				continue;
			}
			Media m = attachment.toMedia();
			if( m != null ) {
				media.add(m);
			}
		}
		return media;
	}

	/**
	 * 
	 * @param prompt
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt
	) {
		return this.chat(prompt, null);
	}

	/**
	 * Stream the answer to a prompt with optional image attachments. Text
	 * only prompts run the full pipeline (vector store RAG, memory, re2,
	 * suggestions); prompts with image attachments skip the advisors that
	 * would break the media message or force a RAG refusal on the image
	 * question, and the images go to the vision model as message media.
	 * 
	 * @param prompt
	 * @param attachments
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt, 
		List<ChatAttachment> attachments
	) {

		final List<Media> media = toMedia(attachments);

		// 
		// The chat service is a singleton, so create the streaming state
		// per request instead of as instance state, where concurrent
		// requests would corrupt each other's event sequences.
		// 
		return Flux.defer(
			() -> {
				StreamState state = new StreamState();

				ChatClient.ChatClientRequestSpec spec = this.chatClient().prompt();

				if( media.isEmpty() ) {
					spec = spec.advisors(
						this.vectorStoreAdvisor(), 
						this.chatMemoryAdvisor(), 
						new ReReadingAdvisor().withOrder(RE2_ADVISOR_ORDER), 
						new SuggestionGeneratingAdvisor2().withOrder(SUGG_ADVISOR_ORDER), 
						new SimpleLoggerAdvisor().withOrder(LOG_ADVISOR_ORDER)
					);
				} else {
					// The answer comes from the image, not the vector store,
					// so leave out the QuestionAnswerAdvisor (its empty
					// context otherwise forces the "context is empty"
					// refusal). The ReReading and suggestion advisors are
					// left out too: they rewrite the user text by rebuilding
					// the user message, which drops the media.
					spec = spec.advisors(
						this.chatMemoryAdvisor(), 
						new SimpleLoggerAdvisor().withOrder(LOG_ADVISOR_ORDER)
					);
				}

				return spec
					.advisors(
						a -> a.param(
							ChatMemory.CONVERSATION_ID, 
							"conversation1"
						)
					)
					.user(
						userMessage -> {
							userMessage.text(prompt);
							if( !media.isEmpty() ) {
								userMessage.media(
									media.toArray(new Media[media.size()])
								);
							}
						}
					)
					.stream()
					.chatResponse()
					.filter(response -> response.getResult() != null)
					.concatMap(response -> this.flatMap(response, state))
					// 
					// llama.cpp ends the stream with the SSE [DONE] sentinel
					// and the OpenAI client does not surface it as metadata,
					// so emit the terminal events on stream completion. The
					// done flag branch in flatMap covers Ollama, which does
					// report done; finishEvents emits at most once.
					// 
					.concatWith(
						Flux.defer(() -> Flux.fromIterable(this.finishEvents(state)))
					);
			}
		);
	}

}
