//
// Copyright (c) 2019, 2023, 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.util.StringUtils;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Authentication and coarse endpoint authorization. API clients use HTTP
 * Basic over TLS with a stateless session; browser users can use form login.
 * The property-backed user store is intentionally empty by default: an
 * installation must configure users and scopes before any chat endpoint works.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(ChatSecurityProperties.class)
public class SecurityConfig {

	private static final Set<String> CHAT_ROLES = Set.of(
		"CHAT_READER", "KB_IMPORTER", "DATA_WRITER", "KB_ADMIN", "DATA_ADMIN"
	);

	@Bean
	public PasswordEncoder passwordEncoder() {
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	@Bean
	public UserDetailsService chatUserDetailsService(
		ChatSecurityProperties properties,
		ConfigLoader configLoader
	) {
		validateChains(properties, configLoader);
		List<UserDetails> users = new ArrayList<UserDetails>();
		for( ChatSecurityProperties.User configured : properties.getUsers() ) {
			users.add(userDetails(configured));
		}
		return new InMemoryUserDetailsManager(users);
	}

	/**
	 * Every knowledge base a user is assigned must resolve through the
	 * complete configuration chain — knowledge base, vector store,
	 * datasource — before the application serves a single request. A
	 * user-assigned knowledgebase that is unknown or only partially
	 * configured would otherwise fail at the first chat with a scope the
	 * authorization layer cannot reason about, so startup rejects it.
	 * The check is deliberately limited to user-assigned KBs: the rest
	 * of the configuration may still carry legacy or unbound entries.
	 */
	private void validateChains(
		ChatSecurityProperties properties,
		ConfigLoader configLoader
	) {
		Config config;
		try {
			config = configLoader.loadConfig();
		} catch( Exception e ) {
			throw new IllegalStateException(
				"Cannot validate knowledge-base assignments: the" +
				" configuration could not be loaded.",
				e
			);
		}
		if( config == null ) {
			throw new IllegalStateException(
				"Cannot validate knowledge-base assignments: no" +
				" configuration was loaded."
			);
		}
		for( ChatSecurityProperties.User configured : properties.getUsers() ) {
			if( (configured == null) || (configured.getKnowledgebases() == null) ) {
				// userDetails() reports malformed user records consistently.
				continue;
			}
			for( String kb : configured.getKnowledgebases() ) {
				if( !StringUtils.hasText(kb) ) {
					continue;
				}
				String normalized = ChatSecurity.normalizeKb(kb);
				KnowledgebaseConfig knowledgebase =
					config.getKnowledgebaseConfig(kb);
				if( knowledgebase == null ) {
					throw new IllegalStateException(
						"Knowledge base '" + normalized +
						"' is assigned to a user but is not configured."
					);
				}
				VectorstoreConfig vectorstore =
					config.getVectorstoreConfig(kb, knowledgebase);
				if( vectorstore == null ) {
					throw new IllegalStateException(
						"Knowledge base '" + normalized +
						"' names a vector store that is not configured."
					);
				}
				DatasourceConfig datasource =
					config.getDatasourceConfig(kb, vectorstore);
				if( datasource == null ) {
					throw new IllegalStateException(
						"Knowledge base '" + normalized +
						"' resolves to a datasource that is not configured."
					);
				}
			}
		}
	}

	private UserDetails userDetails(
		ChatSecurityProperties.User configured
	) {
		if( configured == null ||
			!StringUtils.hasText(configured.getUsername()) ||
			!StringUtils.hasText(configured.getPassword()) ||
			!StringUtils.hasText(configured.getOrganization()) ||
			(configured.getRoles() == null) || configured.getRoles().isEmpty() ||
			(configured.getKnowledgebases() == null) || configured.getKnowledgebases().isEmpty() ) {
			throw new IllegalStateException(
				"Each kbadm security user needs username, password, organization, roles and knowledgebases."
			);
		}
		String password = configured.getPassword().trim();
		if( !password.contains("{") ) {
			throw new IllegalStateException(
				"Configured passwords must use Spring's {bcrypt}, {noop}, ... format."
			);
		}

		Set<String> authorities = new LinkedHashSet<String>();
		for( String role : configured.getRoles() ) {
			authorities.add(ChatSecurity.roleAuthority(role));
		}
		authorities.add(
			ChatSecurity.ORGANIZATION_PREFIX + configured.getOrganization().trim()
		);
		for( String kb : configured.getKnowledgebases() ) {
			if( !StringUtils.hasText(kb) ) {
				throw new IllegalStateException("A configured knowledgebase cannot be blank.");
			}
			authorities.add(ChatSecurity.authority(kb));
		}
		if( configured.getActions() != null ) {
			for( String action : configured.getActions() ) {
				if( !StringUtils.hasText(action) ) {
					throw new IllegalStateException(
						"A configured data action cannot be blank."
					);
				}
				authorities.add(ChatSecurity.ACTION_PREFIX + action.trim());
			}
		}

		return User.withUsername(configured.getUsername().trim())
			.password(password)
			.authorities(authorities.toArray(new String[authorities.size()]))
			.build();
	}

	/**
	 * Basic authentication is stateless. A separate session chain below handles
	 * browser API requests after form login; requests without either credential
	 * still receive 401 rather than a login redirect.
	 */
	@Bean
	@Order(1)
	public SecurityFilterChain apiSecurityFilterChain(
		HttpSecurity http
	) throws Exception {
		http
			.securityMatcher(
				request -> protectedRequest(request) && basicRequest(request)
			)
			.csrf(csrf -> csrf.disable())
			.sessionManagement(
				session -> session.sessionCreationPolicy(
					SessionCreationPolicy.STATELESS
				)
			)
			.httpBasic(Customizer.withDefaults())
			.exceptionHandling(
				errors -> errors.authenticationEntryPoint(
					new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)
				)
			);
		authorizeProtectedRequests(http);
		return http.build();
	}

	/** Browser sessions may call the same API without becoming API sessions. */
	@Bean
	@Order(2)
	public SecurityFilterChain browserApiSecurityFilterChain(
		HttpSecurity http
	) throws Exception {
		http
			.securityMatcher(SecurityConfig::protectedRequest)
			.csrf(
				csrf -> csrf.requireCsrfProtectionMatcher(
					SecurityConfig::requiresBrowserCsrf
				)
			)
			.sessionManagement(
				session -> session.sessionCreationPolicy(
					SessionCreationPolicy.IF_REQUIRED
				)
			)
			.httpBasic(Customizer.withDefaults())
			.exceptionHandling(
				errors -> errors.authenticationEntryPoint(
					new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)
				)
			);
		authorizeProtectedRequests(http);
		return http.build();
	}

	/** The only client-facing API operation is the JSON streaming route. */
	private void authorizeProtectedRequests(
		HttpSecurity http
	) throws Exception {
		http.authorizeHttpRequests(
			authorize -> authorize
				.requestMatchers(
					"/api/data-actions/**", "/api/data-actions",
					"/api/kbs/**", "/api/kbs", "/api/kbmgr/**", "/api/kbmgr",
					"/load/**", "/load", "/refs/**", "/refs",
					"/ask/**", "/ask", "/import/**", "/import",
					"/scan/**", "/scan"
				).denyAll()
				.requestMatchers(
					HttpMethod.POST, "/api/chat/stream"
				).hasAnyRole(CHAT_ROLES.toArray(new String[CHAT_ROLES.size()]))
				.requestMatchers("/api/chat/**", "/api/chat").denyAll()
				.anyRequest().denyAll()
		);
	}

	/**
	 * Basic requests use the stateless chain above and do not need CSRF.
	 * A browser session does need it. Skip CSRF for anonymous requests so
	 * they reach the authentication entry point and receive 401, rather
	 * than being rejected as a CSRF failure with 403.
	 */
	private static boolean requiresBrowserCsrf(
		HttpServletRequest request
	) {
		if( !Set.of("POST", "PUT", "PATCH", "DELETE").contains(
			request.getMethod()
		) ) {
			return false;
		}
		Authentication authentication = SecurityContextHolder
			.getContext().getAuthentication();
		return authentication != null && authentication.isAuthenticated() &&
			!(authentication instanceof AnonymousAuthenticationToken);
	}

	private static boolean basicRequest(
		HttpServletRequest request
	) {
		String authorization = request.getHeader("Authorization");
		return authorization != null &&
			authorization.regionMatches(true, 0, "Basic ", 0, 6);
	}

	private static boolean protectedRequest(
		HttpServletRequest request
	) {
		String path = request.getRequestURI().substring(
			request.getContextPath().length()
		);
		for( String prefix : Set.of(
			"/api", "/load", "/refs", "/ask", "/import", "/scan"
		) ) {
			if( path.equals(prefix) || path.startsWith(prefix + "/") ) {
				return true;
			}
		}
		return false;
	}

	/** Browser login and the non-API application pages. */
	@Bean
	@Order(3)
	public SecurityFilterChain webSecurityFilterChain(
		HttpSecurity http
	) throws Exception {
		http
			.authorizeHttpRequests(
				authorize -> authorize
					.requestMatchers(
						"/", "/login", "/error", "/kbos/**", "/css/**",
						"/js/**", "/images/**", "/webjars/**"
					).permitAll()
					.anyRequest().authenticated()
			)
			.formLogin(Customizer.withDefaults())
			.httpBasic(Customizer.withDefaults());
		return http.build();
	}

}
