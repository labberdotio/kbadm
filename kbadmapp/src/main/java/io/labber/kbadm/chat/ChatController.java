//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Flux;

/** The sole client-facing chat API. */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

	private final ChatService chatService;

	/**
	 * @param chatService the authenticated chat pipeline
	 */
	public ChatController(
		ChatService chatService
	) {
		this.chatService = chatService;
	}

	/**
	 * Answer a prompt, import text documents, or confirm a previously
	 * emitted write plan. Authentication and all scopes come from the
	 * server-side security context, never from the JSON body.
	 *
	 * @param request the JSON chat request
	 * @param authentication the authenticated principal
	 * @return the chat and action events
	 */
	@PostMapping(
		value = "/stream",
		consumes = MediaType.APPLICATION_JSON_VALUE,
		produces = MediaType.TEXT_EVENT_STREAM_VALUE
	)
	public Flux<ServerSentEvent<ChatTypeResponse>> jsonChat(
		@RequestBody ChatRequest request,
		Authentication authentication
	) {
		return chatService.chat(request, authentication);
	}

}
