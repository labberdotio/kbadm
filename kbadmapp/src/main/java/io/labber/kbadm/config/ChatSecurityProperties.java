//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Server-side login and authorization records. Credentials are supplied by
 * deployment configuration or a secret manager; no user is created by default.
 * Passwords use Spring Security's delegating format, for example
 * {@code {bcrypt}...} or, only for local development, {@code {noop}...}.
 */
@ConfigurationProperties(prefix = "kbadm.security")
public class ChatSecurityProperties {

	private List<User> users = new ArrayList<User>();

	public List<User> getUsers() {
		return users;
	}

	public void setUsers(
		List<User> users
	) {
		this.users = users == null ? new ArrayList<User>() : users;
	}

	/** One login and its server-side security scopes. */
	public static class User {

		private String username;
		private String password;
		private String organization;
		private List<String> roles = new ArrayList<String>();
		private List<String> knowledgebases = new ArrayList<String>();
		private List<String> actions = new ArrayList<String>();

		public String getUsername() {
			return username;
		}

		public void setUsername(
			String username
		) {
			this.username = username;
		}

		public String getPassword() {
			return password;
		}

		public void setPassword(
			String password
		) {
			this.password = password;
		}

		public String getOrganization() {
			return organization;
		}

		public void setOrganization(
			String organization
		) {
			this.organization = organization;
		}

		public List<String> getRoles() {
			return roles;
		}

		public void setRoles(
			List<String> roles
		) {
			this.roles = roles == null ? new ArrayList<String>() : roles;
		}

		public List<String> getKnowledgebases() {
			return knowledgebases;
		}

		public void setKnowledgebases(
			List<String> knowledgebases
		) {
			this.knowledgebases = knowledgebases == null ? new ArrayList<String>() : knowledgebases;
		}

		public List<String> getActions() {
			return actions;
		}

		public void setActions(
			List<String> actions
		) {
			this.actions = actions == null ? new ArrayList<String>() : actions;
		}

	}

}
