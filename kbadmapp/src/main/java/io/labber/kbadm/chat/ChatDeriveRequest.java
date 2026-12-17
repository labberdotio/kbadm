//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

/**
 * The request body of the derive endpoint: which knowledge base
 * the conversation belongs to (null for the configured default)
 * and what to derive from it - a "summary" recap or "note"
 * working notes.
 *
 * @param kind the derive kind, "summary" or "note"
 * @param kb the knowledge base name, possibly null
 * @author john
 *
 */
public record ChatDeriveRequest(
	String kind,
	String kb
) {

}