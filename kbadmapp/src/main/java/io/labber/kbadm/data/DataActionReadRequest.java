//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.util.UUID;

/**
 * Business input for a fixed, document-scoped read action. Database
 * identifiers, tables, and organization predicates deliberately do not
 * appear in this request; they come from the action's configuration.
 */
public record DataActionReadRequest(
	UUID sourceDocumentId
) {
}