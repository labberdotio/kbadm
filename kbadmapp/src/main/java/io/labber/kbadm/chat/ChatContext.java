//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.util.StringUtils;

import io.labber.kbadm.config.ChatSecurity;

/** Immutable authorization context propagated through one chat request. */
public record ChatContext(
	String principal,
	String organization,
	String knowledgebase,
	Set<String> authorities
) {

	public ChatContext {
		if( (principal == null) || principal.isBlank() ||
			(organization == null) || organization.isBlank() ) {
			throw new IllegalArgumentException(
				"An authenticated principal and organization are required."
			);
		}
		if( knowledgebase != null ) {
			knowledgebase = ChatSecurity.normalizeKb(knowledgebase);
		}
		Set<String> normalizedAuthorities = new LinkedHashSet<String>();
		if( authorities != null ) {
			for( String authority : authorities ) {
				if( authority != null && authority.startsWith(ChatSecurity.KNOWLEDGEBASE_PREFIX) ) {
					String normalizedKnowledgebase = ChatSecurity.normalizeKb(
						authority.substring(ChatSecurity.KNOWLEDGEBASE_PREFIX.length())
					);
					if( normalizedKnowledgebase != null && !normalizedKnowledgebase.isEmpty() ) {
						normalizedAuthorities.add(ChatSecurity.KNOWLEDGEBASE_PREFIX + normalizedKnowledgebase);
					}
				} else if( authority != null ) {
					normalizedAuthorities.add(authority);
				}
			}
		}
		authorities = Set.copyOf(normalizedAuthorities);
	}

	public boolean hasAuthority(
		String authority
	) {
		return authorities.contains(authority);
	}

	public boolean hasReadAccess() {
		for( String role : ChatSecurity.READ_ROLES ) {
			if( hasAuthority(role) ) {
				return true;
			}
		}
		return false;
	}

	public boolean canImport() {
		return hasAuthority(ChatSecurity.ROLE_KB_IMPORTER) ||
			hasAuthority(ChatSecurity.ROLE_KB_ADMIN);
	}

	public boolean canReadAction(
		String actionId
	) {
		return hasReadAccess() && hasAuthority(
			ChatSecurity.ACTION_PREFIX + actionId
		);
	}

	public boolean canWriteAction(
		String actionId
	) {
		return hasAuthority(ChatSecurity.ROLE_DATA_WRITER) &&
			canReadAction(actionId);
	}

	/**
	 * Whether this principal holds the write role and at least one
	 * action grant, without naming an action. Used only for the
	 * plan-confirmation pre-check, where the plan's own action is not
	 * known yet; the executor re-checks the plan's exact action grant.
	 *
	 * @return
	 */
	public boolean canWriteAnyAction() {
		if( !hasAuthority(ChatSecurity.ROLE_DATA_WRITER) ) {
			return false;
		}
		for( String authority : authorities ) {
			if( authority != null &&
				authority.startsWith(ChatSecurity.ACTION_PREFIX) ) {
				return true;
			}
		}
		return false;
	}

	/** Select another knowledgebase only when this principal already has that scope. */
	public ChatContext forKnowledgebase(
		String requestedKnowledgebase
	) {
		String normalizedKnowledgebase = StringUtils.hasText(requestedKnowledgebase)
			? ChatSecurity.normalizeKb(requestedKnowledgebase) : null;
		if( normalizedKnowledgebase == null || normalizedKnowledgebase.isEmpty() ||
			!hasAuthority(ChatSecurity.authority(normalizedKnowledgebase)) ) {
			throw new AccessDeniedException(
				"The requested knowledge base is not assigned to this user."
			);
		}
		return new ChatContext(
			this.principal(), this.organization(), normalizedKnowledgebase, this.authorities
		);
	}

}
