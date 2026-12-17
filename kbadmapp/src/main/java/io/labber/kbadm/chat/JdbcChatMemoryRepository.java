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
import java.util.UUID;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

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

	protected JdbcTemplate jdbcTemplate;

	/**
	 * 
	 * @param jdbcTemplate
	 */
	public JdbcChatMemoryRepository(
		JdbcTemplate jdbcTemplate
	) {
		this.jdbcTemplate = jdbcTemplate;
		this.createTable();
	}

	/**
	 * Create the chat history table when it does not exist yet.
	 */
	protected void createTable() {

		String SQL_CREATE = "CREATE TABLE IF NOT EXISTS " + TABLE_NAME + " ("
			+ " id UUID PRIMARY KEY,"
			+ " conversation_id UUID NOT NULL,"
			+ " seq BIGSERIAL NOT NULL,"
			+ " role VARCHAR(32) NOT NULL,"
			+ " content TEXT,"
			+ " reasoning TEXT,"
			+ " ts TIMESTAMP NOT NULL"
			+ ")";

		try {

			this.jdbcTemplate.execute(SQL_CREATE);

			this.jdbcTemplate.execute(
				"CREATE INDEX IF NOT EXISTS " + TABLE_NAME + "_conversation_id_idx ON " + TABLE_NAME + " (conversation_id, seq)"
			);

			this.jdbcTemplate.execute(SQL_CREATE_SOURCES);

			this.jdbcTemplate.execute(
				"CREATE INDEX IF NOT EXISTS " + SOURCE_TABLE_NAME + "_conversation_id_idx ON " + SOURCE_TABLE_NAME + " (conversation_id)"
			);

		} catch( Exception e ) {
			System.out.println(" Failed to create chat history table: " + e.getMessage());
		}

	}

	/**
	 * The citation table's DDL: the document and vector identities
	 * are kept as plain strings - the chunk metadata that carries
	 * them is only guaranteed to hold UUIDs on the SQL backends,
	 * and a citation is a breadcrumb, never a foreign key whose
	 * failure should break a chat.
	 */
	protected static final String SQL_CREATE_SOURCES = "CREATE TABLE IF NOT EXISTS " + SOURCE_TABLE_NAME + " ("
		+ " id UUID PRIMARY KEY,"
		+ " message_id UUID,"
		+ " conversation_id UUID NOT NULL,"
		+ " vector_id VARCHAR(255),"
		+ " document_id VARCHAR(255),"
		+ " document_name VARCHAR(512),"
		+ " chunk_index INT,"
		+ " score DOUBLE PRECISION,"
		+ " excerpt TEXT,"
		+ " ts TIMESTAMP NOT NULL"
		+ ")";

	/**
	 * The conversation ids that have stored messages.
	 */
	@Override
	public List<String> findConversationIds() {
		return this.jdbcTemplate.queryForList(
			"SELECT DISTINCT conversation_id FROM " + TABLE_NAME, 
			String.class
		);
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
			"SELECT role, content FROM " + TABLE_NAME + " WHERE conversation_id = ? ORDER BY seq", 
			new MessageRowMapper(), 
			UUID.fromString(conversationId)
		);
	}

	/**
	 * Delete the stored messages of a conversation.
	 */
	@Override
	public void deleteByConversationId(
		String conversationId
	) {
		this.jdbcTemplate.update(
			"DELETE FROM " + TABLE_NAME + " WHERE conversation_id = ?", 
			UUID.fromString(conversationId)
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
	 * Append one message to a conversation's stored history.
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

		String id = UUID.randomUUID().toString();

		this.jdbcTemplate.update(
			"INSERT INTO " + TABLE_NAME + " (id, conversation_id, role, content, reasoning, ts) VALUES (?, ?, ?, ?, ?, ?)", 
			UUID.fromString(id), 
			UUID.fromString(conversationId), 
			role, 
			content, 
			reasoning, 
			new Timestamp(System.currentTimeMillis())
		);

		return id;

	}

	/**
	 * Summaries of all stored conversations, most recent first: the
	 * conversation id, the time of its first and last message, the
	 * message count, and a preview - the first user message - to
	 * label the conversation in a session switcher.
	 *
	 * @return
	 */
	public List<ChatConversationSummary> conversationSummaries() {

		String SQL = "SELECT c.conversation_id, c.first_ts, c.last_ts, c.message_count,"
			+ " (SELECT m.content FROM " + TABLE_NAME + " m"
			+ "   WHERE m.conversation_id = c.conversation_id"
			+ "     AND lower(m.role) = 'user'"
			+ "   ORDER BY m.seq LIMIT 1) AS preview"
			+ " FROM (SELECT conversation_id,"
			+ "   MIN(ts) AS first_ts, MAX(ts) AS last_ts,"
			+ "   COUNT(*) AS message_count"
			+ "   FROM " + TABLE_NAME
			+ "   GROUP BY conversation_id) c"
			+ " ORDER BY c.last_ts DESC";

		return this.jdbcTemplate.query(
			SQL,
			(rs, rowNum) -> new ChatConversationSummary(
				rs.getString("conversation_id"),
				timestamp(rs, "first_ts"),
				timestamp(rs, "last_ts"),
				rs.getInt("message_count"),
				rs.getString("preview")
			)
		);

	}

	/**
	 * The stored messages of one conversation, in write order,
	 * reasoning included - for displaying a restored conversation,
	 * as opposed to findByConversationId which replays the prompt
	 * context without it.
	 *
	 * @param conversationId the chat UUID
	 * @return
	 */
	public List<ChatHistoryMessage> history(
		String conversationId
	) {
		return this.jdbcTemplate.query(
			"SELECT id, role, content, reasoning, ts FROM " + TABLE_NAME + " WHERE conversation_id = ? ORDER BY seq",
			(rs, rowNum) -> new ChatHistoryMessage(
				rs.getString("id"),
				rs.getString("role"),
				rs.getString("content"),
				rs.getString("reasoning"),
				timestamp(rs, "ts")
			),
			UUID.fromString(conversationId)
		);
	}

	/**
	 * Store the document chunks one assistant message was grounded
	 * in: one row per retrieved chunk, linking the message to the
	 * chunk's document and position in it. A failed insert is
	 * logged and never breaks the chat - the citation is a
	 * breadcrumb, not part of the record.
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
				this.jdbcTemplate.update(
					"INSERT INTO " + SOURCE_TABLE_NAME + " (id, message_id, conversation_id, document_id, document_name, chunk_index, score, excerpt, ts) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
					UUID.randomUUID(),
					UUID.fromString(messageId),
					UUID.fromString(conversationId),
					source.documentId(),
					source.documentName(),
					source.chunkIndex(),
					source.score(),
					source.excerpt(),
					new Timestamp(System.currentTimeMillis())
				);
			} catch( Exception e ) {
				System.out.println(" Failed to save chat source: " + e.getMessage());
			}
		}
	}

	/**
	 * The document chunks the conversation's answers were grounded
	 * in, oldest first; each row names the assistant message it
	 * belongs to, so the chat apps can attach the citations to the
	 * answer that drew on them.
	 *
	 * @param conversationId the chat UUID
	 * @return
	 */
	public List<ChatSource> sourcesFor(
		String conversationId
	) {
		return this.jdbcTemplate.query(
			"SELECT message_id, document_id, document_name, chunk_index, score, excerpt FROM " + SOURCE_TABLE_NAME + " WHERE conversation_id = ? ORDER BY ts",
			(rs, rowNum) -> new ChatSource(
				rs.getString("message_id"),
				rs.getString("document_id"),
				rs.getString("document_name"),
				(rs.getObject("chunk_index") == null) ? null : rs.getInt("chunk_index"),
				(rs.getObject("score") == null) ? null : rs.getDouble("score"),
				rs.getString("excerpt")
			),
			UUID.fromString(conversationId)
		);
	}

	/**
	 * The most recent conversations of the knowledge base whose
	 * answers cited documents, newest first: for the desktop's
	 * chat-match folders. Each carries the conversation's preview
	 * and the distinct documents its citations name.
	 *
	 * @param kb the knowledge base name, stamped onto every match
	 * @param limit the most recent conversations to return
	 * @return
	 */
	public List<ChatMatch> recentMatches(
		String kb,
		int limit
	) {
		List<ChatMatch> matches = new ArrayList<ChatMatch>();
		List<java.util.Map<String, Object>> rows = this.jdbcTemplate.queryForList(
			"SELECT s.conversation_id, MAX(s.ts) AS last_ts,"
				+ " (SELECT m.content FROM " + TABLE_NAME + " m"
				+ "   WHERE m.conversation_id = s.conversation_id"
				+ "     AND lower(m.role) = 'user'"
				+ "   ORDER BY m.seq LIMIT 1) AS preview"
				+ " FROM " + SOURCE_TABLE_NAME + " s"
				+ " GROUP BY s.conversation_id"
				+ " ORDER BY last_ts DESC"
				+ " LIMIT ?",
			limit
		);
		for( java.util.Map<String, Object> row : rows ) {
			String conversationId = String.valueOf(row.get("conversation_id"));
			Timestamp lastTs = (Timestamp) row.get("last_ts");
			List<ChatMatch.Doc> documents = this.jdbcTemplate.query(
				"SELECT DISTINCT document_id, document_name FROM " + SOURCE_TABLE_NAME + " WHERE conversation_id = ? AND document_id IS NOT NULL ORDER BY document_name",
				(rs, rowNum) -> new ChatMatch.Doc(
					rs.getString("document_id"),
					rs.getString("document_name")
				),
				UUID.fromString(conversationId)
			);
			matches.add(new ChatMatch(
				kb,
				conversationId,
				(String) row.get("preview"),
				(lastTs == null) ? null : lastTs.toLocalDateTime().toString(),
				documents
			));
		}
		return matches;
	}

	/**
	 * A timestamp column as an ISO-8601 local date-time string,
	 * null for a null column.
	 *
	 * @param rs the result set
	 * @param column the column name
	 * @return
	 * @throws SQLException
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
		 * 
		 * @param rs
		 * @param rowNum
		 * @return
		 * @throws SQLException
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
	 * @return
	 */
	public List<Message> messages(
		String conversationId
	) {
		List<Message> messages = this.findByConversationId(conversationId);
		messages.removeIf(message -> message == null);
		return new ArrayList<Message>(messages);
	}

}