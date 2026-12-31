//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

/** One import or data-action outcome to send over the chat SSE stream. */
public record ChatActionEvent(
	String event,
	String content
) {
}
