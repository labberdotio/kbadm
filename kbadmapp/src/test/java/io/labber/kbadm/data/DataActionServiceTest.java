//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.DataActionConfig;
import io.labber.kbadm.config.DataActionFieldConfig;
import io.labber.kbadm.config.DataActionTableConfig;

class DataActionServiceTest {

	// Action ids as they exist in the server configuration; the
	// executor no longer hardcodes them.
	private static final String READ_ACTION = "kwh-readings.read";
	private static final String WRITE_ACTION = "kwh-readings.apply";

	private ConfigLoader configLoader;
	private DataActionService service;
	private DataActionContext context;

	@BeforeEach
	void setUp() {
		this.configLoader = mock(ConfigLoader.class);
		this.service = new DataActionService(this.configLoader);
		this.context = new DataActionContext(
			"principal", "organization", "knowledgebase", "conversation",
			Set.of(
				READ_ACTION,
				WRITE_ACTION
			)
		);
	}

	@Test
	void planRequiresSourceDocument() {
		DataActionWriteRequest invalid = new DataActionWriteRequest(
			null, List.of(row(1, "2026-12-24T10:00:00", 12.5, 100.0))
		);
		IllegalArgumentException exception = assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				invalid, WRITE_ACTION, this.context
			)
		);
		assertEquals("sourceDocumentId is required.", exception.getMessage());
		verifyNoInteractions(this.configLoader);
	}

	@Test
	void planRequiresAtLeastOneRow() {
		DataActionWriteRequest request = new DataActionWriteRequest(
			UUID.randomUUID(), List.of()
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
		verifyNoInteractions(this.configLoader);
	}

	@Test
	void planRejectsNegativeKwh() throws Exception {
		this.configured();
		DataActionWriteRequest request = this.request(
			row(1, "2026-12-24T10:00:00", -1.0, 100.0)
		);
		IllegalArgumentException exception = assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
		assertEquals("Field kwh must be at least 0.0.", exception.getMessage());
	}

	@Test
	void planRejectsOffsetTimestamp() throws Exception {
		this.configured();
		DataActionWriteRequest request = this.request(
			row(1, "2026-12-24T10:00:00Z", 12.5, 100.0)
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
	}

	@Test
	void planRejectsWrongFieldType() throws Exception {
		this.configured();
		Map<String, Object> wrong = new LinkedHashMap<String, Object>();
		wrong.put("meterId", "not-a-number");
		wrong.put("readTime", "2026-12-24T10:00:00");
		wrong.put("kwh", 12.5);
		DataActionWriteRequest request = new DataActionWriteRequest(
			UUID.randomUUID(), List.of(wrong)
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
	}

	@Test
	void planRejectsUnknownFields() throws Exception {
		this.configured();
		Map<String, Object> sneaky = row(1, "2026-12-24T10:00:00", 12.5, 100.0);
		sneaky.put("organization_id", 999);
		DataActionWriteRequest request = new DataActionWriteRequest(
			UUID.randomUUID(), List.of(sneaky)
		);
		IllegalArgumentException exception = assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
		assertEquals("Unknown field in row: organization_id", exception.getMessage());
	}

	@Test
	void planRejectsMissingRequiredField() throws Exception {
		this.configured();
		Map<String, Object> missing = row(1, "2026-12-24T10:00:00", 12.5, 100.0);
		missing.remove("kwh");
		DataActionWriteRequest request = new DataActionWriteRequest(
			UUID.randomUUID(), List.of(missing)
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
	}

	@Test
	void planAcceptsAbsentOptionalField() throws Exception {
		// The optional value field may be absent; the failure below is
		// the database step, not the field validation.
		this.configured();
		Map<String, Object> withoutOptional =
			row(1, "2026-12-24T10:00:00", 12.5, null);
		withoutOptional.remove("reading");
		DataActionWriteRequest request = new DataActionWriteRequest(
			UUID.randomUUID(), List.of(withoutOptional)
		);
		// No database in this test: the run must get past validation
		// and fail while building the target.
		assertThrows(
			IllegalStateException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
	}

	@Test
	void planRejectsDuplicateNaturalKeys() throws Exception {
		this.configured();
		Map<String, Object> reading =
			row(1, "2026-12-24T10:00:00", 12.5, 100.0);
		DataActionWriteRequest request = new DataActionWriteRequest(
			UUID.randomUUID(), List.of(reading, reading)
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
	}

	@Test
	void planRejectsSubMicrosecondDuplicateNaturalKeys() throws Exception {
		this.configured();
		Map<String, Object> first =
			row(1, "2026-12-24T10:00:00.123456789", 12.5, 100.0);
		Map<String, Object> second =
			row(1, "2026-12-24T10:00:00.123456001", 13.5, 101.0);
		DataActionWriteRequest request = new DataActionWriteRequest(
			UUID.randomUUID(), List.of(first, second)
		);
		assertThrows(
			IllegalArgumentException.class,
			() -> this.service.plan(
				request, WRITE_ACTION, this.context
			)
		);
	}

	@Test
	void planRequiresTheActionsGrant() {
		assertThrows(
			AccessDeniedException.class,
			() -> this.service.plan(
				this.request(
					row(1, "2026-12-24T10:00:00", 12.5, 100.0)
				),
				WRITE_ACTION, this.readerOnlyContext()
			)
		);
		verifyNoInteractions(this.configLoader);
	}

	@Test
	void readRequiresSourceDocument() {
		assertThrows(
			IllegalArgumentException.class,
			() -> this.service.read(
				new DataActionReadRequest(null),
				READ_ACTION, this.context
			)
		);
		verifyNoInteractions(this.configLoader);
	}

	@Test
	void readRequiresTheActionsGrant() {
		assertThrows(
			AccessDeniedException.class,
			() -> this.service.read(
				new DataActionReadRequest(UUID.randomUUID()),
				READ_ACTION, this.writeOnlyContext()
			)
		);
		verifyNoInteractions(this.configLoader);
	}

	@Test
	void applyRequiresPlanId() {
		assertThrows(
			IllegalArgumentException.class,
			() -> this.service.apply(" ", this.context)
		);
		verifyNoInteractions(this.configLoader);
	}

	@Test
	void applyOfAnUnknownPlanFailsClosed() {
		assertThrows(
			DataActionConflictException.class,
			() -> this.service.apply(
				UUID.randomUUID().toString(), this.context
			)
		);
	}

	/** Serve the configured write action so field validation can run. */
	private void configured() throws Exception {
		Config config = new Config();
		config.setDataActions(List.of(this.writeAction()));
		when(this.configLoader.loadConfig()).thenReturn(config);
	}

	private DataActionConfig writeAction() {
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
		fields.add(field("meterId", "meter_id", "integer", "key", false, null));
		fields.add(field("readTime", "read_time", "datetime", "key", false, null));
		fields.add(field("kwh", "kwh", "number", "value", false, 0.0));
		fields.add(field("reading", "reading", "number", "value", true, null));
		DataActionFieldConfig document =
			field("sourceDocumentId", "source_document_id", "uuid", "provenance", false, null);
		document.setProvenance("documentId");
		fields.add(document);
		DataActionFieldConfig name =
			field("sourceName", "source_name", "string", "provenance", false, null);
		name.setProvenance("documentName");
		fields.add(name);
		table.setFields(fields);
		table.setVersionColumn("updated_at");

		DataActionConfig action = new DataActionConfig();
		action.setId(WRITE_ACTION);
		action.setKnowledgebase("kb");
		action.setEnabled(true);
		action.setOperation("upsert");
		action.setTable(table);
		return action;
	}

	private static DataActionFieldConfig field(
		String name,
		String column,
		String type,
		String role,
		boolean optional,
		Double minimum
	) {
		DataActionFieldConfig field = new DataActionFieldConfig();
		field.setName(name);
		field.setColumn(column);
		field.setType(type);
		field.setRole(role);
		field.setOptional(optional);
		field.setMinimum(minimum);
		return field;
	}

	private static Map<String, Object> row(
		Object meterId,
		Object readTime,
		Object kwh,
		Object reading
	) {
		Map<String, Object> row = new LinkedHashMap<String, Object>();
		row.put("meterId", meterId);
		row.put("readTime", readTime);
		row.put("kwh", kwh);
		row.put("reading", reading);
		return row;
	}

	private DataActionWriteRequest request(
		Map<String, Object>... rows
	) {
		return new DataActionWriteRequest(
			UUID.randomUUID(), List.of(rows)
		);
	}

	private DataActionContext readerOnlyContext() {
		return new DataActionContext(
			"principal", "organization", "knowledgebase", "conversation",
			Set.of(READ_ACTION)
		);
	}

	private DataActionContext writeOnlyContext() {
		return new DataActionContext(
			"principal", "organization", "knowledgebase", "conversation",
			Set.of(WRITE_ACTION)
		);
	}

}