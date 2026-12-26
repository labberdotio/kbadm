//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import io.labber.kbadm.config.ChatSecurity;
import io.labber.kbadm.data.DataActionContext;

/** Derives all chat permissions from the authenticated server principal. */
@Service
public class ChatAccessService {

	private final String defaultKnowledgebase;

	@Autowired
	public ChatAccessService(
		@Value("${kbadm.chat.kb:kbzero}") String defaultKnowledgebase
	) {
		this.defaultKnowledgebase = defaultKnowledgebase;
	}

	/** Validate a principal without selecting a knowledgebase (used by 
	 * cross-knowledgebase lists). */
	public ChatContext requireAnyChat(
		Authentication authentication
	) {
		if( authentication == null || !authentication.isAuthenticated() ||
			authentication instanceof AnonymousAuthenticationToken ) {
			throw new AccessDeniedException("Authentication is required.");
		}
		Set<String> authorities = new HashSet<String>();
		for( GrantedAuthority authority : authentication.getAuthorities() ) {
			if( authority != null ) {
				authorities.add(authority.getAuthority());
			}
		}
		ChatContext context = new ChatContext(
			authentication.getName(), organization(authorities), null, authorities
		);
		if( !context.hasReadAccess() ) {
			throw new AccessDeniedException("Chat access is not granted.");
		}
		return context;
	}

	/** Resolve and authorize the requested knowledgebase against the principal's
	 * allow-list. */
	public ChatContext requireChat(
		Authentication authentication,
		String requestedKnowledgebase
	) {
		ChatContext base = requireAnyChat(authentication);
		String target = StringUtils.hasText(requestedKnowledgebase)
			? ChatSecurity.normalizeKb(requestedKnowledgebase)
			: ChatSecurity.normalizeKb(this.defaultKnowledgebase);
		if( (target == null) || target.isEmpty() ||
			!base.hasAuthority(ChatSecurity.authority(target)) ) {
			throw new AccessDeniedException(
				"The requested knowledge base is not assigned to this user."
			);
		}
		return new ChatContext(
			base.principal(), base.organization(), target, base.authorities()
		);
	}

	/** A conversation id is only a selector after the principal and knowledgebase
	 * pass. */
	public ChatContext requireConversation(
		Authentication authentication,
		String requestedKnowledgebase,
		String conversationId
	) {
		ChatContext context = requireChat(authentication, requestedKnowledgebase);
		if( !StringUtils.hasText(conversationId) ) {
			throw new AccessDeniedException("The conversation is not accessible.");
		}
		try {
			UUID.fromString(conversationId.trim());
		} catch( Exception e ) {
			// Do not turn a malformed or foreign id into a new conversation:
			// that would hide the authorization failure and create a session.
			throw new AccessDeniedException("The conversation is not accessible.");
		}
		return context.forKnowledgebase(context.knowledgebase());
	}

	public void requireImport(
		ChatContext context
	) {
		if( context == null || !context.canImport() ) {
			throw new AccessDeniedException(
				"Knowledgebase import permission is required."
			);
		}
	}

	public void requireAction(
		ChatContext context,
		String actionId,
		boolean write
	) {
		boolean allowed = write
			? context != null && context.canWriteAction(actionId)
			: context != null && context.canReadAction(actionId);
		if( !allowed ) {
			throw new AccessDeniedException(
				"The requested data action is not granted."
			);
		}
	}

	/**
	 * The plan-confirmation pre-check: the principal must hold the
	 * write role and at least one action grant. Which action the plan
	 * belongs to is not known before the plan is loaded, so the exact
	 * grant is re-checked by the executor against the plan itself.
	 */
	public void requireAnyWriteAction(
		ChatContext context
	) {
		if( context == null || !context.canWriteAnyAction() ) {
			throw new AccessDeniedException(
				"The requested data action is not granted."
			);
		}
	}

	/**
	 * Build the immutable context for confirming a plan. The context
	 * carries every action grant of the principal, because the plan's
	 * own action is the authority on which grant matters; the executor
	 * re-checks that the grant for the plan's action is still held.
	 */
	public DataActionContext confirmContext(
		ChatContext context,
		String conversationId
	) {
		requireAnyWriteAction(context);
		Set<String> actions = new HashSet<String>();
		for( String authority : context.authorities() ) {
			if( authority != null &&
				authority.startsWith(ChatSecurity.ACTION_PREFIX) ) {
				actions.add(
					authority.substring(ChatSecurity.ACTION_PREFIX.length())
				);
			}
		}
		return new DataActionContext(
			context.principal(), context.organization(), context.knowledgebase(),
			conversationId, actions
		);
	}

	/** Build the immutable context stored with a data-action plan. */
	public DataActionContext dataActionContext(
		ChatContext context,
		String conversationId,
		String actionId,
		boolean write
	) {
		requireAction(context, actionId, write);
		// Give the executor only the operation being invoked. In particular,
		// a read-only grant must never become a write grant by virtue of
		// another action appearing in the principal's authorities.
		return new DataActionContext(
			context.principal(), context.organization(), context.knowledgebase(),
			conversationId, Set.of(actionId)
		);
	}

	private String organization(
		Set<String> authorities
	) {
		String organization = null;
		for( String authority : authorities ) {
			if( authority.startsWith(ChatSecurity.ORGANIZATION_PREFIX) ) {
				if( organization != null ) {
					throw new AccessDeniedException(
						"The principal has ambiguous organization assignments."
					);
				}
				organization = authority.substring(
					ChatSecurity.ORGANIZATION_PREFIX.length()
				);
			}
		}
		if( !StringUtils.hasText(organization) ) {
			throw new AccessDeniedException("No organization is assigned to this user.");
		}
		return organization;
	}

}
