//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.List;

/**
 * A recent conversation that cited documents, for the desktop's
 * chat-match folders: the conversation's preview (its first
 * question), when it was last active, and the distinct documents its
 * answers were grounded in. Opening the folder lists those documents.
 *
 * @param kb the knowledge base the conversation belongs to
 * @param conversationId the chat UUID
 * @param preview the conversation's first user message
 * @param lastTs the time of the conversation's most recent citation
 * @param documents the distinct documents cited by the conversation
 * @author john
 *
 */
public record ChatMatch(
	String kb,
	String conversationId,
	String preview,
	String lastTs,
	List<Doc> documents
) {

	/**
	 * One document cited by a conversation.
	 *
	 * @param id the document_store id
	 * @param name the document's name
	 * @author john
	 *
	 */
	public record Doc(
		String id,
		String name
	) {

	}

}