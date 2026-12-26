//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ChatSecurityTest {

	@Test
	void roleAuthorityNormalizesConfiguredRoleNames() {
		assertEquals(
			ChatSecurity.ROLE_CHAT_READER,
			ChatSecurity.roleAuthority(" chat_reader ")
		);
		assertEquals(
			ChatSecurity.ROLE_KB_IMPORTER,
			ChatSecurity.roleAuthority("ROLE_KB_IMPORTER")
		);
		assertEquals(
			ChatSecurity.ROLE_DATA_WRITER,
			ChatSecurity.roleAuthority("Data_Writer")
		);
		assertEquals(
			ChatSecurity.ROLE_KB_ADMIN,
			ChatSecurity.roleAuthority("kb_admin")
		);
		assertEquals(
			ChatSecurity.ROLE_DATA_ADMIN,
			ChatSecurity.roleAuthority("ROLE_DATA_ADMIN")
		);
	}

	@Test
	void unknownOrMissingRolesFailClosed() {
		assertThrows(
			IllegalArgumentException.class,
			() -> ChatSecurity.roleAuthority(null)
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> ChatSecurity.roleAuthority(" ")
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> ChatSecurity.roleAuthority("administrator")
		);
	}

}
