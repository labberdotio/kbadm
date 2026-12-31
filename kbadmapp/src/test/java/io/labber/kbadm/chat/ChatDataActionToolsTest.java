//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.labber.kbadm.config.ChatSecurity;
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.DataActionConfig;
import io.labber.kbadm.config.DataActionFieldConfig;
import io.labber.kbadm.config.DataActionTableConfig;
import io.labber.kbadm.data.DataActionContext;
import io.labber.kbadm.data.DataActionPlan;
import io.labber.kbadm.data.DataActionResult;
import io.labber.kbadm.data.DataActionRegistry;
import io.labber.kbadm.data.DataActionService;
import io.labber.kbadm.data.DataActionWriteRequest;

/**
 * The chat decoration layer: tools appear exactly for the discovered,
 * enabled, granted actions, carrying the configured name, description,
 * and input schema — no action-specific code lives here.
 */
class ChatDataActionToolsTest {

	private static final String READ_ID = "kwh-readings.read";
	private static final String WRITE_ID = "kwh-readings.apply";
	private static final String KNOWLEDGEBASE = "kbzero";

	private DataActionService dataActionService;
	private ChatDataActionTools tools;

	@BeforeEach
	void setUp() throws Exception {
		this.dataActionService = mock(DataActionService.class);
		ConfigLoader loader = mock(ConfigLoader.class);
		when(loader.loadConfig()).thenReturn(config());
		DataActionRegistry registry = new DataActionRegistry(loader);
		this.tools = new ChatDataActionTools(
			registry,
			this.dataActionService,
			// requireChat is never exercised here, so the organization
			// check's config loader is unused; an empty config keeps it
			// inert.
			new ChatAccessService(
				"kb-default",
				new ConfigLoader() {
					@Override
					public Config loadConfig() {
						return new Config();
					}
				}
			)
		);
	}

	private static Config config() {
		Config config = new Config();
		config.setDataActions(List.of(
			action(
				READ_ID, "kwh_readings_read",
				"Read the readings of one document.",
				DataActionRegistry.OPERATION_READ
			),
			action(
				WRITE_ID, "kwh_readings_plan",
				"Plan a readings change.",
				DataActionRegistry.OPERATION_WRITE
			)
		));
		return config;
	}

	private static DataActionConfig action(
		String id,
		String toolName,
		String description,
		String operation
	) {
		DataActionTableConfig table = new DataActionTableConfig();
		table.setSchema("public");
		table.setName("kbzero_kwh_readings_test");
		table.setKeyColumns(
			List.of("client_id", "building_id", "meter_id", "read_time")
		);
		Map<String, Object> fixed = new LinkedHashMap<String, Object>();
		fixed.put("client_id", 1);
		fixed.put("building_id", 1);
		table.setFixedValues(fixed);
		List<DataActionFieldConfig> fields = new ArrayList<>();
		fields.add(field(
			"meterId", "meter_id", DataActionFieldConfig.TYPE_INTEGER,
			DataActionFieldConfig.ROLE_KEY, false
		));
		fields.add(field(
			"readTime", "read_time", DataActionFieldConfig.TYPE_DATETIME,
			DataActionFieldConfig.ROLE_KEY, false
		));
		fields.add(field(
			"kwh", "kwh", DataActionFieldConfig.TYPE_NUMBER,
			DataActionFieldConfig.ROLE_VALUE, false
		));
		fields.add(field(
			"reading", "reading", DataActionFieldConfig.TYPE_NUMBER,
			DataActionFieldConfig.ROLE_VALUE, true
		));
		DataActionFieldConfig document = field(
			"sourceDocumentId", "source_document_id",
			DataActionFieldConfig.TYPE_UUID,
			DataActionFieldConfig.ROLE_PROVENANCE, false
		);
		document.setProvenance(
			DataActionFieldConfig.PROVENANCE_DOCUMENT_ID
		);
		fields.add(document);
		DataActionFieldConfig name = field(
			"sourceName", "source_name", DataActionFieldConfig.TYPE_STRING,
			DataActionFieldConfig.ROLE_PROVENANCE, false
		);
		name.setProvenance(
			DataActionFieldConfig.PROVENANCE_DOCUMENT_NAME
		);
		fields.add(name);
		table.setFields(fields);
		table.setVersionColumn("updated_at");

		DataActionConfig action = new DataActionConfig();
		action.setId(id);
		action.setToolName(toolName);
		action.setDescription(description);
		action.setKnowledgebase(KNOWLEDGEBASE);
		action.setEnabled(true);
		action.setOperation(operation);
		action.setTable(table);
		return action;
	}

	private static DataActionFieldConfig field(
		String name,
		String column,
		String type,
		String role,
		boolean optional
	) {
		DataActionFieldConfig field = new DataActionFieldConfig();
		field.setName(name);
		field.setColumn(column);
		field.setType(type);
		field.setRole(role);
		field.setOptional(optional);
		return field;
	}

	private static ChatContext context(
		String... extraAuthorities
	) {
		List<String> authorities = new ArrayList<String>(List.of(
			ChatSecurity.ROLE_CHAT_READER,
			ChatSecurity.KNOWLEDGEBASE_PREFIX + KNOWLEDGEBASE
		));
		authorities.addAll(List.of(extraAuthorities));
		return new ChatContext(
			"alice", "ou-a", KNOWLEDGEBASE, Set.copyOf(authorities)
		);
	}

	@Test
	void grantedActionsDecorateTheChatWithTheirConfiguredSurface() {
		ChatContext full = context(
			ChatSecurity.ROLE_DATA_WRITER,
			ChatSecurity.ACTION_PREFIX + READ_ID,
			ChatSecurity.ACTION_PREFIX + WRITE_ID
		);

		List<org.springframework.ai.tool.ToolCallback> callbacks =
			this.tools.callbacks(
				full, UUID.randomUUID().toString(), event -> { }
			);

		assertEquals(2, callbacks.size());

		org.springframework.ai.tool.definition.ToolDefinition read =
			callbacks.get(0).getToolDefinition();
		assertEquals("kwh_readings_read", read.name());
		assertEquals("Read the readings of one document.", read.description());
		assertTrue(read.inputSchema().contains("sourceDocumentId"));

		org.springframework.ai.tool.definition.ToolDefinition plan =
			callbacks.get(1).getToolDefinition();
		assertEquals("kwh_readings_plan", plan.name());
		assertEquals("Plan a readings change.", plan.description());
		// The write tool's schema is derived from the configured
		// fields, not from code in this class.
		assertTrue(plan.inputSchema().contains("\"meterId\""));
		assertTrue(plan.inputSchema().contains("\"rows\""));
		assertTrue(!plan.inputSchema().contains("client_id"));
	}

	@Test
	void ungrantedActionsDoNotDecorateTheChat() {
		ChatContext readerOnly = context(
			ChatSecurity.ACTION_PREFIX + READ_ID
		);

		List<org.springframework.ai.tool.ToolCallback> callbacks =
			this.tools.callbacks(
				readerOnly, UUID.randomUUID().toString(), event -> { }
			);

		assertEquals(1, callbacks.size());
		assertEquals("kwh_readings_read", callbacks.get(0)
			.getToolDefinition().name());
	}

	@Test
	void grantsArePerAction() {
		// The write role implies read access, but a tool appears only
		// for the actions actually granted: the plan tool shows, the
		// read tool does not.
		ChatContext writeGrantOnly = new ChatContext(
			"alice", "ou-a", KNOWLEDGEBASE, Set.of(
				ChatSecurity.ROLE_DATA_WRITER,
				ChatSecurity.KNOWLEDGEBASE_PREFIX + KNOWLEDGEBASE,
				ChatSecurity.ACTION_PREFIX + WRITE_ID
			)
		);

		List<org.springframework.ai.tool.ToolCallback> callbacks =
			this.tools.callbacks(
				writeGrantOnly, UUID.randomUUID().toString(), event -> { }
			);

		assertEquals(1, callbacks.size());
		assertEquals("kwh_readings_plan", callbacks.get(0)
			.getToolDefinition().name());
	}

	@Test
	void confirmationDispatchesToThePlansOwnAction() {
		DataActionResult expected = new DataActionResult(
			"plan-1", WRITE_ID, 1, List.of()
		);
		when(this.dataActionService.apply(eq("plan-1"), any(DataActionContext.class)))
			.thenReturn(expected);

		ChatContext full = context(
			ChatSecurity.ROLE_DATA_WRITER,
			ChatSecurity.ACTION_PREFIX + READ_ID,
			ChatSecurity.ACTION_PREFIX + WRITE_ID
		);
		String conversationId = UUID.randomUUID().toString();

		DataActionResult result = this.tools.confirm(
			full, conversationId, "plan-1"
		);

		assertEquals(expected, result);
		ArgumentCaptor<DataActionContext> captor =
			ArgumentCaptor.forClass(DataActionContext.class);
		verify(this.dataActionService).apply(eq("plan-1"), captor.capture());
		DataActionContext used = captor.getValue();
		assertEquals("alice", used.principal());
		assertEquals("ou-a", used.organization());
		assertEquals(KNOWLEDGEBASE, used.knowledgebase());
		assertEquals(conversationId, used.conversationId());
		// The confirmation context carries the principal's grants so
		// the executor can re-check the plan's exact action grant.
		assertTrue(used.allows(READ_ID));
		assertTrue(used.allows(WRITE_ID));
	}

	@Test
	void confirmationWithoutWriteCapabilityIsDenied() {
		ChatContext readerOnly = context(
			ChatSecurity.ACTION_PREFIX + READ_ID
		);

		org.junit.jupiter.api.Assertions.assertThrows(
			org.springframework.security.access.AccessDeniedException.class,
			() -> this.tools.confirm(
				readerOnly, UUID.randomUUID().toString(), "plan-1"
			)
		);
	}

	@Test
	void planEventsSerializeJavaTimeValuesAsIsoStrings() {
		// The plan carries an Instant and coerced field values that may
		// include a LocalDateTime; the wire event must serialize them.
		// A plain Gson reflects over java.time fields and fails on
		// Java 17+, so the events go through the WireJson adapters.
		UUID documentId = UUID.randomUUID();
		Instant expiresAt = Instant.now().plusSeconds(600);
		Map<String, Object> values = new LinkedHashMap<String, Object>();
		values.put("readTime", LocalDateTime.of(2026, 12, 26, 10, 0));
		values.put("kwh", 15.5);
		DataActionPlan plan = new DataActionPlan(
			"plan-1", WRITE_ID, documentId, "doc.pdf", expiresAt,
			List.of(new DataActionPlan.Change("INSERT", values, null))
		);
		when(this.dataActionService.plan(
			any(DataActionWriteRequest.class), eq(WRITE_ID),
			any(DataActionContext.class)
		)).thenReturn(plan);

		ChatContext full = context(
			ChatSecurity.ROLE_DATA_WRITER,
			ChatSecurity.ACTION_PREFIX + READ_ID,
			ChatSecurity.ACTION_PREFIX + WRITE_ID
		);
		List<ChatActionEvent> events = new ArrayList<ChatActionEvent>();
		List<org.springframework.ai.tool.ToolCallback> callbacks =
			this.tools.callbacks(
				full, UUID.randomUUID().toString(), events::add
			);
		String input = "{\"sourceDocumentId\":\"" + documentId
			+ "\",\"rows\":[{\"meterId\":2,"
			+ "\"readTime\":\"2026-12-26T10:00:00\",\"kwh\":15.5}]}";

		callbacks.get(1).call(input);

		assertEquals(1, events.size());
		assertEquals("data-plan", events.get(0).event());
		String content = events.get(0).content();
		assertTrue(content.contains("\"planId\":\"plan-1\""));
		assertTrue(
			content.contains("\"expiresAt\":\"" + expiresAt + "\"")
		);
		assertTrue(
			content.contains("\"readTime\":\"2026-12-26T10:00\"")
		);
		assertTrue(content.contains("\"kwh\":15.5"));
	}

}