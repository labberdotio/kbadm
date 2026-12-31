//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

/**
 * Text content to import into the server-configured chat knowledge base.
 * The name is document metadata, not a server file path.
 */
public record ChatImport(
	String name,
	String text
) {
}
