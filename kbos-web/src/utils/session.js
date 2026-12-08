//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// The session name a chat app's window title shows: the preview of
// the conversation's first question, cut to a line, the way a
// Messages thread is named after what it is about. Empty when the
// session has none - the title bar then falls back to the app's
// name.

export function sessionName(
	s
) {
	const text = (s?.preview ?? '').replace(/\s+/g, ' ').trim();
	if( !text ) {
		return '';
	}
	return text.length <= 48 ? text : `${text.slice(0, 47)}…`;
}