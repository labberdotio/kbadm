//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.model.Document;

class JdbcChatMemoryRepositoryTest {

	private static final String PRINCIPAL = "alice";
	private static final String ORGANIZATION = "ou-a";
	private static final String KNOWLEDGEBASE = "kb-a";

	private RecordingJdbcTemplate jdbc;
	private IDriver driver;
	private JdbcChatMemoryRepository repository;

	@BeforeEach
	void setUp() {
		this.jdbc = new RecordingJdbcTemplate();
		this.driver = mock(IDriver.class);
		this.repository = new JdbcChatMemoryRepository(
			this.jdbc,
			new ChatContext(PRINCIPAL, ORGANIZATION, KNOWLEDGEBASE, Set.of()),
			this.driver
		);
	}

	@Test
	void replayAndExistenceUseTheBoundOwnerTuple() {
		String conversationId = UUID.randomUUID().toString();
		this.jdbc.queryForListResult = List.of(conversationId);

		assertTrue(this.repository.conversationExists(conversationId));
		Call exists = this.jdbc.lastCall("queryForList");
		assertOwnerPredicates(exists.sql);
		assertEquals(
			List.of(UUID.fromString(conversationId), PRINCIPAL, ORGANIZATION, KNOWLEDGEBASE),
			exists.args
		);

		this.repository.findByConversationId(conversationId);
		Call replay = this.jdbc.lastCall("query");
		assertOwnerPredicates(replay.sql);
		assertEquals(
			List.of(UUID.fromString(conversationId), PRINCIPAL, ORGANIZATION, KNOWLEDGEBASE),
			replay.args
		);
	}

	@Test
	void malformedConversationIdsAreNotOwned() {
		assertFalse(this.repository.conversationExists("not-a-uuid"));
		assertFalse(this.repository.conversationOwned("not-a-uuid"));
		assertFalse(this.repository.conversationExists(null));
	}

	@Test
	void registryReservationAndOwnershipUseTheOwnerTuple() {
		String conversationId = UUID.randomUUID().toString();
		this.repository.reserveConversation(conversationId);
		Call registration = this.jdbc.lastCall("update");
		assertOwnerPredicates(registration.sql);

		this.jdbc.queryForListResult = List.of(conversationId);
		assertTrue(this.repository.conversationOwned(conversationId));
		Call ownership = this.jdbc.lastCall("queryForList");
		assertTrue(ownership.sql.contains(JdbcChatMemoryRepository.CONVERSATION_TABLE_NAME));
		assertOwnerPredicates(ownership.sql);
		assertEquals(
			List.of(UUID.fromString(conversationId), PRINCIPAL, ORGANIZATION, KNOWLEDGEBASE),
			ownership.args
		);
	}

	@Test
	void appendRegistersAndWritesTheOwnerTuple() {
		String conversationId = UUID.randomUUID().toString();

		this.repository.append(conversationId, "user", "hello", null);

		List<Call> updates = this.jdbc.calls("update");
		assertEquals(2, updates.size());
		Call registration = updates.get(0);
		assertTrue(registration.sql.contains(JdbcChatMemoryRepository.CONVERSATION_TABLE_NAME));
		assertOwnerPredicates(registration.sql);
		assertTrue(registration.sql.contains("ON CONFLICT (conversation_id)"));
		Call insert = updates.get(1);
		assertTrue(insert.sql.contains("principal, organization, knowledgebase, role"));
		assertEquals(PRINCIPAL, insert.args.get(2));
		assertEquals(ORGANIZATION, insert.args.get(3));
		assertEquals(KNOWLEDGEBASE, insert.args.get(4));
	}

	@Test
	void appendRejectsARegistryConflictBeforeWritingAMessage() {
		this.jdbc.updateResult = 0;
		String conversationId = UUID.randomUUID().toString();

		assertThrows(
			SecurityException.class,
			() -> this.repository.append(conversationId, "user", "hello", null)
		);
		assertEquals(1, this.jdbc.calls("update").size());
		assertOwnerPredicates(this.jdbc.calls("update").get(0).sql);
	}

	@Test
	void deletionAndCitationWritesAreScoped() throws Exception {
		String conversationId = UUID.randomUUID().toString();
		String messageId = UUID.randomUUID().toString();
		String documentId = UUID.randomUUID().toString();
		when(this.driver.findDocument(documentId)).thenReturn(
			document(documentId, "Document")
		);

		this.repository.deleteByConversationId(conversationId);
		List<Call> deletes = this.jdbc.calls("update");
		assertEquals(2, deletes.size());
		for( Call call : deletes ) {
			assertOwnerPredicates(call.sql);
			assertEquals(
				List.of(UUID.fromString(conversationId), PRINCIPAL, ORGANIZATION, KNOWLEDGEBASE),
				call.args
			);
		}

		this.repository.saveSources(
			conversationId,
			messageId,
			List.of(new ChatSource(
				messageId, documentId, "Document", 1, 0.5, "excerpt"
			))
		);
		Call citation = this.jdbc.calls("update").get(2);
		assertTrue(citation.sql.contains("EXISTS"));
		assertTrue(citation.sql.contains("m.principal = ?"));
		assertTrue(citation.sql.contains("m.organization = ?"));
		assertTrue(citation.sql.contains("m.knowledgebase = ?"));
		assertEquals(PRINCIPAL, citation.args.get(3));
		assertEquals(ORGANIZATION, citation.args.get(4));
		assertEquals(KNOWLEDGEBASE, citation.args.get(5));
	}

	@Test
	void citationsRejectDocumentsOutsideTheBoundKb() throws Exception {
		String conversationId = UUID.randomUUID().toString();
		String messageId = UUID.randomUUID().toString();
		String foreignDocumentId = UUID.randomUUID().toString();
		when(this.driver.findDocument(foreignDocumentId)).thenReturn(null);

		this.repository.saveSources(
			conversationId,
			messageId,
			List.of(new ChatSource(
				messageId, foreignDocumentId, "Foreign", 0, 0.5, "foreign excerpt"
			))
		);

		assertEquals(0, this.jdbc.calls("update").size());
	}

	@Test
	void citationsRejectLegacyAndMismatchedDocumentMetadata() throws Exception {
		String conversationId = UUID.randomUUID().toString();
		String messageId = UUID.randomUUID().toString();
		String registeredId = UUID.randomUUID().toString();
		when(this.driver.findDocument(registeredId)).thenReturn(
			document(registeredId, "registered-name")
		);

		this.repository.saveSources(
			conversationId,
			messageId,
			List.of(
				new ChatSource(messageId, null, "legacy", 0, 0.5, "legacy"),
				new ChatSource(messageId, "not-a-uuid", "legacy", 0, 0.5, "legacy"),
				new ChatSource(messageId, registeredId, "chunk-name", 0, 0.5, "mismatch")
			)
		);

		assertEquals(0, this.jdbc.calls("update").size());
	}

	@Test
	void summariesAndMatchesUseTheBoundKb() {
		this.repository.conversationSummaries();
		Call summaries = this.jdbc.lastCall("query");
		assertOwnerPredicates(summaries.sql);
		assertEquals(List.of(PRINCIPAL, ORGANIZATION, KNOWLEDGEBASE), summaries.args);

		this.jdbc.queryForListResult = List.of(Map.of(
			"conversation_id", UUID.randomUUID().toString(),
			"last_ts", Timestamp.valueOf("2026-12-24 10:00:00"),
			"preview", "question"
		));
		this.repository.recentMatches(3);
		Call matches = this.jdbc.lastCall("queryForList");
		assertTrue(matches.sql.contains("s.principal = ?"));
		assertTrue(matches.sql.contains("s.organization = ?"));
		assertTrue(matches.sql.contains("s.knowledgebase = ?"));
		assertEquals(List.of(PRINCIPAL, ORGANIZATION, KNOWLEDGEBASE, 3), matches.args);
		Call documents = this.jdbc.lastCall("query");
		assertOwnerPredicates(documents.sql);
	}

	@Test
	void migrationAddsNullableOwnerColumnsWithoutBackfilling() {
		RecordingJdbcTemplate freshJdbc = new RecordingJdbcTemplate();
		new JdbcChatMemoryRepository(
			freshJdbc,
			new ChatContext(PRINCIPAL, ORGANIZATION, KNOWLEDGEBASE, Set.of()),
			this.driver
		);

		List<Call> ddl = freshJdbc.calls("execute");
		assertTrue(ddl.stream().anyMatch(
			call -> call.sql.contains("ADD COLUMN IF NOT EXISTS principal")
		));
		assertTrue(ddl.stream().noneMatch(
			call -> call.sql.startsWith("UPDATE")
				|| call.sql.contains("SET principal")
				|| call.sql.contains("SET organization")
				|| call.sql.contains("SET knowledgebase")
		));
	}

	@Test
	void saveAllRemainsANoOp() {
		int before = this.jdbc.calls.size();
		this.repository.saveAll(UUID.randomUUID().toString(), List.<Message>of());
		assertEquals(before, this.jdbc.calls.size());
	}

	private static Document document(
		String id,
		String name
	) {
		Document document = new Document();
		document.setId(id);
		document.setName(name);
		return document;
	}

	private static void assertOwnerPredicates(
		String sql
	) {
		assertTrue(sql.contains("principal = ?"), sql);
		assertTrue(sql.contains("organization = ?"), sql);
		assertTrue(sql.contains("knowledgebase = ?"), sql);
	}

	private record Call(
		String kind,
		String sql,
		List<Object> args
	) {

	}

	/** Records JDBC calls without opening a datasource or database. */
	private static class RecordingJdbcTemplate extends JdbcTemplate {

		private final List<Call> calls = new ArrayList<Call>();
		private int updateResult = 1;
		private List<?> queryForListResult = List.of();
		private List<?> queryResult = List.of();

		@Override
		public void execute(
			String sql
		) {
			this.calls.add(new Call("execute", sql, List.of()));
		}

		@Override
		public int update(
			String sql,
			Object... args
		) {
			this.calls.add(new Call("update", sql, arguments(args)));
			return this.updateResult;
		}

		@Override
		public <T> List<T> queryForList(
			String sql,
			Class<T> elementType,
			Object... args
		) {
			this.calls.add(new Call("queryForList", sql, arguments(args)));
			@SuppressWarnings("unchecked")
			List<T> result = (List<T>) this.queryForListResult;
			return result;
		}

		@Override
		public List<Map<String, Object>> queryForList(
			String sql,
			Object... args
		) {
			this.calls.add(new Call("queryForList", sql, arguments(args)));
			@SuppressWarnings("unchecked")
			List<Map<String, Object>> result =
				(List<Map<String, Object>>) this.queryForListResult;
			return result;
		}

		@Override
		public <T> List<T> query(
			String sql,
			RowMapper<T> rowMapper,
			Object... args
		) {
			this.calls.add(new Call("query", sql, arguments(args)));
			@SuppressWarnings("unchecked")
			List<T> result = (List<T>) this.queryResult;
			return result;
		}

		private List<Call> calls(
			String kind
		) {
			return this.calls.stream().filter(call -> call.kind.equals(kind)).toList();
		}

		private Call lastCall(
			String kind
		) {
			List<Call> matching = this.calls(kind);
			return matching.get(matching.size() - 1);
		}

		private static List<Object> arguments(
			Object[] args
		) {
			return Collections.unmodifiableList(
				new ArrayList<Object>(Arrays.asList(args))
			);
		}

	}

}
