
//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Flux;

/**
 * 
 * @author john
 *
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

	private final ChatService chatService;

	/**
	 * 
	 * @param chatService
	 */
	public ChatController(
		ChatService chatService
	) {
		this.chatService = chatService;
	}

	/**
	 * 
	 * @param request
	 * @return
	 */
	@PostMapping(
		value = "/stream", 
		consumes = MediaType.APPLICATION_JSON_VALUE, 
		produces = MediaType.TEXT_EVENT_STREAM_VALUE
	)
	public Flux<ServerSentEvent<ChatTypeResponse>> jsonChat(
		@RequestBody ChatRequest request
	) {
		return chatService.chat(
			request.getPrompt(),
			request.getAttachments(),
			request.isSaveToKb(),
			request.getChatId(),
			request.getKb()
		);
	}

	/**
	 * 
	 * @param request
	 * @return
	 */
	@PostMapping(
		value = "/stream",
		consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
		produces = MediaType.TEXT_EVENT_STREAM_VALUE
	)
	public Flux<ServerSentEvent<ChatTypeResponse>> formChat(
		@ModelAttribute ChatRequest request
	) {
		return chatService.chat(request.getPrompt());
	}

	/**
	 * The stored conversations of a knowledge base, most recent
	 * first, for the session switcher in the chat apps: conversation
	 * id, timestamps, message count and a preview of the first
	 * question.
	 *
	 * @param kb the knowledge base, defaults to the configured one
	 * @return
	 */
	@GetMapping("/conversations")
	public List<ChatConversationSummary> conversations(
		@RequestParam(name = "kb", required = false) String kb
	) {
		return chatService.conversationsFor(kb);
	}

	/**
	 * The stored messages of one conversation, in write order, for
	 * restoring a conversation in the chat apps.
	 *
	 * @param conversationId the chat UUID
	 * @param kb the knowledge base the conversation belongs to
	 * @return
	 */
	@GetMapping("/conversations/{conversationId}/messages")
	public List<ChatHistoryMessage> conversationMessages(
		@PathVariable String conversationId,
		@RequestParam(name = "kb", required = false) String kb
	) {
		return chatService.messagesFor(kb, conversationId);
	}

	/**
	 * The document chunks the conversation's answers were grounded
	 * in, oldest first, each naming the assistant message it belongs
	 * to - the citation trail behind the answers.
	 *
	 * @param conversationId the chat UUID
	 * @param kb the knowledge base the conversation belongs to
	 * @return
	 */
	@GetMapping("/conversations/{conversationId}/sources")
	public List<ChatSource> conversationSources(
		@PathVariable String conversationId,
		@RequestParam(name = "kb", required = false) String kb
	) {
		return chatService.sourcesFor(kb, conversationId);
	}

	/**
	 * Derive content from a stored conversation: a "summary" kind
	 * condenses it into a recap, a "note" kind restructures it into
	 * working notes. The derived title and text come back as a
	 * draft - nothing is stored until the user saves it into the
	 * knowledge base.
	 *
	 * @param conversationId the chat UUID
	 * @param request the derive kind and knowledge base
	 * @return the draft: its title, text, kind, kb and conversation
	 */
	@PostMapping("/conversations/{conversationId}/derive")
	public Map<String, Object> derive(
		@PathVariable String conversationId,
		@RequestBody ChatDeriveRequest request
	) {
		return chatService.derive(
			request.kb(), 
			conversationId, 
			request.kind()
		);
	}

	/**
	 * The most recent conversations across the knowledge bases whose
	 * answers cited documents, newest first, each with its preview
	 * and the distinct documents cited: the desktop's chat-match
	 * folders.
	 *
	 * @param limit how many conversations to return at most
	 * @return
	 */
	@GetMapping("/matches")
	public List<ChatMatch> matches(
		@RequestParam(name = "limit", defaultValue = "6") int limit
	) {
		return chatService.matches(limit);
	}

}
