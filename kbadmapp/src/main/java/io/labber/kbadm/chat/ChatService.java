
//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.content.Media;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;

import org.springframework.util.StringUtils;

import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.KnowledgebaseConfig;
import io.labber.kbadm.config.TextsplitterConfig;
import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.synchronize.DocumentSynchronizer;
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

	// The RAG advisor retrieves more chunks than its default of 4;
	// the extra context noticeably improves answers from larger
	// knowledge bases.
	public static final int KB_SEARCH_TOP_K = 8;

	// The RAG advisor joins each matched chunk with one chunk on
	// each side, so a table split across chunks reaches the model
	// whole; the context holds at most this many chunks. Both can
	// be overridden per knowledge base (neighborExpansion,
	// neighborBudget); see NeighborRagAdvisor.
	public static final int KB_NEIGHBOR_RADIUS_DEFAULT = 1;
	public static final int KB_NEIGHBOR_BUDGET_DEFAULT = KB_SEARCH_TOP_K * 3;

	// Some embedding models were trained to expect a retrieval
	// instruction prefixed to queries; searching without it ranks
	// worse for those models. Map from the configured embedding
	// model name to the prefix it expects.
	private static final Map<String, String> QUERY_PREFIXES = Map.of(
		"mxbai-embed-large",
		"Represent this sentence for searching relevant passages: "
	);

	protected ChatClient chatClient = null;
	protected VectorStore vectorStore = null;

	protected NeighborRagAdvisor vectorStoreAdvisor = null;
	protected MessageChatMemoryAdvisor chatMemoryAdvisor = null;
	protected JdbcChatMemoryRepository chatMemoryRepository = null;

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
	public NeighborRagAdvisor vectorStoreAdvisor() {

		if( this.vectorStoreAdvisor != null ) {
			return this.vectorStoreAdvisor;
		}

		VectorStore vectorStore = this.vectorStore();

		NeighborRagAdvisor vectorStoreAdvisor = new NeighborRagAdvisor(
			new UnwrappingVectorStore(
				vectorStore, this.queryPrefixFor(this.kb)
			),
			vectorStore,
			KB_SEARCH_TOP_K,
			this.neighborRadiusFor(this.kb),
			this.neighborBudgetFor(this.kb)
		).withOrder(KB_ADVISOR_ORDER);

		this.vectorStoreAdvisor = vectorStoreAdvisor;

		return vectorStoreAdvisor;
	}

	/**
	 * The JDBC-backed chat memory repository over the chat
	 * knowledge base's datasource, so conversations persist across
	 * requests and restarts and a chat resumed by its UUID rebuilds
	 * its context from the database. Null on backends without a
	 * JDBC datasource.
	 *
	 * @return
	 */
	public JdbcChatMemoryRepository chatMemoryRepository(
		
	) {

		if( this.chatMemoryRepository != null ) {
			return this.chatMemoryRepository;
		}

		try {

			Config config = configLoader.loadConfig();

			JdbcTemplate jdbcTemplate = storeDriverBuilder.getDriver(
				kb, 
				config
			).jdbcTemplate();

			if( jdbcTemplate != null ) {
				this.chatMemoryRepository = new JdbcChatMemoryRepository(
					jdbcTemplate
				);
			}

			return this.chatMemoryRepository;

		} catch( Exception e ) {
			// 
		}

		return null;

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

		// The SQL backends persist the conversation history in the
		// chat_message table; backends without a JDBC datasource
		// keep the in-memory store.
		// 
		// ChatMemoryRepository chatMemoryRepository = new InMemoryChatMemoryRepository();
		org.springframework.ai.chat.memory.ChatMemoryRepository chatMemoryRepository = this.chatMemoryRepository();
		if( chatMemoryRepository == null ) {
			chatMemoryRepository = new ChatMemoryRepository();
		}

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

		// The full assistant reasoning and answer accumulated over the
		// stream, for the stored chat history record: a cumulative
		// backend replaces the reasoning, a delta backend appends.
		protected StringBuilder reasoningAll = new StringBuilder();
		protected StringBuilder textAll = new StringBuilder();

		// The document chunks the retrieval matched for this request,
		// recorded by the RecordingVectorStore as the RAG advisor
		// searches; emitted to the client as the sources event and
		// stored alongside the answer. Synchronized because the
		// advisor's search may run on another thread than the one
		// reading the list when the stream ends.
		protected List<ChatSource> sources = java.util.Collections.synchronizedList(new ArrayList<ChatSource>());

	}

	/**
	 * Accumulate one streaming response into the state's full
	 * reasoning and answer record: the reasoning follows the same
	 * cumulative-or-delta rule as the emitted fragments, and the
	 * answer text accumulates the per-chunk deltas.
	 *
	 * @param response
	 * @param state
	 */
	public void accumulate(
		ChatResponse response, 
		StreamState state
	) {

		if( (response == null) || (response.getResult() == null) ) {
			return;
		}

		String reasoning = this.reasoning(response);

		if( reasoning != null ) {
			String current = state.reasoningAll.toString();
			if( reasoning.startsWith(current) ) {
				// A cumulative backend: the value covers the whole
				// reasoning so far; replace instead of appending.
				state.reasoningAll = new StringBuilder(reasoning);
			} else {
				state.reasoningAll.append(reasoning);
			}
		}

		String text = response.getResult().getOutput().getText();

		if( (text != null) && (!text.isEmpty()) ) {
			state.textAll.append(text);
		}

	}

	/**
	 * Resolve the conversation id of a chat request: a client-supplied
	 * UUID resumes that chat, anything else starts a new chat with a
	 * freshly generated UUID, the same way documents get one.
	 *
	 * @param chatId the client-supplied chat id, possibly null
	 * @return the conversation id to use
	 */
	protected String resolveChatId(
		String chatId
	) {

		if( StringUtils.hasText(chatId) ) {
			try {
				UUID.fromString(chatId);
				return chatId;
			} catch( IllegalArgumentException e ) {
				// Not a UUID; start a new chat instead.
			}
		}

		return UUID.randomUUID().toString();

	}

	/**
	 * Store the finished exchange in the chat history: the user prompt
	 * and the assistant answer with its reasoning. Failures are logged
	 * and never break the chat.
	 *
	 * @param conversationId the chat UUID
	 * @param prompt the user prompt
	 * @param state the accumulated stream state
	 * @param kb the knowledge base whose chat memory stores the record
	 */
	protected void saveChatHistory(
		String conversationId, 
		String prompt, 
		StreamState state, 
		String kb
	) {

		JdbcChatMemoryRepository repository = this.chatMemoryRepositoryFor(kb);

		if( repository == null ) {
			return;
		}

		try {

			repository.append(
				conversationId, 
				"user", 
				prompt, 
				null
			);

			String assistantId = repository.append(
				conversationId, 
				"assistant", 
				state.textAll.toString(), 
				(state.reasoningAll.length() > 0) ? state.reasoningAll.toString() : null
			);

			// The chunks the answer was grounded in become citations
			// of the assistant message, so the chat apps can show
			// which documents - and which parts of them - it drew on.
			if( assistantId != null && !state.sources.isEmpty() ) {
				repository.saveSources(
					conversationId, 
					assistantId, 
					state.sources
				);
			}

		} catch( Exception e ) {
			System.out.println(" Failed to save chat history: " + e.getMessage());
		}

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
		List<ServerSentEvent<ChatTypeResponse>> events = new ArrayList<ServerSentEvent<ChatTypeResponse>>();
		// The retrieval's matches go to the client before the stream
		// ends, so the chat apps can show which documents - and which
		// parts of them - the answer drew on. The event carries the
		// citations as a JSON array in the response's content.
		if( !state.sources.isEmpty() ) {
			events.add(
				ServerSentEvent.<ChatTypeResponse>builder()
					.id("message")
					.event("sources")
					.data(
						new ChatTypeResponse(
							"message", 
							"sources-1", 
							"sources", 
							sourcesJson(state.sources)
						)
					)
					.build()
			);
		}
		events.add(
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
				.build()
		);
		events.add(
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
		return events;
	}

	/**
	 * Serialize the retrieved chunks for the sources event: a JSON
	 * array of the citations. A serialization failure yields an
	 * empty array - the citations are a breadcrumb and never worth
	 * breaking the stream over.
	 *
	 * @param sources the retrieved chunks
	 * @return the JSON array as a string
	 */
	protected String sourcesJson(
		List<ChatSource> sources
	) {
		try {
			return SOURCES_MAPPER.writeValueAsString(sources);
		} catch( Exception e ) {
			return "[]";
		}
	}

	// The sources event's payload mapper; a plain instance, as the
	// citations are simple records and the stream must not depend on
	// the application context's mapper being configured.
	protected static final com.fasterxml.jackson.databind.ObjectMapper SOURCES_MAPPER =
		new com.fasterxml.jackson.databind.ObjectMapper();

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
	 * The transcription prompt for saving an image attachment into
	 * the knowledge base: ask the vision model for the faithful text
	 * of the scan, not an answer about it.
	 */
	public static final String TRANSCRIBE_PROMPT = "Transcribe all text in this image exactly as written, preserving the reading order and structure. If the image contains no text, describe it briefly.";

	/**
	 * The tag stamped onto every document saved through the scan
	 * path, marking it as transcribed from an image rather than
	 * extracted from a text file.
	 */
	public static final String SCAN_TAG = "scanned";

	/**
	 * 
	 * @param prompt
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt
	) {
		return this.chat(prompt, null, false);
	}

	/**
	 * Stream the answer to a prompt with optional image attachments,
	 * saving the image attachments into the knowledge base when the
	 * request asks for it (saveToKb). Each saved scan becomes a
	 * faithful full-text transcription of the image, run through the
	 * vision model as its own call and synchronized through the full
	 * document lifecycle.
	 * 
	 * @param prompt
	 * @param attachments
	 * @param saveToKb
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt, 
		List<ChatAttachment> attachments, 
		boolean saveToKb
	) {
		return this.chat(prompt, attachments, saveToKb, null);
	}

	/**
	 * Stream the answer to a prompt in a chat identified by its
	 * conversation id, saving the image attachments into the
	 * knowledge base when the request asks for it (saveToKb).
	 * 
	 * @param prompt
	 * @param attachments
	 * @param saveToKb
	 * @param chatId the chat UUID to continue, null to start a new chat
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt, 
		List<ChatAttachment> attachments, 
		boolean saveToKb, 
		String chatId
	) {
		return this.chat(prompt, attachments, saveToKb, chatId, null);
	}

	/**
	 * Stream the answer to a prompt in a chat identified by its
	 * conversation id, answering from the given knowledge base. A
	 * null or empty kb falls back to the configured default
	 * (kbadm.chat.kb). Saves the image attachments into the
	 * knowledge base when the request asks for it (saveToKb).
	 * 
	 * @param prompt
	 * @param attachments
	 * @param saveToKb
	 * @param chatId the chat UUID to continue, null to start a new chat
	 * @param kb the knowledge base to answer from, null for the default
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt, 
		List<ChatAttachment> attachments, 
		boolean saveToKb, 
		String chatId, 
		String kb
	) {

		if( saveToKb ) {
			this.saveAttachments(attachments, kb);
		}

		return this.chat(prompt, attachments, chatId, kb);

	}

	/**
	 * Save the image attachments into the knowledge base as
	 * documents: each image is transcribed by the vision model in
	 * its own call and the transcription is synchronized through the
	 * full document lifecycle (split, embed with the lifecycle chunk
	 * metadata, validate, register). Failures are logged and never
	 * break the chat answer.
	 * 
	 * @param attachments
	 * @param kb the knowledge base to save into, null for the default
	 */
	protected void saveAttachments(
		List<ChatAttachment> attachments, 
		String kb
	) {

		if( (attachments == null) || (attachments.isEmpty()) ) {
			return;
		}

		for( ChatAttachment attachment : attachments ) {

			if( (attachment == null) || (!attachment.isImage()) ) {
				continue;
			}

			try {

				Media media = attachment.toMedia();
				if( media == null ) {
					continue;
				}

				String document = this.scanDocumentName(attachment);
				String text = this.transcribe(media);

				if( !StringUtils.hasText(text) ) {
					System.out.println(" Scan " + document + " has no transcription, skip save");
					continue;
				}

				this.getSynchronizer(kb).synchronizeText(document, text);

			} catch( Exception e ) {
				System.out.println(" Failed to save scan attachment: " + e.getMessage());
			}

		}

	}

	/**
	 * The document name for a saved scan: the client-supplied
	 * attachment name when present, else a timestamped scan name.
	 * 
	 * @param attachment
	 * @return
	 */
	protected String scanDocumentName(
		ChatAttachment attachment
	) {

		if( StringUtils.hasText(attachment.getName()) ) {
			return attachment.getName();
		}

		return "scan-" + System.currentTimeMillis() + ".txt";

	}

	/**
	 * Run a dedicated vision model call that transcribes the image
	 * text faithfully; the transcription is what gets saved into the
	 * knowledge base, not the answer to the user's question.
	 * 
	 * @param media the image to transcribe
	 * @return the transcription, null when the model call fails
	 */
	protected String transcribe(
		Media media
	) {

		return this.transcribe(this.chatClient(), media);

	}

	/**
	 * Run a dedicated vision model call on the given client that
	 * transcribes the image text faithfully; the transcription is
	 * what gets saved into the knowledge base, not the answer to a
	 * question.
	 *
	 * @param client the chat client whose model reads the image
	 * @param media the image to transcribe
	 * @return the transcription, null when the model call fails
	 */
	protected String transcribe(
		ChatClient client,
		Media media
	) {

		if( client == null ) {
			return null;
		}

		try {

			return client.prompt()
				.user(
					userMessage -> {
						userMessage.text(TRANSCRIBE_PROMPT);
						userMessage.media(media);
					}
				)
				.call()
				.content();

		} catch( Exception e ) {
			System.out.println(" Failed to transcribe attachment: " + e.getMessage());
			return null;
		}

	}

	/**
	 * Scan one image into a knowledge base: the knowledge base's
	 * vision model transcribes the image in a dedicated call, and
	 * the transcription is synchronized through the full document
	 * lifecycle (split, embed, validate, register). This is the
	 * scan endpoint's core for a single image; the model reads the
	 * image, it does not answer a question about it.
	 *
	 * @param kb the knowledge base to save into, null for the default
	 * @param name the document name, which doubles as the source
	 * @param data the image bytes
	 * @param mimeType the image's mime type
	 * @return the result map: name, id, status, reason, pages,
	 * chunks and the transcription's character count
	 * @throws Exception
	 */
	public Map<String, Object> scan(
		String kb,
		String name,
		byte[] data,
		String mimeType
	) throws Exception {

		return this.scanPages(
			kb,
			name,
			List.of(data),
			mimeType
		);

	}

	/**
	 * Scan a set of page images into one knowledge-base document:
	 * the vision model transcribes each image in its own call, the
	 * transcriptions are stitched into a single text separated by
	 * page markers, and the result is saved once through the full
	 * document lifecycle. Tables and figures that span pages stay
	 * in one document, so retrieval can tie a page's values to
	 * another's; one page failing transcription fails the whole
	 * scan rather than saving a silently incomplete document.
	 *
	 * @param kb the knowledge base to save into, null for the default
	 * @param name the document name, which doubles as the source
	 * @param pages the page images in page order
	 * @param mimeType the images' mime type
	 * @return the result map: name, id, status, reason, pages,
	 * chunks and the stitched transcription's character count
	 * @throws Exception
	 */
	public Map<String, Object> scanPages(
		String kb,
		String name,
		List<byte[]> pages,
		String mimeType
	) throws Exception {

		final String targetKb = this.resolveKb(kb);

		if( (pages == null) || pages.isEmpty() ) {
			throw new IllegalArgumentException("No page images given.");
		}

		final long started = System.currentTimeMillis();
		System.out.println(
			" Scan start: " + targetKb + " / " + name
				+ " (" + pages.size() + " pages)"
		);

		ChatClient client = this.chatClientFor(targetKb);
		org.springframework.util.MimeType type =
			org.springframework.util.MimeTypeUtils.parseMimeType(
				StringUtils.hasText(mimeType) ? mimeType : "image/png"
			);

		StringBuilder text = new StringBuilder();

		for( int i = 0; i < pages.size(); i++ ) {

			byte[] data = pages.get(i);

			if( (data == null) || (data.length == 0) ) {
				throw new IllegalArgumentException(
					"Page " + (i + 1) + " of " + pages.size()
						+ " carries no image data."
				);
			}

			Media media = Media.builder()
				.mimeType(type)
				.data(data)
				.name(name + " p" + (i + 1))
				.build();

			final long pageStarted = System.currentTimeMillis();
			String pageText = this.transcribe(client, media);

			System.out.println(
				" Scan transcribed page " + (i + 1) + "/" + pages.size()
					+ " of " + name + " in "
					+ ((System.currentTimeMillis() - pageStarted) / 1000)
					+ "s"
			);

			if( !StringUtils.hasText(pageText) ) {
				throw new IllegalStateException(
					"The vision model returned no transcription for page "
						+ (i + 1) + " of " + pages.size() + " of " + name
				);
			}

			// The marker ties a chunk's text to its page even when
			// a chunk straddles a page boundary.
			if( text.length() > 0 ) {
				text.append("\n\n");
			}
			text.append("[page ").append(i + 1)
				.append(" of ").append(pages.size()).append("]\n\n")
				.append(pageText);

		}

		String stitched = text.toString();

		io.labber.kbadm.model.Document document = this.getSynchronizer(targetKb)
			.synchronizeText(name, stitched);

		// Stamp the scan tag so scanned documents show up in the
		// document listing and the desktop's tag folders; the tags
		// the document already carries (a re-scan of a previously
		// tagged document) are kept.
		IDriver driver = this.driverFor(targetKb);
		List<String> tags = new ArrayList<String>(driver.getTags(document));
		if( !tags.contains(SCAN_TAG) ) {
			tags.add(SCAN_TAG);
			document.setTags(tags);
			driver.updateDocument(document);
			driver.saveTags(document, tags);
		}

		System.out.println(
			" Scan saved " + name + ": " + document.getStatus()
				+ ", " + pages.size() + " pages, " + document.getChunks()
				+ " chunks in "
				+ ((System.currentTimeMillis() - started) / 1000) + "s"
		);

		Map<String, Object> result = new LinkedHashMap<String, Object>();
		result.put("action", "scanned");
		result.put("name", document.getName());
		result.put("id", document.getId());
		result.put("status", document.getStatus());
		result.put("reason", document.getReason());
		result.put("pages", pages.size());
		result.put("chunks", document.getChunks());
		result.put("characters", stitched.length());

		return result;

	}

	/**
	 * Build a DocumentSynchronizer for a knowledge base with
	 * the knowledge base's textsplitter configuration, the same way
	 * the document load path builds it.
	 * 
	 * @param kb the knowledge base to build for, null for the default
	 * @return
	 * @throws Exception
	 */
	protected DocumentSynchronizer getSynchronizer(
		String kb
	) throws Exception {

		final String targetKb = this.resolveKb(kb);

		Config config = configLoader.loadConfig();

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(targetKb);
		TextsplitterConfig textsplitter = config.getTextsplitterConfig(
			targetKb, 
			knowledgebase
		);
		if( textsplitter == null ) {
			textsplitter = new TextsplitterConfig();
		}

		IDriver driver = storeDriverBuilder.getDriver(
			targetKb, 
			config
		);

		return DocumentSynchronizer.forKnowledgebase(
			driver.getStore(), 
			driver, 
			knowledgebase, 
			config.getEndpointConfig(targetKb, knowledgebase), 
			textsplitter
		);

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
		return this.chat(prompt, attachments, null);
	}

	/**
	 * Stream the answer to a prompt in a chat identified by its
	 * conversation id, with optional image attachments. A null or
	 * invalid chatId starts a new chat with a freshly generated
	 * UUID, which the first event reports to the client so the chat
	 * window can keep it and resume the chat later. The chat memory
	 * advisor builds the prompt context from the conversation's
	 * stored history, and the finished exchange, reasoning included,
	 * is stored in the chat history when the stream ends.
	 * 
	 * @param prompt
	 * @param attachments
	 * @param chatId the chat UUID to continue, null to start a new chat
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt, 
		List<ChatAttachment> attachments, 
		String chatId
	) {
		return this.chat(prompt, attachments, chatId, null);
	}

	/**
	 * Stream the answer to a prompt in a chat identified by its
	 * conversation id, answering from the given knowledge base, with
	 * optional image attachments. A null or invalid chatId starts a
	 * new chat with a freshly generated UUID, which the first event
	 * reports to the client so the chat window can keep it and resume
	 * the chat later. The chat memory advisor builds the prompt
	 * context from the conversation's stored history, and the
	 * finished exchange, reasoning included, is stored in the chat
	 * history when the stream ends.
	 * 
	 * @param prompt
	 * @param attachments
	 * @param chatId the chat UUID to continue, null to start a new chat
	 * @param kb the knowledge base to answer from, null for the default
	 * @return
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		String prompt, 
		List<ChatAttachment> attachments, 
		String chatId, 
		String kb
	) {

		// A client-supplied UUID resumes that chat; anything else
		// starts a new one.
		final String conversation = this.resolveChatId(chatId);

		// A client-supplied kb answers from that knowledge base;
		// anything else falls back to the configured default.
		final String targetKb = this.resolveKb(kb);

		final List<Media> media = toMedia(attachments);

		// 
		// The chat service is a singleton, so create the streaming state
		// per request instead of as instance state, where concurrent
		// requests would corrupt each other's event sequences.
		// 
		return Flux.defer(
			() -> {
				StreamState state = new StreamState();

				// Tell the client which chat this stream belongs to,
				// so a new chat window can keep the id and resume it.
				ServerSentEvent<ChatTypeResponse> chatIdEvent =
					ServerSentEvent.<ChatTypeResponse>builder()
					.id("chat")
					.event("chat-id")
					.data(
						new ChatTypeResponse(
							"chat", 
							"chat-1", 
							"chat-id", 
							conversation
						)
					)
					.build();

				ChatClient.ChatClientRequestSpec spec = this.chatClientFor(targetKb).prompt();

				if( media.isEmpty() ) {
					spec = spec.advisors(
						this.vectorStoreAdvisorFor(targetKb, state.sources), 
						this.chatMemoryAdvisorFor(targetKb), 
						new ReReadingAdvisor().withOrder(RE2_ADVISOR_ORDER), 
						new SuggestionGeneratingAdvisor2().withOrder(SUGG_ADVISOR_ORDER), 
						new SimpleLoggerAdvisor().withOrder(LOG_ADVISOR_ORDER)
					);
				} else {
					// The answer comes from the image, not the vector store,
					// so leave out the RAG advisor (its empty
					// context otherwise forces the "context is empty"
					// refusal). The ReReading and suggestion advisors are
					// left out too: they rewrite the user text by rebuilding
					// the user message, which drops the media.
					spec = spec.advisors(
						this.chatMemoryAdvisorFor(targetKb), 
						new SimpleLoggerAdvisor().withOrder(LOG_ADVISOR_ORDER)
					);
				}

				Flux<ServerSentEvent<ChatTypeResponse>> stream = spec
					.advisors(
						a -> a.param(
							ChatMemory.CONVERSATION_ID, 
							conversation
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
					// Record the full reasoning and answer for the
					// stored chat history as the chunks arrive.
					.doOnNext(response -> this.accumulate(response, state))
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
					)
					// Store the finished exchange, whatever ended the
					// stream: completion, error, or client disconnect.
					.doFinally(
						signal -> this.saveChatHistory(conversation, prompt, state, targetKb)
					);

				return Flux.just(chatIdEvent).concatWith(stream);
			}
		);
	}

	/**
	 * The stored conversations of a knowledge base, most recent
	 * first, for the session switcher in the chat apps. A backend
	 * without a JDBC datasource has no stored conversations.
	 *
	 * @param kb the knowledge base name, possibly null
	 * @return
	 */
	public List<ChatConversationSummary> conversationsFor(
		String kb
	) {
		JdbcChatMemoryRepository repository = this.chatMemoryRepositoryFor(
			this.resolveKb(kb)
		);
		if( repository == null ) {
			return List.of();
		}
		return repository.conversationSummaries();
	}

	/**
	 * The stored messages of one conversation, in write order, for
	 * restoring a conversation in the chat apps. An invalid
	 * conversation id and a backend without a JDBC datasource both
	 * yield an empty list.
	 *
	 * @param kb the knowledge base name, possibly null
	 * @param conversationId the chat UUID
	 * @return
	 */
	public List<ChatHistoryMessage> messagesFor(
		String kb,
		String conversationId
	) {
		try {
			UUID.fromString(conversationId);
		} catch( IllegalArgumentException e ) {
			return List.of();
		}
		JdbcChatMemoryRepository repository = this.chatMemoryRepositoryFor(
			this.resolveKb(kb)
		);
		if( repository == null ) {
			return List.of();
		}
		return repository.history(conversationId);
	}

	// The derive prompts: both contract the reply's first line as
	// "TITLE: <short title>" followed by the derived content, so a
	// single model call yields the draft's title and text.
	private static final String DERIVE_TITLE_CONTRACT =
		"Begin your reply with a single line starting with 'TITLE: '"
		+ " giving a short descriptive document title (at most 80"
		+ " characters), then a blank line, then the content as"
		+ " markdown.";

	private static final String SUMMARIZE_PROMPT =
		"You distill a conversation between a user and an AI"
		+ " assistant into a summary for a knowledge base. Write a"
		+ " concise, faithful recap of what was discussed: the"
		+ " questions asked, what was concluded, and any decisions"
		+ " or insights that came out of it. Never invent facts the"
		+ " conversation does not contain.\n\n"
		+ DERIVE_TITLE_CONTRACT;

	private static final String NOTE_PROMPT =
		"You turn a conversation between a user and an AI assistant"
		+ " into working notes for a knowledge base. Restructure the"
		+ " conversation into notes: the key points, any decisions,"
		+ " action items, and open questions. Stay faithful to the"
		+ " conversation - never invent facts it does not contain.\n\n"
		+ DERIVE_TITLE_CONTRACT;

	private static final Pattern DERIVE_TITLE = Pattern.compile(
		"(?im)^TITLE:\\s*(.+)$"
	);

	/**
	 * Derive content from a stored conversation: a summary kind
	 * condenses it into a recap, a note kind restructures it into
	 * working notes. Nothing is stored - the derived title and text
	 * are handed back as a draft the editing UI lets the user review
	 * and, when they save it, store into the knowledge base as
	 * derived content.
	 *
	 * @param kb the knowledge base the conversation belongs to
	 * @param conversationId the chat UUID
	 * @param kind "summary" or "note"
	 * @return the draft: its title, text, kind, kb and conversation
	 * @throws IllegalArgumentException for an empty conversation or
	 * unknown kind
	 * @throws IllegalStateException when the kb has no chat client
	 */
	public Map<String, Object> derive(
		String kb,
		String conversationId,
		String kind
	) {
		boolean note = "note".equalsIgnoreCase(kind);
		if( !note && !"summary".equalsIgnoreCase(kind) ) {
			throw new IllegalArgumentException(
				"Unknown derive kind: " + kind
			);
		}

		List<ChatHistoryMessage> messages = this.messagesFor(
			kb, 
			conversationId
		);
		if( messages.isEmpty() ) {
			throw new IllegalArgumentException(
				"Conversation " + conversationId + " has no stored messages."
			);
		}

		String targetKb = this.resolveKb(kb);
		ChatClient chatClient = this.chatClientFor(targetKb);
		if( chatClient == null ) {
			throw new IllegalStateException(
				"Knowledge base " + targetKb + " has no chat client."
			);
		}

		// The transcript the model works from: the stored exchange
		// in write order, the reasoning left out - the notes derive
		// from what was said, not how.
		StringBuilder transcript = new StringBuilder();
		for( ChatHistoryMessage message : messages ) {
			String content = message.content();
			if( !StringUtils.hasText(content) ) {
				continue;
			}
			if( transcript.length() > 0 ) {
				transcript.append("\n\n");
			}
			transcript.append(
				"assistant".equals(message.role()) ? "Assistant: " : "User: "
			).append(content.trim());
		}

		String reply = chatClient.prompt()
			.user(
				(note ? NOTE_PROMPT : SUMMARIZE_PROMPT)
					+ "\n\nConversation:\n\n"
					+ transcript
			)
			.call()
			.content();

		if( !StringUtils.hasText(reply) ) {
			throw new IllegalStateException(
				"The model returned an empty derivation."
			);
		}

		// Split the reply's "TITLE:" contract line from the content;
		// a reply that ignored the contract keeps its first line as
		// the fallback title.
		String title = null;
		String text = reply.trim();
		Matcher matcher = DERIVE_TITLE.matcher(text);
		if( matcher.find() ) {
			title = matcher.group(1).trim();
			text = text.substring(matcher.end()).trim();
		}
		if( !StringUtils.hasText(title) ) {
			title = (note ? "Note — " : "Summary — ")
				+ messages.get(0).content();
			if( title.length() > 80 ) {
				title = title.substring(0, 79) + "…";
			}
			title = title.replaceAll("\\s+", " ").trim();
		}

		Map<String, Object> draft = new LinkedHashMap<String, Object>();
		draft.put("title", title);
		draft.put("text", text);
		draft.put("kind", note ? "note" : "summary");
		draft.put("kb", targetKb);
		draft.put("conversationId", conversationId);
		return draft;

	}

	/**
	 * Resolve the knowledge base for a chat request: a
	 * client-supplied kb names the knowledge base to answer from,
	 * anything else falls back to the configured default
	 * (kbadm.chat.kb).
	 * 
	 * @param kb the client-supplied knowledge base name, possibly null
	 * @return the knowledge base name to use
	 */
	protected String resolveKb(
		String kb
	) {
		if( StringUtils.hasText(kb) ) {
			return kb;
		}
		return this.kb;
	}

	/**
	 * Build the driver for a knowledge base from the current
	 * configuration.
	 * 
	 * @param kb the knowledge base name
	 * @return
	 * @throws Exception
	 */
	protected IDriver driverFor(
		String kb
	) throws Exception {
		return storeDriverBuilder.getDriver(
			kb, 
			configLoader.loadConfig()
		);
	}

	/**
	 * The chat client of a knowledge base. The configured default
	 * keeps the cached instance; any other knowledge base is built
	 * per request.
	 * 
	 * @param kb the knowledge base name
	 * @return
	 */
	public ChatClient chatClientFor(
		String kb
	) {
		if( this.kb.equals(kb) ) {
			return this.chatClient();
		}
		try {
			return this.driverFor(kb).chatClient();
		} catch( Exception e ) {
			return null;
		}
	}

	/**
	 * The retrieval query prefix a knowledge base's embedding
	 * model expects, when it was trained to expect one. Returns
	 * null for models that need no prefix and when the config
	 * cannot be read; searching without the prefix still works,
	 * it only ranks worse for models that expect one.
	 * 
	 * @param kb the knowledge base name
	 * @return the query prefix, or null
	 */
	protected String queryPrefixFor(
		String kb
	) {
		try {
			KnowledgebaseConfig knowledgebase = configLoader
				.loadConfig().getKnowledgebaseConfig(kb);
			Object model = knowledgebase.getConfig().get("embeddingModel");
			return model == null ? null
				: QUERY_PREFIXES.get(model.toString());
		} catch( Exception e ) {
			return null;
		}
	}

	/**
	 * How many chunks around each matched chunk the RAG advisor
	 * injects as surrounding context. A knowledge base's config can
	 * override it with its "neighborExpansion" key; the default
	 * covers chunks whose answer spans a chunk boundary, and 0
	 * turns the expansion off.
	 *
	 * @param kb the knowledge base name
	 * @return the neighbor radius
	 */
	protected int neighborRadiusFor(
		String kb
	) {
		return intConfigFor(kb, "neighborExpansion", KB_NEIGHBOR_RADIUS_DEFAULT);
	}

	/**
	 * The largest total number of chunks (matches and neighbors
	 * together) the RAG context may hold. A knowledge base's config
	 * can override it with its "neighborBudget" key.
	 *
	 * @param kb the knowledge base name
	 * @return the chunk budget
	 */
	protected int neighborBudgetFor(
		String kb
	) {
		return intConfigFor(kb, "neighborBudget", KB_NEIGHBOR_BUDGET_DEFAULT);
	}

	/**
	 * An integer from a knowledge base's config block, or the
	 * fallback when the key is absent, not a number, or the config
	 * cannot be read.
	 *
	 * @param kb the knowledge base name
	 * @param key the config key
	 * @param fallback the value to use when the key does not apply
	 * @return
	 */
	protected int intConfigFor(
		String kb,
		String key,
		int fallback
	) {
		try {
			KnowledgebaseConfig knowledgebase = configLoader
				.loadConfig().getKnowledgebaseConfig(kb);
			Object value = knowledgebase.getConfig().get(key);
			return (value instanceof Number)
				? ((Number) value).intValue()
				: fallback;
		} catch( Exception e ) {
			return fallback;
		}
	}

	/**
	 * The RAG (vector store) advisor of a knowledge base. The
	 * configured default keeps the cached instance; any other
	 * knowledge base is built per request.
	 * 
	 * @param kb the knowledge base name
	 * @return
	 */
	public NeighborRagAdvisor vectorStoreAdvisorFor(
		String kb
	) {
		if( this.kb.equals(kb) ) {
			return this.vectorStoreAdvisor();
		}
		try {
			VectorStore vectorStore = this.driverFor(kb).vectorStore();
			if( vectorStore == null ) {
				return null;
			}
			return new NeighborRagAdvisor(
				new UnwrappingVectorStore(
					vectorStore, this.queryPrefixFor(kb)
				),
				vectorStore,
				KB_SEARCH_TOP_K,
				this.neighborRadiusFor(kb),
				this.neighborBudgetFor(kb)
			).withOrder(KB_ADVISOR_ORDER);
		} catch( Exception e ) {
			return null;
		}
	}

	/**
	 * The RAG (vector store) advisor of a knowledge base whose
	 * retrieval is recorded: every chunk the search matches is
	 * added to the sink, which the request stores as the answer's
	 * citations and emits as the sources event. Built per request -
	 * the sink is per request, so the cached advisor cannot serve
	 * it.
	 *
	 * @param kb the knowledge base name
	 * @param sink the list the retrieved chunks are recorded into
	 * @return
	 */
	public NeighborRagAdvisor vectorStoreAdvisorFor(
		String kb,
		List<ChatSource> sink
	) {
		try {
			VectorStore vectorStore = this.kb.equals(kb)
				? this.vectorStore()
				: this.driverFor(kb).vectorStore();
			if( vectorStore == null ) {
				return null;
			}
			return new NeighborRagAdvisor(
				new RecordingVectorStore(
					vectorStore,
					this.queryPrefixFor(kb),
					sink
				),
				vectorStore,
				KB_SEARCH_TOP_K,
				this.neighborRadiusFor(kb),
				this.neighborBudgetFor(kb)
			).withOrder(KB_ADVISOR_ORDER);
		} catch( Exception e ) {
			return null;
		}
	}

	/**
	 * The document chunks the conversation's answers were grounded
	 * in, oldest first, for showing a restored conversation's
	 * citations. An invalid conversation id and a backend without a
	 * JDBC datasource both yield an empty list.
	 *
	 * @param kb the knowledge base name, possibly null
	 * @param conversationId the chat UUID
	 * @return
	 */
	public List<ChatSource> sourcesFor(
		String kb,
		String conversationId
	) {
		try {
			UUID.fromString(conversationId);
		} catch( IllegalArgumentException e ) {
			return List.of();
		}
		JdbcChatMemoryRepository repository = this.chatMemoryRepositoryFor(
			this.resolveKb(kb)
		);
		if( repository == null ) {
			return List.of();
		}
		return repository.sourcesFor(conversationId);
	}

	/**
	 * The most recent conversations whose answers cited documents,
	 * newest first: the desktop turns each into a folder icon
	 * listing the cited documents. Every configured knowledge
	 * base is asked through its chat memory repository; knowledge
	 * bases sharing a datasource share their chat history table,
	 * so a conversation is only reported once, under the first
	 * knowledge base that surfaces it.
	 *
	 * @param limit how many conversations to return at most
	 * @return
	 */
	public List<ChatMatch> matches(
		int limit
	) {
		List<ChatMatch> all = new ArrayList<ChatMatch>();
		try {
			Config config = this.configLoader.loadConfig();
			for( KnowledgebaseConfig knowledgebase : config.getKnowledgebases() ) {
				String name = knowledgebase.getName();
				if( name == null ) {
					continue;
				}
				JdbcChatMemoryRepository repository = this.chatMemoryRepositoryFor(name);
				if( repository == null ) {
					continue;
				}
				all.addAll(repository.recentMatches(name, limit));
			}
		} catch( Exception e ) {
			// an unreadable config simply yields fewer folders
		}
		// The ISO timestamps sort lexicographically, which is
		// chronological order.
		all.sort((a, b) -> {
			String left = (a.lastTs() == null) ? "" : a.lastTs();
			String right = (b.lastTs() == null) ? "" : b.lastTs();
			return right.compareTo(left);
		});
		// Knowledge bases on one datasource share the chat history
		// table, so the same conversation surfaces once per such
		// knowledge base; keep the first (newest-sorted) sighting.
		List<ChatMatch> distinct = new ArrayList<ChatMatch>();
		java.util.Set<String> seen = new java.util.HashSet<String>();
		for( ChatMatch match : all ) {
			if( seen.add(match.conversationId()) ) {
				distinct.add(match);
			}
		}
		return (distinct.size() <= limit) ? distinct : distinct.subList(0, limit);
	}

	/**
	 * The chat memory repository of a knowledge base, over its
	 * datasource. The configured default keeps the cached instance;
	 * any other knowledge base is built per request.
	 * 
	 * @param kb the knowledge base name
	 * @return
	 */
	public JdbcChatMemoryRepository chatMemoryRepositoryFor(
		String kb
	) {
		if( this.kb.equals(kb) ) {
			return this.chatMemoryRepository();
		}
		try {
			JdbcTemplate jdbcTemplate = this.driverFor(kb).jdbcTemplate();
			if( jdbcTemplate != null ) {
				return new JdbcChatMemoryRepository(jdbcTemplate);
			}
			return null;
		} catch( Exception e ) {
			return null;
		}
	}

	/**
	 * The chat memory advisor of a knowledge base, backed by its
	 * chat memory repository. The configured default keeps the
	 * cached instance; any other knowledge base is built per
	 * request.
	 * 
	 * @param kb the knowledge base name
	 * @return
	 */
	public MessageChatMemoryAdvisor chatMemoryAdvisorFor(
		String kb
	) {
		if( this.kb.equals(kb) ) {
			return this.chatMemoryAdvisor();
		}

		org.springframework.ai.chat.memory.ChatMemoryRepository chatMemoryRepository = this.chatMemoryRepositoryFor(kb);
		if( chatMemoryRepository == null ) {
			chatMemoryRepository = new ChatMemoryRepository();
		}

		ChatMemory chatMemory = MessageWindowChatMemory.builder()
			.chatMemoryRepository(chatMemoryRepository)
			.maxMessages(20)
			.build();

		return MessageChatMemoryAdvisor.builder(
			chatMemory
		)
		.order(MEM_ADVISOR_ORDER)
		.build();
	}

}
