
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
import java.util.function.Consumer;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.content.Media;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import org.springframework.util.StringUtils;

import io.labber.kbadm.WireJson;
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.ChatSecurity;
import io.labber.kbadm.config.KnowledgebaseConfig;
import io.labber.kbadm.config.TextsplitterConfig;
import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.synchronize.DocumentSynchronizer;
import io.labber.kbadm.store.StoreDriverBuilder;
import jakarta.annotation.PostConstruct;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;


import io.labber.kbadm.data.DataActionResult;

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


	@Autowired
	protected StoreDriverBuilder storeDriverBuilder;

	@Autowired
	protected ConfigLoader configLoader = null;

	@Autowired
	protected ChatAccessService chatAccessService;

	@Autowired
	protected ChatDataActionTools chatDataActionTools;

	// protected String kb = "kbzero";

	@Value("${kbadm.chat.kb:kbzero}")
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

		try {
			return this.driverFor(this.kb).chatClient();
		} catch( Exception e ) {
			return null;
		}

	}

	/**
	 * 
	 * @return
	 */
	public VectorStore vectorStore() {
		throw new AccessDeniedException(
			"Raw vector-store access requires an authenticated chat context."
		);
	}

	/**
	 * 
	 * @return
	 */
	public NeighborRagAdvisor vectorStoreAdvisor() {
		throw new AccessDeniedException(
			"RAG retrieval requires an authenticated chat context."
		);
	}

	/**
	 * Legacy unscoped memory access is deliberately disabled. Secured chat
	 * always constructs a repository and advisor from a {@link ChatContext}.
	 */
	@Deprecated
	public JdbcChatMemoryRepository chatMemoryRepository() {
		throw new AccessDeniedException(
			"Chat memory requires an authenticated chat context."
		);
	}

	/** Legacy unscoped memory access is deliberately disabled. */
	@Deprecated
	public MessageChatMemoryAdvisor chatMemoryAdvisor() {
		throw new AccessDeniedException(
			"Chat memory requires an authenticated chat context."
		);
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
	 * Store the finished exchange through the repository bound to the
	 * authenticated principal, organization and knowledgebase. No 
	 * unscoped repository is consulted when the stream ends.
	 */
	protected void saveChatHistory(
		JdbcChatMemoryRepository repository,
		String conversationId, 
		String prompt, 
		StreamState state
	) {

		try {

			repository.append(
				conversationId, "user", prompt, null
			);

			String assistantId = repository.append(
				conversationId, 
				"assistant", 
				state.textAll.toString(), 
				(state.reasoningAll.length() > 0) ? state.reasoningAll.toString() : null
			);

			if( assistantId != null && !state.sources.isEmpty() ) {
				repository.saveSources(
					conversationId, assistantId, state.sources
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
	 * The only client-facing chat entry point. Authentication, organization,
	 * roles, knowledgebase assignments and action grants come from Spring
	 * Security; the JSON body can select an assigned knowledgebase but can
	 * never grant a scope.
	 *
	 * @param request the chat, import and confirmation request
	 * @param authentication the authenticated principal
	 * @return request-local chat and action events
	 */
	public Flux<ServerSentEvent<ChatTypeResponse>> chat(
		ChatRequest request,
		Authentication authentication
	) {

		if( request == null ) {
			throw new IllegalArgumentException("A chat request is required.");
		}

		ChatContext context = this.chatAccessService.requireChat(
			authentication, request.getKb()
		);
		if( request.getChatId() != null ) {
			// A supplied id is a resume request, never a request to create
			// a replacement conversation. The registry check is essential:
			// a UUID alone is not an authorization credential.
			context = this.chatAccessService.requireConversation(
				authentication, request.getKb(), request.getChatId()
			);
		}

		// Check every requested permission before reserving a conversation or
		// doing any import/model work. A denied request must not leave a new
		// owner-bound conversation behind.
		if( request.isSaveToKb() ||
			(request.getImports() != null && !request.getImports().isEmpty()) ) {
			this.chatAccessService.requireImport(context);
		}
		if( request.getConfirmPlanId() != null ) {
			// The plan's own action is the authority on which grant
			// matters; this pre-check only keeps a denied request from
			// reserving a conversation. The executor re-checks the
			// plan's exact action grant.
			this.chatAccessService.requireAnyWriteAction(context);
		}

		final String conversation;
		final JdbcChatMemoryRepository repository;
		if( request.getChatId() != null ) {
			conversation = request.getChatId().trim();
			repository = this.chatMemoryRepositoryFor(context);
			if( !repository.conversationOwned(conversation) ) {
				throw new AccessDeniedException(
					"The conversation is not accessible."
				);
			}
		} else {
			conversation = UUID.randomUUID().toString();
			repository = this.chatMemoryRepositoryFor(context);
			repository.reserveConversation(conversation);
		}

		return this.chatSecured(
			request, context, conversation, repository
		);

	}

	/**
	 * Build all mutable stream state for one request. The replaying sink
	 * also carries import/confirmation outcomes emitted before the model
	 * stream is subscribed; it is never stored on the singleton service.
	 */
	protected Flux<ServerSentEvent<ChatTypeResponse>> chatSecured(
		ChatRequest request,
		ChatContext context,
		String conversation,
		JdbcChatMemoryRepository repository
	) {

		Sinks.Many<ChatActionEvent> actionSink = Sinks.many().replay().all();
		Consumer<ChatActionEvent> events = event -> {
			if( event != null ) {
				actionSink.tryEmitNext(event);
			}
		};
		List<ToolCallback> callbacks = this.chatDataActionTools.callbacks(
			context, conversation, events
		);

		return Flux.defer(
			() -> {
				ServerSentEvent<ChatTypeResponse> chatIdEvent =
					this.chatIdEvent(conversation);
				Flux<ServerSentEvent<ChatTypeResponse>> actionStream =
					actionSink.asFlux().map(this::actionEvent);
				String failureEvent = "import-error";
				try {
					this.importDocuments(request, context, events);
					failureEvent = "scan-error";
					if( request.isSaveToKb() ) {
						this.saveAttachments(
							request.getAttachments(), context, events
						);
					}
					failureEvent = "data-confirm-error";
					if( request.getConfirmPlanId() != null ) {
						DataActionResult result = this.chatDataActionTools.confirm(
							context, conversation, request.getConfirmPlanId()
						);
						events.accept(new ChatActionEvent(
							"data-confirm", WireJson.toJson(result)
						));
					}
				} catch( Exception e ) {
					// Do not invoke the model after a failed import or
					// confirmation. The error contains a type, not values
					// from the document, SQL or credentials.
					events.accept(new ChatActionEvent(
						failureEvent, this.errorJson(e)
					));
					actionSink.tryEmitComplete();
					return Flux.just(chatIdEvent).concatWith(actionStream);
				}

				final Flux<ServerSentEvent<ChatTypeResponse>> modelStream;
				if( StringUtils.hasText(request.getPrompt()) ||
					!toMedia(request.getAttachments()).isEmpty() ) {
					modelStream = this.streamChat(
						request, context, conversation, repository,
						callbacks, actionSink
					);
				} else {
					// Import-only and confirmation-only requests still get
					// a normal terminal event sequence, without a model call.
					modelStream = Flux.defer(
						() -> Flux.fromIterable(
							this.finishEvents(new StreamState())
						)
					).doFinally(
						signal -> actionSink.tryEmitComplete()
					);
				}

				return Flux.just(chatIdEvent).concatWith(
					Flux.merge(actionStream, modelStream)
				);
			}
		);

	}

	/** The first event of every stream, including action-only requests. */
	protected ServerSentEvent<ChatTypeResponse> chatIdEvent(
		String conversation
	) {
		return ServerSentEvent.<ChatTypeResponse>builder()
			.id("chat")
			.event("chat-id")
			.data(
				new ChatTypeResponse(
					"chat", "chat-1", "chat-id", conversation
				)
			)
			.build();
	}

	/** Adapt an internal action outcome to the chat SSE envelope. */
	protected ServerSentEvent<ChatTypeResponse> actionEvent(
		ChatActionEvent event
	) {
		return ServerSentEvent.<ChatTypeResponse>builder()
			.id("action")
			.event(event.event())
			.data(
				new ChatTypeResponse(
					"action", "action-1", event.event(), event.content()
				)
			)
			.build();
	}

	/** A non-sensitive error payload for an action or stream event. */
	protected String errorJson(
		Throwable error
	) {
		return WireJson.toJson(
			Map.of("error", error.getClass().getSimpleName())
		);
	}

	/** Import text through the existing three-table document lifecycle. */
	protected void importDocuments(
		ChatRequest request,
		ChatContext context,
		Consumer<ChatActionEvent> events
	) throws Exception {

		if( request.getImports() == null || request.getImports().isEmpty() ) {
			return;
		}
		DocumentSynchronizer synchronizer = this.getSynchronizer(context.knowledgebase());
		io.labber.kbadm.synchronize.ImportContext importContext =
			this.importContext(context);
		for( ChatImport item : request.getImports() ) {
			if( item == null || !StringUtils.hasText(item.name()) ||
				!StringUtils.hasText(item.text()) ||
				item.name().contains("/") || item.name().contains("\\") ||
				".".equals(item.name()) || "..".equals(item.name()) ) {
				throw new IllegalArgumentException(
					"Each import needs a document name and non-empty text."
				);
			}
			io.labber.kbadm.model.Document document = synchronizer
				.synchronizeText(
					item.name().trim(), item.text(), importContext
				);
			events.accept(new ChatActionEvent(
				"import-complete", WireJson.toJson(this.documentResult(document))
			));
		}

	}

	/**
	 * The import metadata for an authenticated chat's document
	 * saves: the knowledgebase and organization the request is scoped
	 * to, and whether the knowledgebase's physical vector store is
	 * shared, which decides whether the lifecycle must stamp scope
	 * onto every chunk and row or may keep serving legacy unscoped
	 * rows. The scope comes from the authenticated context and the
	 * server configuration alone; the request JSON cannot widen it.
	 *
	 * @param context the immutable authenticated scope
	 * @return the import metadata
	 * @throws Exception when the configuration cannot be loaded
	 */
	protected io.labber.kbadm.synchronize.ImportContext importContext(
		ChatContext context
	) throws Exception {
		Config config = this.configLoader.loadConfig();
		return new io.labber.kbadm.synchronize.ImportContext()
			.withKnowledgebase(context.knowledgebase())
			.withOrganization(context.organization())
			.withSharedStore(config.isVectorStoreShared(
				config.getKnowledgebaseConfig(context.knowledgebase())
			));
	}

	/** The public, content-free result of a document lifecycle operation. */
	protected Map<String, Object> documentResult(
		io.labber.kbadm.model.Document document
	) {
		Map<String, Object> result = new LinkedHashMap<String, Object>();
		result.put("name", document.getName());
		result.put("id", document.getId());
		result.put("status", document.getStatus());
		result.put("reason", document.getReason());
		result.put("chunks", document.getChunks());
		return result;
	}

	/**
	 * Save image attachments through the full document lifecycle. The
	 * context and event sink are request-local; no image or transcription
	 * is written when the principal lacks import permission. Saves run
	 * under the authenticated organization import scope, so the saved
	 * chunks and rows carry it.
	 */
	protected void saveAttachments(
		List<ChatAttachment> attachments, 
		ChatContext context,
		Consumer<ChatActionEvent> events
	) throws Exception {

		if( (attachments == null) || (attachments.isEmpty()) ) {
			return;
		}

		io.labber.kbadm.synchronize.ImportContext importContext =
			this.importContext(context);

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
				String text = this.transcribe(
					this.chatClientFor(context.knowledgebase()), media
				);

				if( !StringUtils.hasText(text) ) {
					throw new IllegalStateException(
						"The vision model returned no transcription."
					);
				}

				io.labber.kbadm.model.Document saved = this
					.getSynchronizer(context.knowledgebase())
					.synchronizeText(document, text, importContext);
				events.accept(new ChatActionEvent(
					"scan-complete", WireJson.toJson(this.documentResult(saved))
				));

			} catch( Exception e ) {
				events.accept(new ChatActionEvent(
					"scan-error", this.errorJson(e)
				));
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

		final String target = this.resolve(kb);

		Config config = configLoader.loadConfig();

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(target);
		TextsplitterConfig textsplitter = config.getTextsplitterConfig(
			knowledgebase
		);
		if( textsplitter == null ) {
			textsplitter = new TextsplitterConfig();
		}

		IDriver driver = storeDriverBuilder.getDriver(
			target, 
			config
		);

		return DocumentSynchronizer.forKnowledgebase(
			driver.getStore(), 
			driver, 
			knowledgebase, 
			config.getEndpointConfig(knowledgebase), 
			textsplitter
		);

	}

	/**
	 * Run the model stream with request-bound memory, retrieval and
	 * tool callbacks. No callback or event sink is shared with another
	 * authenticated request.
	 */
	protected Flux<ServerSentEvent<ChatTypeResponse>> streamChat(
		ChatRequest request,
		ChatContext context,
		String conversation,
		JdbcChatMemoryRepository repository,
		List<ToolCallback> callbacks,
		Sinks.Many<ChatActionEvent> actionSink
	) {

		final String prompt = request.getPrompt() == null
			? "" : request.getPrompt();
		final List<Media> media = toMedia(request.getAttachments());
		final String targetKnowledgebase = context.knowledgebase();

		return Flux.defer(
			() -> {
				StreamState state = new StreamState();
				ChatClient client = this.chatClientFor(targetKnowledgebase);
				if( client == null ) {
					throw new IllegalStateException(
						"The knowledge base has no chat client."
					);
				}
				ChatClient.ChatClientRequestSpec spec = client.prompt();

				if( media.isEmpty() ) {
					spec = spec.advisors(
						this.vectorStoreAdvisorFor(context, state.sources), 
						this.chatMemoryAdvisorFor(repository),
						new ReReadingAdvisor().withOrder(RE2_ADVISOR_ORDER), 
						new SuggestionGeneratingAdvisor2().withOrder(SUGG_ADVISOR_ORDER), 
						new SimpleLoggerAdvisor().withOrder(LOG_ADVISOR_ORDER)
					);
				} else {
					// Media messages must not pass through advisors that
					// rebuild the user message or require text RAG context.
					spec = spec.advisors(
						this.chatMemoryAdvisorFor(repository),
						new SimpleLoggerAdvisor().withOrder(LOG_ADVISOR_ORDER)
					);
				}
				if( !callbacks.isEmpty() ) {
					spec = spec.toolCallbacks(callbacks);
				}

				Flux<ServerSentEvent<ChatTypeResponse>> stream = spec
					.advisors(
						a -> a.param(
							ChatMemory.CONVERSATION_ID, conversation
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
					.doOnNext(response -> this.accumulate(response, state))
					.filter(response -> response.getResult() != null)
					.concatMap(response -> this.flatMap(response, state))
					.concatWith(
						Flux.defer(() -> Flux.fromIterable(this.finishEvents(state)))
					)
					.doFinally(
						signal -> {
							this.saveChatHistory(
								repository, conversation, prompt, state
							);
							actionSink.tryEmitComplete();
						}
					)
					.onErrorResume(
						error -> Flux.just(this.actionEvent(
							new ChatActionEvent("chat-error", this.errorJson(error))
						))
					);

				return stream;
			}
		);
	}

	/**
	 * Resolve the knowledge base for a chat request: a
	 * client-supplied knowledgebase names the knowledge base to
	 * answer from, anything else falls back to the configured default
	 * (kbadm.chat.kb).
	 * 
	 * @param kb the client-supplied knowledge base name, possibly null
	 * @return the knowledge base name to use
	 */
	protected String resolve(
		String kb
	) {
		if( StringUtils.hasText(kb) ) {
			return ChatSecurity.normalize(kb);
		}
		return ChatSecurity.normalize(this.kb);
	}

	/** Compare knowledgebase names using the same canonical identity as 
	 * authorization. */
	protected boolean sameKb(
		String left,
		String right
	) {
		String normalizedLeft = ChatSecurity.normalize(left);
		String normalizedRight = ChatSecurity.normalize(right);
		return normalizedLeft != null && normalizedLeft.equals(normalizedRight);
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
			ChatSecurity.normalize(kb),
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
		if( this.sameKb(this.kb, kb) ) {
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
	 * Legacy unscoped RAG access is deliberately disabled. Use the
	 * {@link ChatContext} overload so organization and knowledgebase
	 * are enforced by the retrieval wrapper rather than by an HTTP
	 * route alone.
	 *
	 * @param kb the knowledge base name
	 * @return never returns
	 */
	public NeighborRagAdvisor vectorStoreAdvisorFor(
		String kb
	) {
		throw new AccessDeniedException(
			"RAG retrieval requires an authenticated chat context."
		);
	}

	/**
	 * Legacy unscoped, citation-recording RAG access is deliberately
	 * disabled. Use the {@link ChatContext} overload.
	 *
	 * @param kb the knowledge base name
	 * @param sink the citation sink
	 * @return never returns
	 */
	public NeighborRagAdvisor vectorStoreAdvisorFor(
		String kb,
		List<ChatSource> sink
	) {
		throw new AccessDeniedException(
			"RAG retrieval requires an authenticated chat context."
		);
	}

	/**
	 * Build request-scoped RAG retrieval for an authenticated context.
	 * The same registry-scoped store underlies both the initial search
	 * and neighbor expansion. Only the initial search is wrapped in the
	 * citation recorder, so surrounding context never becomes a citation.
	 *
	 * @param context the immutable authenticated scope
	 * @param sink the request-local citation sink
	 * @return the RAG advisor, or never returns on a configuration error
	 */
	public NeighborRagAdvisor vectorStoreAdvisorFor(
		ChatContext context,
		List<ChatSource> sink
	) {
		if( context == null || context.knowledgebase() == null ||
			context.organization() == null || sink == null ) {
			throw new AccessDeniedException(
				"An authenticated organization context is required for RAG."
			);
		}
		try {
			Config config = this.configLoader.loadConfig();
			boolean sharedStore = config.isVectorStoreShared(
				config.getKnowledgebaseConfig(context.knowledgebase())
			);
			IDriver driver = this.storeDriverBuilder.getDriver(
				context.knowledgebase(), config
			);
			VectorStore raw = driver.vectorStore();
			if( raw == null ) {
				throw new IllegalStateException(
					"The knowledge base has no vector store."
				);
			}
			VectorStore scoped = new RegisteredDocumentVectorStore(
				raw, driver, context.knowledgebase(), context.organization(), sharedStore
			);
			VectorStore neighbors = new UnwrappingVectorStore(
				scoped, this.queryPrefixFor(context.knowledgebase())
			);
			return new NeighborRagAdvisor(
				new RecordingVectorStore(
					scoped,
					this.queryPrefixFor(context.knowledgebase()),
					sink
				),
				neighbors,
				KB_SEARCH_TOP_K,
				this.neighborRadiusFor(context.knowledgebase()),
				this.neighborBudgetFor(context.knowledgebase())
			).withOrder(KB_ADVISOR_ORDER);
		} catch( AccessDeniedException e ) {
			throw e;
		} catch( Exception e ) {
			throw new IllegalStateException(
				"Could not initialize scoped RAG retrieval.", e
			);
		}
	}

	/**
	 * Construct a repository bound to one immutable authorization
	 * context. A missing JDBC datasource is an error, never a reason to
	 * fall back to the process-wide in-memory conversation store.
	 */
	public JdbcChatMemoryRepository chatMemoryRepositoryFor(
		ChatContext context
	) {
		if( context == null || context.knowledgebase() == null ) {
			throw new AccessDeniedException(
				"An authenticated knowledgebase context is required for chat memory."
			);
		}
		try {
			IDriver driver = this.driverFor(context.knowledgebase());
			JdbcTemplate jdbcTemplate = driver.jdbcTemplate();
			if( jdbcTemplate == null ) {
				throw new IllegalStateException(
					"Secured chat requires a JDBC chat-memory datasource."
				);
			}
			return new JdbcChatMemoryRepository(jdbcTemplate, context, driver);
		} catch( AccessDeniedException e ) {
			throw e;
		} catch( Exception e ) {
			throw new IllegalStateException(
				"Could not initialize secured chat memory.", e
			);
		}
	}

	/** Build a fresh memory advisor for one request-bound repository. */
	public MessageChatMemoryAdvisor chatMemoryAdvisorFor(
		JdbcChatMemoryRepository repository
	) {
		if( repository == null ) {
			throw new IllegalArgumentException(
				"A scoped chat memory repository is required."
			);
		}
		ChatMemory chatMemory = MessageWindowChatMemory.builder()
			.chatMemoryRepository(repository)
			.maxMessages(20)
			.build();
		return MessageChatMemoryAdvisor.builder(chatMemory)
			.order(MEM_ADVISOR_ORDER)
			.build();
	}


}
