//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;

import io.labber.kbadm.config.ChatSecurity;
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.KnowledgebaseConfig;

import reactor.core.publisher.Flux;

class ChatServiceAuthorizationTest {

	private JdbcChatMemoryRepository repository;
	private TestChatService service;

	@BeforeEach
	void setUp() {
		this.repository = mock(JdbcChatMemoryRepository.class);
		this.service = new TestChatService(this.repository);
	}

	@Test
	void deniedImportDoesNotReserveAConversation() {
		ChatRequest request = new ChatRequest();
		request.setKb("kb-a");
		request.setImports(List.of(new ChatImport("notes.txt", "text")));

		assertThrows(
			AccessDeniedException.class,
			() -> this.service.chat(
				request, authentication(ChatSecurity.ROLE_CHAT_READER)
			)
		);

		assertEquals(0, this.service.repositoryRequests);
		verify(this.repository, never()).reserveConversation(anyString());
	}

	@Test
	void deniedConfirmationDoesNotReserveAConversation() {
		ChatRequest request = new ChatRequest();
		request.setKb("kb-a");
		request.setConfirmPlanId(UUID.randomUUID().toString());

		assertThrows(
			AccessDeniedException.class,
			() -> this.service.chat(
				request,
				authentication(
					ChatSecurity.ROLE_CHAT_READER,
					// A read grant alone is not a write capability:
					// confirmation needs the write role.
					ChatSecurity.ACTION_PREFIX + "kwh-readings.read"
				)
			)
		);

		assertEquals(0, this.service.repositoryRequests);
		verify(this.repository, never()).reserveConversation(anyString());
	}

	@Test
	void allowedNewChatReservesOnlyAfterAuthorization() {
		ChatRequest request = new ChatRequest();
		request.setKb("kb-a");
		request.setPrompt("hello");

		this.service.chat(
			request, authentication(ChatSecurity.ROLE_CHAT_READER)
		);

		assertEquals(1, this.service.repositoryRequests);
		verify(this.repository).reserveConversation(anyString());
	}

	@Test
	void foreignConversationIsRejectedWithoutReplacingIt() {
		String conversationId = UUID.randomUUID().toString();
		when(this.repository.conversationOwned(conversationId)).thenReturn(false);
		ChatRequest request = new ChatRequest();
		request.setKb("kb-a");
		request.setChatId(conversationId);
		request.setPrompt("hello");

		assertThrows(
			AccessDeniedException.class,
			() -> this.service.chat(
				request, authentication(ChatSecurity.ROLE_CHAT_READER)
			)
		);

		verify(this.repository, never()).reserveConversation(anyString());
	}

	@Test
	void malformedConversationIsRejectedBeforeRepositoryAccess() {
		ChatRequest request = new ChatRequest();
		request.setKb("kb-a");
		request.setChatId("not-a-uuid");

		assertThrows(
			AccessDeniedException.class,
			() -> this.service.chat(
				request, authentication(ChatSecurity.ROLE_CHAT_READER)
			)
		);

		assertEquals(0, this.service.repositoryRequests);
		verify(this.repository, never()).reserveConversation(anyString());
	}

	private static Authentication authentication(
		String... additionalAuthorities
	) {
		String[] authorities = new String[additionalAuthorities.length + 3];
		authorities[0] = ChatSecurity.ROLE_CHAT_READER;
		authorities[1] = ChatSecurity.ORGANIZATION_PREFIX + "ou-a";
		authorities[2] = ChatSecurity.KNOWLEDGEBASE_PREFIX + "kb-a";
		System.arraycopy(
			additionalAuthorities, 0, authorities, 3,
			additionalAuthorities.length
		);
		return new UsernamePasswordAuthenticationToken(
			"alice", "credentials",
			AuthorityUtils.createAuthorityList(authorities)
		);
	}

	/** A config loader in which kb-a declares ou-a. */
	private static ConfigLoader configLoader() {
		KnowledgebaseConfig kb = new KnowledgebaseConfig();
		kb.setName("kb-a");
		kb.setOrganization("ou-a");
		Config config = new Config();
		config.setKnowledgebases(List.of(kb));
		return new ConfigLoader() {
			@Override
			public Config loadConfig() {
				return config;
			}
		};
	}

	/** Avoid model and datasource work; the test observes authorization order. */
	private static class TestChatService extends ChatService {

		private final JdbcChatMemoryRepository repository;
		private int repositoryRequests;

		TestChatService(
			JdbcChatMemoryRepository repository
		) {
			this.repository = repository;
			this.chatAccessService = new ChatAccessService(
				"kb-a", configLoader()
			);
		}

		@Override
		public JdbcChatMemoryRepository chatMemoryRepositoryFor(
			ChatContext context
		) {
			this.repositoryRequests++;
			return this.repository;
		}

		@Override
		protected Flux<ServerSentEvent<ChatTypeResponse>> chatSecured(
			ChatRequest request,
			ChatContext context,
			String conversation,
			JdbcChatMemoryRepository repository
		) {
			return Flux.empty();
		}

	}

}
