//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

/** The requested change is stale, ambiguous, or already applied. */
public class DataActionConflictException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public DataActionConflictException(
		String message
	) {
		super(message);
	}

	public DataActionConflictException(
		String message,
		Throwable cause
	) {
		super(message, cause);
	}

}
