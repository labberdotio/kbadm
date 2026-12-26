//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Structured audit events for registered data actions. Values, source names,
 * credentials, and SQL are deliberately not logged. A production deployment
 * should replace this with its durable audit store.
 */
public final class DataActionAuditLogger {

	private static final Logger LOGGER = LoggerFactory.getLogger(
		"io.labber.kbadm.data.audit"
	);

	private DataActionAuditLogger() {
	}

	public static void record(
		String action,
		String planId,
		UUID sourceDocumentId,
		String outcome,
		int rows,
		String errorType,
		DataActionContext context
	) {
		LOGGER.info(
			"action={} planId={} sourceDocumentId={} outcome={} rows={} errorType={} principal={} organization={} kb={} conversationId={}",
			action, planId, sourceDocumentId, outcome, rows, errorType,
			context == null ? null : context.principal(),
			context == null ? null : context.organization(),
			context == null ? null : context.knowledgebase(),
			context == null ? null : context.conversationId()
		);
	}

}
