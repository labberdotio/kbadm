//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.model.Document;

/**
 * A JDBC-backed chat memory repository: the conversation history
 * lives in the chat_message table on the store's datasource, so a
 * chat resumed by its UUID rebuilds its context from the database
 * and the history survives application restarts.
 *
 * The table follows the document lifecycle tables' conventions: a
 * UUID identity per row, an unqualified table name resolved through
 * the connection's search path, and a timestamp column. The seq
 * column keeps the messages of one conversation in write order.
 *
 * Every repository instance is bound to one immutable chat context.
 * The principal, organization and knowledge base are stored on each
 * row and are predicates on every operation; a conversation UUID is
 * therefore only a selector within that scope. The chat_conversation
 * registry additionally reserves a UUID for its owner, preventing
 * another principal, organization or knowledgebase from claiming the same
 * conversation.
 *
 * Messages are appended directly through append() by the chat
 * service, which records the full exchange including the assistant
 * reasoning that never reaches the model's message; saveAll() is
 * therefore a no-op, since the window memory's replace-the-window
 * semantics would otherwise truncate the stored record.
 *
 * @author john
 *
 */
public class JdbcChatMemoryRepository implements org.springframework.ai.chat.memory.ChatMemoryRepository {

	/**
	 * The chat history table: one row per message.
	 */
	public static final String TABLE_NAME = "chat_message";

	/**
	 * The citation table: one row per document chunk an assistant
	 * message was grounded in, linking the message to the chunk's
	 * document and its position in it.
	 */
	public static final String SOURCE_TABLE_NAME = "chat_message_source";

	/**
	 * The conversation ownership registry. Its primary key reserves
	 * each conversation UUID for exactly one owner tuple.
	 */
	public static final String CONVERSATION_TABLE_NAME = "chat_conversation";

	protected final JdbcTemplate jdbcTemplate;

	protected final ChatContext context;

	/**
	 * The driver of the bound knowledge base. Citation provenance is
	 * checked against this driver's document registry, rather than
	 * trusting metadata attached to a vector chunk.
	 */
	protected final IDriver driver;

	/**
	 * @param jdbcTemplate the datasource template
	 * @param context the immutable principal/organization/knowledgebase scope
	 * @param driver the driver of the bound knowledge base
	 */
	public JdbcChatMemoryRepository(
		JdbcTemplate jdbcTemplate,
		ChatContext context,
		IDriver driver
	) {
		this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate is required.");
		this.context = Objects.requireNonNull(context, "chat context is required.");
		this.driver = Objects.requireNonNull(driver, "knowledge-base driver is required.");
		if( context.knowledgebase() == null || context.knowledgebase().isBlank() ) {
			throw new IllegalArgumentException("A knowledge base is required for chat memory.");
		}
		this.createTable();
	}

	/**
	 * Create or migrate the chat history tables when they do not exist
	 * yet. Owner columns are deliberately nullable: existing rows keep
	 * NULL owners and are not backfilled, so they remain invisible to
	 * all scoped queries. New rows always receive all three values.
	 */
	protected void createTable() {

		String SQL_CREATE = "CREATE TABLE IF NOT EXISTS " + TABLE_NAME + " ("
			+ " id UUID PRIMARY KEY,"
			+ " conversation_id UUID NOT NULL,"
			+ " principal VARCHAR(255),"
			+ " organization VARCHAR(255),"
			+ " kb VARCHAR(255),"
			+ " seq BIGSERIAL NOT NULL,"
			+ " role VARCHAR(32) NOT NULL,"
			+ " content TEXT,"
			+ " reasoning TEXT,"
			+ " ts TIMESTAMP NOT NULL"
			+ ")";

		try {

			this.jdbcTemplate.execute(SQL_CREATE_CONVERSATIONS);
			this.jdbcTemplate.execute(SQL_CREATE);
			this.jdbcTemplate.execute(
				"ALTER TABLE " + TABLE_NAME + " ADD COLUMN IF NOT EXISTS principal VARCHAR(255)"
			);
			this.jdbcTemplate.execute(
				"ALTER TABLE " + TABLE_NAME + " ADD COLUMN IF NOT EXISTS organization VARCHAR(255)"
			);
			this.jdbcTemplate.execute(
				"ALTER TABLE " + TABLE_NAME + " ADD COLUMN IF NOT EXISTS kb VARCHAR(255)"
			);

			this.jdbcTemplate.execute(
				"CREATE INDEX IF NOT EXISTS " + TABLE_NAME + "_conversation_id_idx ON " + TABLE_NAME + " (conversation_id, seq)"
			);
			this.jdbcTemplate.execute(
				"CREATE INDEX IF NOT EXISTS " + TABLE_NAME + "_scope_idx ON " + TABLE_NAME + " (principal, organization, kb, conversation_id, seq)"
			);

			this.jdbcTemplate.execute(SQL_CREATE_SOURCES);
			this.jdbcTemplate.execute(
				"ALTER TABLE " + SOURCE_TABLE_NAME + " ADD COLUMN IF NOT EXISTS principal VARCHAR(255)"
			);
			this.jdbcTemplate.execute(
				"ALTER TABLE " + SOURCE_TABLE_NAME + " ADD COLUMN IF NOT EXISTS organization VARCHAR(255)"
			);
			this.jdbcTemplate.execute(
				"ALTER TABLE " + SOURCE_TABLE_NAME + " ADD COLUMN IF NOT EXISTS kb VARCHAR(255)"
			);

			this.jdbcTemplate.execute(
				"CREATE INDEX IF NOT EXISTS " + SOURCE_TABLE_NAME + "_conversation_id_idx ON " + SOURCE_TABLE_NAME + " (conversation_id)"
			);
			this.jdbcTemplate.execute(
				"CREATE INDEX IF NOT EXISTS " + SOURCE_TABLE_NAME + "_scope_idx ON " + SOURCE_TABLE_NAME + " (principal, organization, kb, conversation_id, ts)"
			);
			this.jdbcTemplate.execute(
				"CREATE INDEX IF NOT EXISTS " + CONVERSATION_TABLE_NAME + "_scope_idx ON " + CONVERSATION_TABLE_NAME + " (principal, organization, kb, conversation_id)"
			);

		} catch( Exception e ) {
			// Chat memory is a security boundary, not an optional cache. If
			// the owner-aware schema cannot be prepared, fail the request
			// rather than silently falling back to shared or volatile memory.
			throw new IllegalStateException(
				"Could not initialize owner-scoped chat memory.", e
			);
		}

	}

	/**
	 * The conversation ids that have stored messages in this scope.
	 */
	@Override
	public List<String> findConversationIds() {
		return this.jdbcTemplate.queryForList(
			"SELECT DISTINCT conversation_id FROM " + TABLE_NAME
				+ " WHERE principal = ? AND organization = ? AND kb = ?",
			String.class,
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase()
		);
	}

	/**
	 * Whether this scope owns at least one stored message for the
	 * conversation. NULL-owned legacy rows do not satisfy the
	 * predicates and consequently never make a conversation resumable.
	 *
	 * @param conversationId the chat UUID
	 * @return true only for an owned conversation with stored history
	 */
	public boolean conversationExists(
		String conversationId
	) {
		if( conversationId == null ) {
			return false;
		}
		try {
			List<String> ids = this.jdbcTemplate.queryForList(
				"SELECT conversation_id FROM " + TABLE_NAME
					+ " WHERE conversation_id = ? AND principal = ? AND organization = ? AND kb = ? LIMIT 1",
				String.class,
				UUID.fromString(conversationId),
				this.context.principal(),
				this.context.organization(),
				this.context.knowledgebase()
			);
			return !ids.isEmpty();
		} catch( IllegalArgumentException e ) {
			return false;
		}
	}

	/**
	 * Whether the conversation registry reserves this UUID for the exact
	 * principal/organization/knowledgebase tuple. Unlike a message-row
	 * lookup, this also recognizes an owned conversation whose first stream 
	 * failed before its first message was appended.
	 *
	 * @param conversationId the chat UUID
	 * @return true only for an owner-bound registry row
	 */
	public boolean conversationOwned(
		String conversationId
	) {
		if( conversationId == null ) {
			return false;
		}
		try {
			List<String> ids = this.jdbcTemplate.queryForList(
				"SELECT conversation_id FROM " + CONVERSATION_TABLE_NAME
					+ " WHERE conversation_id = ? AND principal = ? AND organization = ? AND kb = ?",
				String.class,
				UUID.fromString(conversationId),
				this.context.principal(),
				this.context.organization(),
				this.context.knowledgebase()
			);
			return !ids.isEmpty();
		} catch( IllegalArgumentException e ) {
			return false;
		}
	}

	/** Reserve a new conversation before any model or import work starts. */
	public void reserveConversation(
		String conversationId
	) {
		this.registerConversation(UUID.fromString(conversationId));
	}

	/**
	 * The stored messages of a conversation, in write order. The
	 * assistant reasoning is part of the stored record but not of
	 * the prompt context, so it is not replayed here.
	 */
	@Override
	public List<Message> findByConversationId(
		String conversationId
	) {
		return this.jdbcTemplate.query(
			"SELECT role, content FROM " + TABLE_NAME
				+ " WHERE conversation_id = ? AND principal = ? AND organization = ? AND kb = ? ORDER BY seq",
			new MessageRowMapper(),
			UUID.fromString(conversationId),
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase()
		);
	}

	/**
	 * Delete the stored messages and citations of a conversation in
	 * this scope. The ownership registry is retained as a tombstone,
	 * so deleting a conversation does not let another owner claim its
	 * UUID. A later append by the same owner can still reuse it.
	 */
	@Override
	public void deleteByConversationId(
		String conversationId
	) {
		UUID id = UUID.fromString(conversationId);
		this.jdbcTemplate.update(
			"DELETE FROM " + SOURCE_TABLE_NAME
				+ " WHERE conversation_id = ? AND principal = ? AND organization = ? AND kb = ?",
			id,
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase()
		);
		this.jdbcTemplate.update(
			"DELETE FROM " + TABLE_NAME
				+ " WHERE conversation_id = ? AND principal = ? AND organization = ? AND kb = ?",
			id,
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase()
		);
	}

	/**
	 * The chat service appends the full exchange itself, reasoning
	 * included; the window memory's save-all would truncate the
	 * stored record to the window, so it does nothing here.
	 */
	@Override
	public void saveAll(
		String conversationId,
		List<Message> messages
	) {
		// The chat service records the messages through append().
	}

	/**
	 * Append one message to a conversation's stored history. The
	 * registry update is an ownership check as well as registration:
	 * a conflicting UUID owned by another tuple affects zero rows and
	 * is rejected before any message is written.
	 *
	 * @param conversationId the chat UUID
	 * @param role the message role (user, assistant, system)
	 * @param content the message text
	 * @param reasoning the assistant reasoning, null for none
	 * @return the id of the stored message
	 */
	public String append(
		String conversationId,
		String role,
		String content,
		String reasoning
	) {

		UUID conversationUuid = UUID.fromString(conversationId);
		this.registerConversation(conversationUuid);
		String id = UUID.randomUUID().toString();

		this.jdbcTemplate.update(
			"INSERT INTO " + TABLE_NAME
				+ " (id, conversation_id, principal, organization, kb, role, content, reasoning, ts)"
				+ " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
			UUID.fromString(id),
			conversationUuid,
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase(),
			role,
			content,
			reasoning,
			new Timestamp(System.currentTimeMillis())
		);

		return id;

	}

	/**
	 * Reserve a conversation UUID for this exact owner tuple. The
	 * no-op conflict update returns one row only when the existing
	 * registry row has the same principal, organization and KB.
	 *
	 * @param conversationId the chat UUID
	 */
	protected void registerConversation(
		UUID conversationId
	) {
		int registered = this.jdbcTemplate.update(
			"INSERT INTO " + CONVERSATION_TABLE_NAME
				+ " (conversation_id, principal, organization, kb, ts) VALUES (?, ?, ?, ?, ?)"
				+ " ON CONFLICT (conversation_id) DO UPDATE SET conversation_id = "
				+ CONVERSATION_TABLE_NAME + ".conversation_id"
				+ " WHERE " + CONVERSATION_TABLE_NAME + ".principal = ?"
				+ " AND " + CONVERSATION_TABLE_NAME + ".organization = ?"
				+ " AND " + CONVERSATION_TABLE_NAME + ".kb = ?",
			conversationId,
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase(),
			new Timestamp(System.currentTimeMillis()),
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase()
		);
		if( registered != 1 ) {
			throw new SecurityException(
				"The conversation is not owned by this principal, organization and knowledgebase."
			);
		}
	}

	/**
	 * Summaries of all stored conversations in this scope, most recent
	 * first: the conversation id, the time of its first and last message,
	 * the message count, and a preview - the first user message - to
	 * label the conversation in a session switcher.
	 *
	 * @return the scoped conversation summaries
	 */
	public List<ChatConversationSummary> conversationSummaries() {

		String SQL = "SELECT c.conversation_id, c.first_ts, c.last_ts, c.message_count,"
			+ " (SELECT m.content FROM " + TABLE_NAME + " m"
			+ "   WHERE m.conversation_id = c.conversation_id"
			+ "     AND m.principal = c.principal"
			+ "     AND m.organization = c.organization"
			+ "     AND m.kb = c.kb"
			+ "     AND lower(m.role) = 'user'"
			+ "   ORDER BY m.seq LIMIT 1) AS preview"
			+ " FROM (SELECT conversation_id, principal, organization, kb,"
			+ "   MIN(ts) AS first_ts, MAX(ts) AS last_ts,"
			+ "   COUNT(*) AS message_count"
			+ "   FROM " + TABLE_NAME
			+ "   WHERE principal = ? AND organization = ? AND kb = ?"
			+ "   GROUP BY conversation_id, principal, organization, kb) c"
			+ " ORDER BY c.last_ts DESC";

		return this.jdbcTemplate.query(
			SQL,
			(rs, rowNum) -> new ChatConversationSummary(
				rs.getString("conversation_id"),
				timestamp(rs, "first_ts"),
				timestamp(rs, "last_ts"),
				rs.getInt("message_count"),
				rs.getString("preview")
			),
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase()
		);

	}

	/**
	 * The stored messages of one conversation, in write order,
	 * reasoning included - for displaying a restored conversation,
	 * as opposed to findByConversationId which replays the prompt
	 * context without it.
	 *
	 * @param conversationId the chat UUID
	 * @return the scoped history
	 */
	public List<ChatHistoryMessage> history(
		String conversationId
	) {
		return this.jdbcTemplate.query(
			"SELECT id, role, content, reasoning, ts FROM " + TABLE_NAME
				+ " WHERE conversation_id = ? AND principal = ? AND organization = ? AND kb = ? ORDER BY seq",
			(rs, rowNum) -> new ChatHistoryMessage(
				rs.getString("id"),
				rs.getString("role"),
				rs.getString("content"),
				rs.getString("reasoning"),
				timestamp(rs, "ts")
			),
			UUID.fromString(conversationId),
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase()
		);
	}

	/**
	 * Store the document chunks one assistant message was grounded
	 * in: one row per retrieved chunk, linking the message to the
	 * chunk's document and position in it. The INSERT ... SELECT only
	 * fires when the target message has the same owner tuple, so a
	 * foreign or legacy message cannot acquire citations through this
	 * method. Each document identity and name is also resolved through
	 * the bound KB's driver before insertion: vector metadata alone is
	 * not proof that a document belongs to this KB. Unregistered legacy
	 * chunks, malformed identities and mismatched names are skipped.
	 * A failed insert is logged and never breaks the chat - the citation
	 * is a breadcrumb, not part of the record.
	 *
	 * @param conversationId the chat UUID
	 * @param messageId the id of the stored assistant message
	 * @param sources the chunks the retrieval matched, in rank order
	 */
	public void saveSources(
		String conversationId,
		String messageId,
		List<ChatSource> sources
	) {
		for( ChatSource source : sources ) {
			try {
				Document document = this.registeredDocument(source);
				if( document == null ) {
					continue;
				}
				this.jdbcTemplate.update(
					"INSERT INTO " + SOURCE_TABLE_NAME
						+ " (id, message_id, conversation_id, principal, organization, kb,"
						+ " document_id, document_name, chunk_index, score, excerpt, ts)"
						+ " SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ? WHERE EXISTS ("
						+ " SELECT 1 FROM " + TABLE_NAME + " m"
						+ " WHERE m.id = ? AND m.conversation_id = ?"
						+ " AND m.principal = ? AND m.organization = ? AND m.kb = ?"
						+ " )",
					UUID.randomUUID(),
					UUID.fromString(messageId),
					UUID.fromString(conversationId),
					this.context.principal(),
					this.context.organization(),
					this.context.knowledgebase(),
					document.getId(),
					document.getName(),
					source.chunkIndex(),
					source.score(),
					source.excerpt(),
					new Timestamp(System.currentTimeMillis()),
					UUID.fromString(messageId),
					UUID.fromString(conversationId),
					this.context.principal(),
					this.context.organization(),
					this.context.knowledgebase()
				);
			} catch( Exception e ) {
				System.out.println(" Failed to save chat source: " + e.getMessage());
			}
		}
	}

	/**
	 * Resolve a citation against the bound KB's document registry. Both
	 * the UUID and the name must agree with the registry row; a null,
	 * malformed, foreign or legacy document therefore fails closed.
	 *
	 * @param source the retrieved chunk's citation metadata
	 * @return the registered document, or null when provenance is not proven
	 */
	protected Document registeredDocument(
		ChatSource source
	) {
		if( source == null || source.documentId() == null ||
			source.documentName() == null ) {
			return null;
		}
		try {
			Document document = this.driver.findDocument(source.documentId());
			if( document == null ||
				!source.documentId().equals(document.getId()) ||
				!source.documentName().equals(document.getName()) ) {
				return null;
			}
			return document;
		} catch( Exception e ) {
			return null;
		}
	}

	/**
	 * The document chunks the conversation's answers were grounded
	 * in, oldest first; each row names the assistant message it
	 * belongs to, so the chat apps can attach the citations to the
	 * answer that drew on them.
	 *
	 * @param conversationId the chat UUID
	 * @return the scoped citations
	 */
	public List<ChatSource> sourcesFor(
		String conversationId
	) {
		return this.jdbcTemplate.query(
			"SELECT message_id, document_id, document_name, chunk_index, score, excerpt FROM "
				+ SOURCE_TABLE_NAME
				+ " WHERE conversation_id = ? AND principal = ? AND organization = ? AND kb = ? ORDER BY ts",
			(rs, rowNum) -> new ChatSource(
				rs.getString("message_id"),
				rs.getString("document_id"),
				rs.getString("document_name"),
				(rs.getObject("chunk_index") == null) ? null : rs.getInt("chunk_index"),
				(rs.getObject("score") == null) ? null : rs.getDouble("score"),
				rs.getString("excerpt")
			),
			UUID.fromString(conversationId),
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase()
		);
	}

	/**
	 * The most recent conversations in this scope whose answers cited
	 * documents, newest first: for the desktop's chat-match folders.
	 * Each carries the conversation's preview and the distinct documents
	 * its citations name. The knowledgebase comes from the bound context,
	 * never from a caller-supplied selector.
	 *
	 * @param limit the most recent conversations to return
	 * @return the scoped matches
	 */
	public List<ChatMatch> recentMatches(
		int limit
	) {
		if( limit <= 0 ) {
			return List.of();
		}
		limit = Math.min(limit, 100);
		List<ChatMatch> matches = new ArrayList<ChatMatch>();
		List<java.util.Map<String, Object>> rows = this.jdbcTemplate.queryForList(
			"SELECT s.conversation_id, MAX(s.ts) AS last_ts,"
				+ " (SELECT m.content FROM " + TABLE_NAME + " m"
				+ "   WHERE m.conversation_id = s.conversation_id"
				+ "     AND m.principal = s.principal"
				+ "     AND m.organization = s.organization"
				+ "     AND m.kb = s.kb"
				+ "     AND lower(m.role) = 'user'"
				+ "   ORDER BY m.seq LIMIT 1) AS preview"
				+ " FROM " + SOURCE_TABLE_NAME + " s"
				+ " WHERE s.principal = ? AND s.organization = ? AND s.kb = ?"
				+ " GROUP BY s.conversation_id, s.principal, s.organization, s.kb"
				+ " ORDER BY last_ts DESC"
				+ " LIMIT ?",
			this.context.principal(),
			this.context.organization(),
			this.context.knowledgebase(),
			limit
		);
		for( java.util.Map<String, Object> row : rows ) {
			String conversationId = String.valueOf(row.get("conversation_id"));
			Timestamp lastTs = (Timestamp) row.get("last_ts");
			List<ChatMatch.Doc> documents = this.jdbcTemplate.query(
				"SELECT DISTINCT document_id, document_name FROM " + SOURCE_TABLE_NAME
					+ " WHERE conversation_id = ? AND principal = ? AND organization = ? AND kb = ?"
					+ " AND document_id IS NOT NULL ORDER BY document_name",
				(rs, rowNum) -> new ChatMatch.Doc(
					rs.getString("document_id"),
					rs.getString("document_name")
				),
				UUID.fromString(conversationId),
				this.context.principal(),
				this.context.organization(),
				this.context.knowledgebase()
			);
			matches.add(new ChatMatch(
				this.context.knowledgebase(),
				conversationId,
				(String) row.get("preview"),
				(lastTs == null) ? null : lastTs.toLocalDateTime().toString(),
				documents
			));
		}
		return matches;
	}

	/**
	 * The conversation registry's DDL. The registry is not populated
	 * from existing message rows: legacy NULL-owned history must stay
	 * inaccessible rather than being silently assigned to a user.
	 */
	protected static final String SQL_CREATE_CONVERSATIONS = "CREATE TABLE IF NOT EXISTS "
		+ CONVERSATION_TABLE_NAME + " ("
		+ " conversation_id UUID PRIMARY KEY,"
		+ " principal VARCHAR(255) NOT NULL,"
		+ " organization VARCHAR(255) NOT NULL,"
		+ " kb VARCHAR(255) NOT NULL,"
		+ " ts TIMESTAMP NOT NULL"
		+ ")";

	/**
	 * The citation table's DDL: the document and vector identities
	 * are kept as plain strings - the chunk metadata that carries
	 * them is only guaranteed to hold UUIDs on the SQL backends,
	 * and a citation is a breadcrumb, never a foreign key whose
	 * failure should break a chat. Owner columns remain nullable for
	 * the same legacy-row reason as chat_message.
	 */
	protected static final String SQL_CREATE_SOURCES = "CREATE TABLE IF NOT EXISTS " + SOURCE_TABLE_NAME + " ("
		+ " id UUID PRIMARY KEY,"
		+ " message_id UUID,"
		+ " conversation_id UUID NOT NULL,"
		+ " principal VARCHAR(255),"
		+ " organization VARCHAR(255),"
		+ " kb VARCHAR(255),"
		+ " vector_id VARCHAR(255),"
		+ " document_id VARCHAR(255),"
		+ " document_name VARCHAR(512),"
		+ " chunk_index INT,"
		+ " score DOUBLE PRECISION,"
		+ " excerpt TEXT,"
		+ " ts TIMESTAMP NOT NULL"
		+ ")";

	/**
	 * A timestamp column as an ISO-8601 local date-time string,
	 * null for a null column.
	 *
	 * @param rs the result set
	 * @param column the column name
	 * @return the timestamp string
	 * @throws SQLException when the result set cannot be read
	 */
	protected static String timestamp(
		ResultSet rs,
		String column
	) throws SQLException {
		Timestamp ts = rs.getTimestamp(column);
		return (ts == null) ? null : ts.toLocalDateTime().toString();
	}

	/**
	 * Maps a stored chat message row to a Spring AI message by its
	 * role; unknown roles map to nothing and are dropped.
	 *
	 * @author john
	 *
	 */
	protected static class MessageRowMapper implements RowMapper<Message> {

		/**
		 * @param rs the result set
		 * @param rowNum the row number
		 * @return the mapped message, or null for an unknown role
		 * @throws SQLException when the result set cannot be read
		 */
		public Message mapRow(
			ResultSet rs,
			int rowNum
		) throws SQLException {

			String role = rs.getString("role");
			String content = rs.getString("content");

			if( "user".equalsIgnoreCase(role) ) {
				return new UserMessage(content);
			}

			if( ("assistant".equalsIgnoreCase(role)) || ("ai".equalsIgnoreCase(role)) ) {
				return new AssistantMessage(content);
			}

			if( "system".equalsIgnoreCase(role) ) {
				return new SystemMessage(content);
			}

			// Tool and unknown roles are not part of the replayed
			// prompt context.
			return null;

		}

	}

	/**
	 * The stored messages as a plain list, for inspection and
	 * tests; the row mapper drops the roles it does not know.
	 *
	 * @param conversationId the chat UUID
	 * @return the scoped, non-null messages
	 */
	public List<Message> messages(
		String conversationId
	) {
		List<Message> messages = new ArrayList<Message>(
			this.findByConversationId(conversationId)
		);
		messages.removeIf(message -> message == null);
		return messages;
	}

}
