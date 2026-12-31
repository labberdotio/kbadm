//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;

import io.labber.kbadm.config.ChatSecurity;
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.KnowledgebaseConfig;
import io.labber.kbadm.data.DataActionContext;

class ChatAccessServiceTest {

	// Action ids as they exist in the server configuration; the code
	// under test no longer hardcodes them.
	private static final String READ_ACTION = "kwh-readings.read";
	private static final String WRITE_ACTION = "kwh-readings.apply";

	private ChatAccessService access;

	@BeforeEach
	void setUp() {
		this.access = new ChatAccessService(
			"kb-default",
			configLoader(
				"kb-a", "ou-a",
				"kb-b", "ou-b"
			)
		);
	}

	/**
	 * A config loader serving an in-memory config in which each named
	 * knowledgebase declares the given organization (name, organization, name, organization, ...).
	 * A null organization leaves the knowledgebase without a declared organization.
	 */
	private static ConfigLoader configLoader(
		String... organizationPairs
	) {
		List<KnowledgebaseConfig> kbs =
			new ArrayList<KnowledgebaseConfig>();
		for( int i = 0; i + 1 < organizationPairs.length; i += 2 ) {
			KnowledgebaseConfig kb = new KnowledgebaseConfig();
			kb.setName(organizationPairs[i]);
			kb.setOrganization(organizationPairs[i + 1]);
			kbs.add(kb);
		}
		Config config = new Config();
		config.setKnowledgebases(kbs);
		return new ConfigLoader() {
			@Override
			public Config loadConfig() {
				return config;
			}
		};
	}

	@Test
	void orgAndKbComeOnlyFromTheAuthenticatedPrincipal() {
		Authentication authentication = authentication(
			ChatSecurity.ROLE_CHAT_READER,
			ChatSecurity.ORGANIZATION_PREFIX + "ou-a",
			ChatSecurity.KNOWLEDGEBASE_PREFIX + "kb-a"
		);

		ChatContext context = this.access.requireChat(
			authentication, "kb-a"
		);

		assertEquals("alice", context.principal());
		assertEquals("ou-a", context.organization());
		assertEquals("kb-a", context.knowledgebase());
		assertThrows(
			AccessDeniedException.class,
			() -> this.access.requireChat(authentication, "kb-b")
		);
	}

	@Test
	void kbSelectionUsesCanonicalCaseInsensitiveIdentity() {
		Authentication authentication = authentication(
			ChatSecurity.ROLE_CHAT_READER,
			ChatSecurity.ORGANIZATION_PREFIX + "ou-a",
			ChatSecurity.KNOWLEDGEBASE_PREFIX + " KB-A "
		);

		ChatContext context = this.access.requireChat(
			authentication, " Kb-A "
		);

		assertEquals("kb-a", context.knowledgebase());
		assertEquals("kb-a", context.forKnowledgebase("KB-A").knowledgebase());
	}

	@Test
	void crossOrgKbAccessIsDenied() {
		// The user holds a grant on kb-a, but belongs to ou-b.
		// kb-a declares ou-a, so the runtime organization check denies
		// the request even though the per-user grant is present: the
		// grant is within-organization access, the declared organization
		// is the cross-organization boundary.
		Authentication authentication = authentication(
			ChatSecurity.ROLE_CHAT_READER,
			ChatSecurity.ORGANIZATION_PREFIX + "ou-b",
			ChatSecurity.KNOWLEDGEBASE_PREFIX + "kb-a"
		);

		assertThrows(
			AccessDeniedException.class,
			() -> this.access.requireChat(authentication, "kb-a")
		);
	}

	@Test
	void unknownKbIsDeniedFailClosed() {
		// The user holds a grant, but the KB is not in the configuration;
		// its declared organization cannot be verified, so the request
		// fails closed rather than widening access.
		Authentication authentication = authentication(
			ChatSecurity.ROLE_CHAT_READER,
			ChatSecurity.ORGANIZATION_PREFIX + "ou-a",
			ChatSecurity.KNOWLEDGEBASE_PREFIX + "ou-unknown"
		);

		assertThrows(
			AccessDeniedException.class,
			() -> this.access.requireChat(
				authentication, "ou-unknown"
			)
		);
	}

	@Test
	void ambiguousOrgAssignmentsAreRejected() {
		Authentication authentication = authentication(
			ChatSecurity.ROLE_CHAT_READER,
			ChatSecurity.ORGANIZATION_PREFIX + "ou-a",
			ChatSecurity.ORGANIZATION_PREFIX + "ou-b",
			ChatSecurity.KNOWLEDGEBASE_PREFIX + "kb-a"
		);

		assertThrows(
			AccessDeniedException.class,
			() -> this.access.requireChat(authentication, "kb-a")
		);
	}

	@Test
	void malformedConversationSelectorsAreRejected() {
		Authentication authentication = authentication(
			ChatSecurity.ROLE_CHAT_READER,
			ChatSecurity.ORGANIZATION_PREFIX + "ou-a",
			ChatSecurity.KNOWLEDGEBASE_PREFIX + "kb-a"
		);

		assertThrows(
			AccessDeniedException.class,
			() -> this.access.requireConversation(
				authentication, "kb-a", "not-a-uuid"
			)
		);
	}

	@Test
	void actionContextContainsOnlyTheOperationBeingInvoked() {
		ChatContext context = new ChatContext(
			"alice", "ou-a", "kb-a", Set.of(
				ChatSecurity.ROLE_DATA_WRITER,
				ChatSecurity.ACTION_PREFIX + READ_ACTION,
				ChatSecurity.ACTION_PREFIX + WRITE_ACTION
			)
		);

		DataActionContext read = this.access.dataActionContext(
			context, UUID.randomUUID().toString(),
			READ_ACTION, false
		);
		assertTrue(read.allows(READ_ACTION));
		assertEquals(1, read.allowedActions().size());

		DataActionContext write = this.access.dataActionContext(
			context, UUID.randomUUID().toString(),
			WRITE_ACTION, true
		);
		assertTrue(write.allows(WRITE_ACTION));
		assertEquals(1, write.allowedActions().size());
	}

	@Test
	void confirmContextCarriesEveryGrantAndRequiresWriteCapability() {
		ChatContext writer = new ChatContext(
			"alice", "ou-a", "kb-a", Set.of(
				ChatSecurity.ROLE_DATA_WRITER,
				ChatSecurity.ACTION_PREFIX + READ_ACTION,
				ChatSecurity.ACTION_PREFIX + WRITE_ACTION
			)
		);

		DataActionContext confirm = this.access.confirmContext(
			writer, UUID.randomUUID().toString()
		);
		assertTrue(confirm.allows(READ_ACTION));
		assertTrue(confirm.allows(WRITE_ACTION));

		// A reader without the write role cannot confirm anything.
		ChatContext reader = new ChatContext(
			"bob", "ou-a", "kb-a", Set.of(
				ChatSecurity.ROLE_CHAT_READER,
				ChatSecurity.ACTION_PREFIX + READ_ACTION
			)
		);
		assertThrows(
			AccessDeniedException.class,
			() -> this.access.confirmContext(
				reader, UUID.randomUUID().toString()
			)
		);
	}

	private static Authentication authentication(
		String... authorities
	) {
		return new UsernamePasswordAuthenticationToken(
			"alice", "credentials",
			AuthorityUtils.createAuthorityList(authorities)
		);
	}

}
