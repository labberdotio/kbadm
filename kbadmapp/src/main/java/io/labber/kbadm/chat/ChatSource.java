//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

/**
 * One document chunk a chat answer was grounded in: the retrieval
 * matched this chunk of this document, so the chat app can show which
 * document - and which part of it - the answer drew on. The chunk's
 * metadata carries the document id, its name, and the chunk index;
 * the excerpt is the head of the chunk's text, enough to recognise
 * the match without opening the document.
 *
 * @param messageId the stored chat message this answer is grounded
 * in (null until the exchange is stored, and null in the live SSE
 * event, which precedes the insert)
 * @param documentId the document_store id of the source document
 * @param documentName the document's name, from the chunk metadata
 * @param chunkIndex the chunk's index within the document
 * @param score the retrieval score of the chunk, null when the
 * backend does not report one
 * @param excerpt the head of the chunk's text
 * @author john
 *
 */
public record ChatSource(
	String messageId,
	String documentId,
	String documentName,
	Integer chunkIndex,
	Double score,
	String excerpt
) {

}