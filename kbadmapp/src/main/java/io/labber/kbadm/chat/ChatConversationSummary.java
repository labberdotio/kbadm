//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

/**
 * A summary of one stored chat conversation, for the session
 * switcher in the chat apps: the conversation id, the time of its
 * first and last message, the message count, and a preview - the
 * first user message - to label the conversation.
 *
 * @param id the conversation UUID
 * @param firstTs the timestamp of the first stored message
 * @param lastTs the timestamp of the last stored message
 * @param messageCount the number of stored messages
 * @param preview the first user message, possibly null
 * @author john
 *
 */
public record ChatConversationSummary(
	String id,
	String firstTs,
	String lastTs,
	int messageCount,
	String preview
) {

}