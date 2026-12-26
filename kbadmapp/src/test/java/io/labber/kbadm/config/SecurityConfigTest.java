//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Filter-chain tests for the authenticated chat API boundary. */
class SecurityConfigTest {

	private AnnotationConfigWebApplicationContext context;
	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		this.context = new AnnotationConfigWebApplicationContext();
		this.context.setServletContext(new MockServletContext());
		this.context.getEnvironment().getPropertySources().addFirst(
			new MapPropertySource(
				"security-test-users",
				Map.of(
					"kbadm.security.users[0].username", "alice",
					"kbadm.security.users[0].password", "{noop}password",
					"kbadm.security.users[0].organization", "ou-a",
					"kbadm.security.users[0].roles[0]", "chat_reader",
					"kbadm.security.users[0].knowledgebases[0]", "kb-a"
				)
			)
		);
		this.context.register(
			SecurityConfig.class, TestWebConfig.class, TestConfigLoaderConfig.class
		);
		this.context.refresh();
		this.mockMvc = MockMvcBuilders
			.webAppContextSetup(this.context)
			.apply(springSecurity())
			.build();
	}

	@AfterEach
	void tearDown() {
		if( this.context != null ) {
			this.context.close();
		}
	}

	@Test
	void unauthenticatedApiRequestsReceiveUnauthorized() throws Exception {
		this.mockMvc.perform(
			post("/api/chat/stream")
				.contentType("application/json")
				.content("{}")
		).andExpect(status().isUnauthorized());
	}

	@Test
	void browserSessionPostsRequireCsrf() throws Exception {
		this.mockMvc.perform(
			post("/api/chat/stream")
				.with(user("alice").roles("CHAT_READER"))
				.contentType("application/json")
				.content("{}")
		).andExpect(status().isForbidden());

		this.mockMvc.perform(
			post("/api/chat/stream")
				.with(user("alice").roles("CHAT_READER"))
				.with(csrf())
				.contentType("application/json")
				.content("{}")
		).andExpect(status().isOk());
	}

	@Test
	void basicAuthenticationIsStatelessAndDoesNotRequireCsrf()
		throws Exception {
		this.mockMvc.perform(
			post("/api/chat/stream")
				.with(httpBasic("alice", "password"))
				.contentType("application/json")
				.content("{}")
		).andExpect(status().isOk());
	}

	@Test
	void unmatchedProtectedApiRoutesAreDenied() throws Exception {
		this.mockMvc.perform(
			get("/api/not-a-route")
				.with(user("alice").roles("CHAT_READER"))
		).andExpect(status().isForbidden());

		this.mockMvc.perform(
			get("/api/not-a-route")
		).andExpect(status().isUnauthorized());
	}

	@Test
	void rejectsTheSameKbAssignedToDifferentOrgs() {
		ChatSecurityProperties properties = securityProperties(
			securityUser("alice", "ou-a", "kb-a"),
			securityUser("bob", "ou-b", "kb-a")
		);

		assertThrows(
			IllegalStateException.class,
			() -> new SecurityConfig().chatUserDetailsService(
				properties, configuredKbLoader()
			)
		);
	}

	@Test
	void rejectsCaseVariantKbAssignedToDifferentOrgs() {
		ChatSecurityProperties properties = securityProperties(
			securityUser("alice", "ou-a", "kb-a"),
			securityUser("bob", "ou-b", " KB-A ")
		);

		assertThrows(
			IllegalStateException.class,
			() -> new SecurityConfig().chatUserDetailsService(
				properties, configuredKbLoader()
			)
		);
	}

	@Test
	void allowsCaseVariantKbForUsersInOneOrg() {
		ChatSecurityProperties properties = securityProperties(
			securityUser("alice", "ou-a", "kb-a"),
			securityUser("bob", "ou-a", " KB-A ")
		);

		assertDoesNotThrow(
			() -> new SecurityConfig().chatUserDetailsService(
				properties, configuredKbLoader()
			)
		);
	}

	@Test
	void allowsTheSameKbForUsersInOneOrg() {
		ChatSecurityProperties properties = securityProperties(
			securityUser("alice", "ou-a", "kb-a"),
			securityUser("bob", "ou-a", "kb-a")
		);

		assertDoesNotThrow(
			() -> new SecurityConfig().chatUserDetailsService(
				properties, configuredKbLoader()
			)
		);
	}

	@Test
	void rejectsAnAssignedKbThatIsNotConfigured() {
		ChatSecurityProperties properties = securityProperties(
			securityUser("alice", "ou-a", "kb-unknown")
		);

		assertThrows(
			IllegalStateException.class,
			() -> new SecurityConfig().chatUserDetailsService(
				properties, configuredKbLoader()
			)
		);
	}

	@Test
	void rejectsAnAssignedKbWithAnIncompleteChain() {
		// The knowledgebase resolves, but its vector store does not.
		Config config = new Config();
		KnowledgebaseConfig knowledgebase = new KnowledgebaseConfig();
		knowledgebase.setName("kb-a");
		knowledgebase.setVectorstore("missing-store");
		config.setKnowledgebases(List.of(knowledgebase));
		ConfigLoader loader = new ConfigLoader() {
			@Override
			public Config loadConfig() {
				return config;
			}
		};

		ChatSecurityProperties properties = securityProperties(
			securityUser("alice", "ou-a", "kb-a")
		);

		assertThrows(
			IllegalStateException.class,
			() -> new SecurityConfig().chatUserDetailsService(
				properties, loader
			)
		);
	}

	/**
	 * A configuration loader serving an in-memory config in which the
	 * test knowledgebase "kb-a" resolves through the complete chain.
	 */
	private ConfigLoader configuredKbLoader() {
		return kbConfiguredLoader();
	}

	/** The shared in-memory config loader used by the test context. */
	static ConfigLoader kbConfiguredLoader() {
		Config config = new Config();

		KnowledgebaseConfig knowledgebase = new KnowledgebaseConfig();
		knowledgebase.setName("kb-a");
		knowledgebase.setVectorstore("store-a");

		VectorstoreConfig vectorstore = new VectorstoreConfig();
		vectorstore.setName("store-a");
		vectorstore.setDatasource("ds-a");
		vectorstore.setConfig(Map.of(
			"schemaName", "public",
			"vectorTableName", "vector_store"
		));

		DatasourceConfig datasource = new DatasourceConfig();
		datasource.setName("ds-a");
		datasource.setConfig(Map.of(
			"url", "jdbc:postgresql://localhost/test"
		));

		config.setKnowledgebases(List.of(knowledgebase));
		config.setVectorstores(List.of(vectorstore));
		config.setDatasources(List.of(datasource));

		return new ConfigLoader() {
			@Override
			public Config loadConfig() {
				return config;
			}
		};
	}

	/** Serves the in-memory config to the SecurityConfig bean. */
	@Configuration
	static class TestConfigLoaderConfig {

		@Bean
		ConfigLoader configLoader() {
			return SecurityConfigTest.kbConfiguredLoader();
		}

	}

	private ChatSecurityProperties securityProperties(
		ChatSecurityProperties.User... users
	) {
		ChatSecurityProperties properties = new ChatSecurityProperties();
		properties.setUsers(List.of(users));
		return properties;
	}

	private ChatSecurityProperties.User securityUser(
		String username,
		String organization,
		String knowledgebase
	) {
		ChatSecurityProperties.User user = new ChatSecurityProperties.User();
		user.setUsername(username);
		user.setPassword("{noop}password");
		user.setOrganization(organization);
		user.setRoles(List.of("chat_reader"));
		user.setKnowledgebases(List.of(knowledgebase));
		return user;
	}

	@Configuration
	@EnableWebMvc
	static class TestWebConfig {

		@Bean
		TestController testController() {
			return new TestController();
		}

	}

	@RestController
	static class TestController {

		@PostMapping("/api/chat/stream")
		String chat() {
			return "ok";
		}

	}

}
