//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

/**
 * One stored chat message as the chat apps display it: the id, the
 * role, the content, the assistant reasoning (null for none), and
 * the timestamp. Unlike the replayed prompt context this carries the
 * reasoning too, so a restored conversation looks like the one
 * that was live. The id ties the message to the document chunks its
 * citations name in chat_message_source.
 *
 * @param id the message id
 * @param role the message role (user, assistant)
 * @param content the message text
 * @param reasoning the assistant reasoning, null for none
 * @param ts the timestamp of the message
 * @author john
 *
 */
public record ChatHistoryMessage(
	String id,
	String role,
	String content,
	String reasoning,
	String ts
) {

}