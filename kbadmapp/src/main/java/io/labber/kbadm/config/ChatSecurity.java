//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import java.util.Locale;
import java.util.Set;

/** Authorities and role names used by the chat security boundary. */
public final class ChatSecurity {

	public static final String ROLE_CHAT_READER = "ROLE_CHAT_READER";
	public static final String ROLE_KB_IMPORTER = "ROLE_KB_IMPORTER";
	public static final String ROLE_DATA_WRITER = "ROLE_DATA_WRITER";
	public static final String ROLE_KB_ADMIN = "ROLE_KB_ADMIN";
	public static final String ROLE_DATA_ADMIN = "ROLE_DATA_ADMIN";

	public static final String ORGANIZATION_PREFIX = "kbadm:ou:";
	public static final String KNOWLEDGEBASE_PREFIX = "kbadm:kb:";
	public static final String ACTION_PREFIX = "kbadm:an:";

	public static final Set<String> READ_ROLES = Set.of(
		ROLE_CHAT_READER,
		ROLE_KB_IMPORTER,
		ROLE_DATA_WRITER,
		ROLE_KB_ADMIN,
		ROLE_DATA_ADMIN
	);

	private ChatSecurity() {
	}

	/** Canonical identity shared by configuration and authorization. */
	public static String normalize(
		String knowledgebase
	) {
		return Config.normalize(knowledgebase);
	}

	/** Convert a configured knowledgebase to its canonical Spring Security authority. */
	public static String authority(
		String knowledgebase
	) {
		String normalized = normalize(knowledgebase);
		if( normalized == null || normalized.isEmpty() ) {
			throw new IllegalArgumentException("A knowledge base is required.");
		}
		return KNOWLEDGEBASE_PREFIX + normalized;
	}

	/** Convert a configured role to its Spring Security authority. */
	public static String roleAuthority(
		String role
	) {
		if( role == null ) {
			throw new IllegalArgumentException("A chat role is required.");
		}
		String normalized = role.trim().toLowerCase(Locale.ROOT);
		if( normalized.startsWith("role_") ) {
			normalized = normalized.substring(5);
		}
		return switch( normalized ) {
			case "chat_reader" -> ROLE_CHAT_READER;
			case "kb_importer" -> ROLE_KB_IMPORTER;
			case "data_writer" -> ROLE_DATA_WRITER;
			case "kb_admin" -> ROLE_KB_ADMIN;
			case "data_admin" -> ROLE_DATA_ADMIN;
			default -> throw new IllegalArgumentException(
				"Unknown chat role: " + role
			);
		};
	}

}
