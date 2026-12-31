//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The fixed projection a read action returned for one imported
 * document: one map per row, keyed by the action's configured key and
 * value field names, plus the reserved {@code version} key carrying
 * the row's optimistic-locking timestamp.
 */
public record DataActionReadResult(
	String action,
	UUID sourceDocumentId,
	String sourceName,
	List<Map<String, Object>> rows
) {
}