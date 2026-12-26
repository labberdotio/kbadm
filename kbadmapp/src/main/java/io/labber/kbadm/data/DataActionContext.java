//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.util.Set;

/**
 * Authenticated context for one data action. The values come from Spring
 * Security and the server-side KB/action mapping, never from tool JSON.
 */
public record DataActionContext(
	String principal,
	String organization,
	String knowledgebase,
	String conversationId,
	Set<String> allowedActions
) {

	public DataActionContext {
		if( (principal == null) || principal.isBlank() ||
			(organization == null) || organization.isBlank() ||
			(knowledgebase == null) || knowledgebase.isBlank() ||
			(conversationId == null) || conversationId.isBlank() ) {
			throw new IllegalArgumentException(
				"A complete authenticated data-action context is required."
			);
		}
		allowedActions = allowedActions == null
			? Set.of() : Set.copyOf(allowedActions);
	}

	public boolean allows(
		String actionId
	) {
		return allowedActions.contains(actionId);
	}

}
