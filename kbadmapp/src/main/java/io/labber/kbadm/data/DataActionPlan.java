//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A server-generated, short-lived plan for a write action. Each change
 * carries the proposed row values and — for an update — the values it
 * replaces, keyed by the action's configured field names.
 */
public record DataActionPlan(
	String planId,
	String action,
	UUID sourceDocumentId,
	String sourceName,
	Instant expiresAt,
	List<Change> changes
) {

	/**
	 * One proposed insert or update. {@code previousValues} is null
	 * for an insert and carries the same field names for an update.
	 */
	public record Change(
		String operation,
		Map<String, Object> values,
		Map<String, Object> previousValues
	) {
	}

}