//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.DataActionConfig;
import io.labber.kbadm.config.DataActionFieldConfig;
import io.labber.kbadm.config.DataActionTableConfig;

/**
 * The configuration-driven action discovery: an action decorates the
 * chat exactly when config.json declares it, enables it, and its tool
 * metadata is complete; the write tool's input schema is derived from
 * the action's table mapping, never from code.
 */
class DataActionRegistryTest {

	private static final String READ_ID = "kwh-readings.read";
	private static final String WRITE_ID = "kwh-readings.apply";

	private DataActionRegistry registry(
		DataActionConfig... actions
	) throws Exception {
		Config config = new Config();
		config.setDataActions(List.of(actions));
		ConfigLoader loader = mock(ConfigLoader.class);
		when(loader.loadConfig()).thenReturn(config);
		return new DataActionRegistry(loader);
	}

	private static DataActionTableConfig table() {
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
			DataActionFieldConfig.ROLE_KEY, false, null,
			"The meter's identifier."
		));
		fields.add(field(
			"readTime", "read_time", DataActionFieldConfig.TYPE_DATETIME,
			DataActionFieldConfig.ROLE_KEY, false, null, null
		));
		fields.add(field(
			"kwh", "kwh", DataActionFieldConfig.TYPE_NUMBER,
			DataActionFieldConfig.ROLE_VALUE, false, 0.0, null
		));
		fields.add(field(
			"reading", "reading", DataActionFieldConfig.TYPE_NUMBER,
			DataActionFieldConfig.ROLE_VALUE, true, null, null
		));
		DataActionFieldConfig document = field(
			"sourceDocumentId", "source_document_id",
			DataActionFieldConfig.TYPE_UUID,
			DataActionFieldConfig.ROLE_PROVENANCE, false, null, null
		);
		document.setProvenance(
			DataActionFieldConfig.PROVENANCE_DOCUMENT_ID
		);
		fields.add(document);
		DataActionFieldConfig name = field(
			"sourceName", "source_name", DataActionFieldConfig.TYPE_STRING,
			DataActionFieldConfig.ROLE_PROVENANCE, false, null, null
		);
		name.setProvenance(
			DataActionFieldConfig.PROVENANCE_DOCUMENT_NAME
		);
		fields.add(name);
		table.setFields(fields);
		table.setVersionColumn("updated_at");
		return table;
	}

	private static DataActionFieldConfig field(
		String name,
		String column,
		String type,
		String role,
		boolean optional,
		Double minimum,
		String description
	) {
		DataActionFieldConfig field = new DataActionFieldConfig();
		field.setName(name);
		field.setColumn(column);
		field.setType(type);
		field.setRole(role);
		field.setOptional(optional);
		field.setMinimum(minimum);
		field.setDescription(description);
		return field;
	}

	private static DataActionConfig action(
		String id,
		String operation,
		boolean enabled
	) {
		DataActionConfig action = new DataActionConfig();
		action.setId(id);
		action.setOperation(operation);
		action.setEnabled(enabled);
		action.setKnowledgebase("kbzero");
		// No explicit tool name: the registry derives the default
		// from the id.
		action.setDescription("Description of " + id + ".");
		action.setTable(table());
		return action;
	}

	/** The packaged configuration's two actions, valid and enabled. */
	private static DataActionConfig[] validPair() {
		return new DataActionConfig[] {
			action(READ_ID, DataActionRegistry.OPERATION_READ, true),
			action(WRITE_ID, DataActionRegistry.OPERATION_WRITE, true)
		};
	}

	@Test
	void enabledActionsWithCompleteMetadataAreDiscovered() throws Exception {
		DataActionRegistry registry = this.registry(validPair());

		List<DataActionConfig> discovered = registry.discover();

		assertEquals(2, discovered.size());
		assertEquals(READ_ID, discovered.get(0).getId());
		assertEquals(WRITE_ID, discovered.get(1).getId());
	}

	@Test
	void disabledActionsAreNotDiscovered() throws Exception {
		DataActionConfig disabled = action(READ_ID, DataActionRegistry.OPERATION_READ, false);
		DataActionRegistry registry = this.registry(disabled);

		assertTrue(registry.discover().isEmpty());
		assertThrows(
			IllegalStateException.class,
			() -> registry.require(READ_ID)
		);
	}

	@Test
	void actionsWithoutADescriptionAreSkipped() throws Exception {
		DataActionConfig noDescription = action(READ_ID, DataActionRegistry.OPERATION_READ, true);
		noDescription.setDescription(" ");
		DataActionRegistry registry = this.registry(noDescription);

		assertTrue(registry.discover().isEmpty());
	}

	@Test
	void actionsWithADuplicateToolNameAreSkipped() throws Exception {
		DataActionConfig first = action(READ_ID, DataActionRegistry.OPERATION_READ, true);
		// The first action's derived default name is
		// "kwh_readings_read"; the second claims it explicitly.
		first.setToolName(null);
		DataActionConfig second = action("other-read", DataActionRegistry.OPERATION_READ, true);
		second.setToolName("kwh_readings_read");
		DataActionRegistry registry = this.registry(first, second);

		// The duplicate is unusable and skipped; the first still
		// decorates the chat.
		List<DataActionConfig> discovered = registry.discover();
		assertEquals(1, discovered.size());
		assertEquals(READ_ID, discovered.get(0).getId());
	}

	@Test
	void unknownActionsAreRejected() throws Exception {
		DataActionRegistry registry = this.registry(validPair());

		assertThrows(
			IllegalStateException.class,
			() -> registry.require("no-such-action")
		);
	}

	@Test
	void requireReturnsTheEnabledValidAction() throws Exception {
		DataActionRegistry registry = this.registry(validPair());

		DataActionConfig required = registry.require(READ_ID);

		assertEquals(READ_ID, required.getId());
		assertEquals("kwh_readings_read", registry.toolName(required));
	}

	@Test
	void theDefaultToolNameComesFromTheId() throws Exception {
		DataActionConfig noToolName = action(READ_ID, DataActionRegistry.OPERATION_READ, true);
		noToolName.setToolName(null);
		DataActionRegistry registry = this.registry(noToolName);

		assertEquals(
			"kwh_readings_read",
			registry.toolName(registry.require(READ_ID))
		);
	}

	@Test
	void theReadSchemaCarriesOnlyTheDocumentId() throws Exception {
		DataActionRegistry registry = this.registry(validPair());

		String schema = registry.readInputSchema();

		assertTrue(schema.contains("\"sourceDocumentId\""));
		assertTrue(schema.contains("\"required\""));
		assertTrue(!schema.contains("meterId"));
	}

	@Test
	void theWriteSchemaIsDerivedFromTheConfiguredFields() throws Exception {
		DataActionRegistry registry = this.registry(validPair());
		DataActionConfig write = registry.require(WRITE_ID);

		String schema = registry.writeInputSchema(write);

		// The non-fixed key fields and the value fields appear...
		assertTrue(schema.contains("\"meterId\""));
		assertTrue(schema.contains("\"readTime\""));
		assertTrue(schema.contains("\"kwh\""));
		assertTrue(schema.contains("\"reading\""));
		// ...server-fixed keys and provenance never do...
		assertTrue(!schema.contains("client_id"));
		assertTrue(!schema.contains("building_id"));
		assertTrue(!schema.contains("source_name"));
		// ...the field descriptions and the numeric bound come from
		// the configuration...
		assertTrue(schema.contains("The meter's identifier."));
		assertTrue(schema.contains("\"minimum\":0.0"));
		// ...and the request shape matches the executor's input: the
		// rows carry the required key and value fields, the request
		// carries the document id and the rows.
		assertTrue(
			schema.contains(
				"\"required\":[\"meterId\",\"readTime\",\"kwh\"]"
			)
		);
		assertTrue(
			schema.contains(
				"\"required\":[\"sourceDocumentId\",\"rows\"]"
			)
		);
		assertTrue(schema.contains("\"rows\""));
	}

	@Test
	void anActionWithoutATableIsSkipped() throws Exception {
		DataActionConfig noTable = action(READ_ID, DataActionRegistry.OPERATION_READ, true);
		noTable.setTable(null);
		DataActionRegistry registry = this.registry(noTable);

		assertTrue(registry.discover().isEmpty());
		assertThrows(
			IllegalStateException.class,
			() -> registry.require(READ_ID)
		);
	}

}