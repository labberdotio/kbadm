//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Business input for a fixed write action's plan step. Database
 * identifiers and organization predicates deliberately do not appear
 * in this request; they come from the action's configuration. Each
 * row carries the action's configured key and value fields by their
 * logical names — the vocabulary is configuration, not code — and is
 * coerced and validated field by field before anything is planned.
 */
public record DataActionWriteRequest(
	UUID sourceDocumentId,
	List<Map<String, Object>> rows
) {
}