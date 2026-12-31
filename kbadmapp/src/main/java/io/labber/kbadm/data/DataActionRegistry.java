//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.google.gson.Gson;

import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.DataActionConfig;
import io.labber.kbadm.config.DataActionFieldConfig;
import io.labber.kbadm.config.DataActionTableConfig;

/**
 * Discovers the fixed data actions from the server configuration and
 * derives their chat-tool surface from it: the tool name and
 * description an action exposes, and the input schema the model sees.
 * No action is registered in code; an action exists for the chat
 * exactly when {@code config.json} declares it, enables it, and its
 * metadata is complete.
 *
 * <p>Discovery is deliberately forgiving about the rest of the
 * configuration: an action whose metadata is invalid is skipped with a
 * warning rather than taking the chat down, because an invalid action
 * can never execute anyway. The invocation path ({@link
 * DataActionService}) validates the action and its table again,
 * strictly, when it is about to run — skipping here fails closed at
 * execution, not at discovery.</p>
 */
@Component
public class DataActionRegistry {

	public static final String OPERATION_READ = "read";
	public static final String OPERATION_WRITE = "upsert";

	/** An action id is a business operation name, never SQL. */
	private static final Pattern ACTION_ID = Pattern.compile(
		"[A-Za-z0-9][A-Za-z0-9._-]*"
	);

	/** A chat-tool name must be a portable function name. */
	private static final Pattern TOOL_NAME = Pattern.compile(
		"[A-Za-z_][A-Za-z0-9_]*"
	);

	// HTML escaping is off: the schemas are consumed by tool callers
	// and the escaped forms would only obfuscate the field text.
	private static final Gson GSON = new com.google.gson.GsonBuilder()
		.disableHtmlEscaping()
		.create();
	private static final Logger logger =
		LoggerFactory.getLogger(DataActionRegistry.class);

	private final ConfigLoader configLoader;

	@Autowired
	public DataActionRegistry(
		ConfigLoader configLoader
	) {
		this.configLoader = configLoader;
	}

	/**
	 * The actions that may decorate a chat: enabled, with complete and
	 * consistent tool metadata, in configuration order. An action
	 * whose metadata is invalid is skipped with a warning; the
	 * remaining actions still decorate the chat.
	 *
	 * @return the discoverable actions
	 */
	public List<DataActionConfig> discover() {
		List<DataActionConfig> discovered = new ArrayList<DataActionConfig>();
		for( DataActionConfig action : this.configured() ) {
			if( !action.isEnabled() ) {
				// A disabled action exists in the configuration but
				// never decorates a chat.
				continue;
			}
			List<String> problems = this.problems(action, discovered);
			if( problems.isEmpty() ) {
				discovered.add(action);
			} else {
				logger.warn(
					"Skipping data action '{}' with invalid metadata: {}",
					action.getId(), String.join("; ", problems)
				);
			}
		}
		return discovered;
	}

	/**
	 * One enabled action by its id, with the metadata validation
	 * applied. Used wherever an invocation needs the action's
	 * configuration rather than merely its execution.
	 *
	 * @param actionId the action id
	 * @return the configured action
	 * @throws IllegalStateException when the action is unknown,
	 * disabled, or invalid
	 */
	public DataActionConfig require(
		String actionId
	) {
		List<DataActionConfig> all = this.configured();
		DataActionConfig match = null;
		for( DataActionConfig candidate : all ) {
			if( actionId != null && actionId.equals(candidate.getId()) ) {
				if( match != null ) {
					throw new IllegalStateException(
						"Duplicate data-action id: " + actionId
					);
				}
				match = candidate;
			}
		}
		if( match == null ) {
			throw new IllegalStateException(
				"Data action '" + actionId + "' is not configured."
			);
		}
		if( !match.isEnabled() ) {
			throw new IllegalStateException(
				"Data action '" + actionId + "' is disabled."
			);
		}
		List<DataActionConfig> others = new ArrayList<DataActionConfig>(all);
		others.remove(match);
		List<String> problems = this.problems(match, others);
		if( !problems.isEmpty() ) {
			throw new IllegalStateException(
				"Data action '" + actionId + "' has invalid metadata: " +
				String.join("; ", problems)
			);
		}
		return match;
	}

	/**
	 * The tool name an action exposes: the configured one when it is
	 * valid, otherwise the id with the characters a tool name does not
	 * allow turned into underscores. The caller has already validated
	 * the action.
	 *
	 * @param action the validated action
	 * @return the tool name
	 */
	public String toolName(
		DataActionConfig action
	) {
		if( (action.getToolName() != null) &&
			!action.getToolName().trim().isEmpty() ) {
			return action.getToolName().trim();
		}
		return action.getId()
			.replace('.', '_')
			.replace('-', '_');
	}

	/**
	 * The input schema of a read action's tool: the single
	 * server-generated document id. The schema is the same for every
	 * read action because the document UUID is the ownership key of
	 * the reviewed executor.
	 *
	 * @return the JSON schema
	 */
	public String readInputSchema() {
		Map<String, Object> documentId = new LinkedHashMap<String, Object>();
		documentId.put("type", "string");
		documentId.put("format", "uuid");
		documentId.put(
			"description",
			"The server-generated source document id to read."
		);

		Map<String, Object> properties = new LinkedHashMap<String, Object>();
		properties.put("sourceDocumentId", documentId);

		Map<String, Object> schema = objectSchema(
			properties, List.of("sourceDocumentId")
		);
		return GSON.toJson(schema);
	}

	/**
	 * The input schema of a write action's tool, derived from the
	 * action's configured fields: one row carries the key fields that
	 * are not server-fixed plus every value field, each with its
	 * configured type, bounds, and description. Provenance fields are
	 * stamped by the server and never appear in the schema.
	 *
	 * @param action the validated write action
	 * @return the JSON schema
	 */
	public String writeInputSchema(
		DataActionConfig action
	) {
		DataActionTableConfig table = action.getTable();

		Map<String, Object> rowProperties = new LinkedHashMap<String, Object>();
		List<String> rowRequired = new ArrayList<String>();
		for( DataActionFieldConfig field : table.getFields() ) {
			String role = field.getRole();
			if( DataActionFieldConfig.ROLE_PROVENANCE.equals(role) ) {
				// Provenance is stamped by the server.
				continue;
			}
			if( DataActionFieldConfig.ROLE_KEY.equals(role) &&
				table.getFixedValues().containsKey(field.getColumn()) ) {
				// Server-fixed key values are never model input.
				continue;
			}
			rowProperties.put(field.getName(), fieldSchema(field));
			if( !field.isOptional() ) {
				rowRequired.add(field.getName());
			}
		}

		Map<String, Object> row = objectSchema(rowProperties, rowRequired);
		Map<String, Object> rows = new LinkedHashMap<String, Object>();
		rows.put("type", "array");
		rows.put(
			"description",
			"The rows for this document, in any order."
		);
		rows.put("items", row);

		Map<String, Object> properties = new LinkedHashMap<String, Object>();
		properties.put("sourceDocumentId", this.documentIdSchema());
		properties.put("rows", rows);

		Map<String, Object> schema = objectSchema(
			properties, List.of("sourceDocumentId", "rows")
		);
		return GSON.toJson(schema);
	}

	private Map<String, Object> documentIdSchema() {
		Map<String, Object> documentId = new LinkedHashMap<String, Object>();
		documentId.put("type", "string");
		documentId.put("format", "uuid");
		documentId.put(
			"description",
			"The server-generated source document id the rows belong to."
		);
		return documentId;
	}

	/** The JSON schema of one configured field. */
	private Map<String, Object> fieldSchema(
		DataActionFieldConfig field
	) {
		Map<String, Object> schema = new LinkedHashMap<String, Object>();
		String type = field.getType();
		if( DataActionFieldConfig.TYPE_INTEGER.equals(type) ) {
			schema.put("type", "integer");
		} else if( DataActionFieldConfig.TYPE_NUMBER.equals(type) ) {
			schema.put("type", "number");
		} else if( DataActionFieldConfig.TYPE_STRING.equals(type) ) {
			schema.put("type", "string");
		} else if( DataActionFieldConfig.TYPE_DATETIME.equals(type) ) {
			schema.put("type", "string");
			schema.put(
				"description",
				"An ISO local date-time without an offset."
			);
		} else if( DataActionFieldConfig.TYPE_BOOLEAN.equals(type) ) {
			schema.put("type", "boolean");
		} else if( DataActionFieldConfig.TYPE_UUID.equals(type) ) {
			schema.put("type", "string");
			schema.put("format", "uuid");
		} else {
			throw new IllegalStateException(
				"Unsupported field type: " + type
			);
		}
		if( (field.getDescription() != null) &&
			!field.getDescription().isBlank() ) {
			schema.put("description", field.getDescription());
		}
		if( field.getMinimum() != null ) {
			schema.put("minimum", field.getMinimum());
		}
		if( field.getMaximum() != null ) {
			schema.put("maximum", field.getMaximum());
		}
		return schema;
	}

	private static Map<String, Object> objectSchema(
		Map<String, Object> properties,
		List<String> required
	) {
		Map<String, Object> schema = new LinkedHashMap<String, Object>();
		schema.put("type", "object");
		schema.put("properties", properties);
		if( !required.isEmpty() ) {
			schema.put("required", required);
		}
		schema.put("additionalProperties", false);
		return schema;
	}

	/**
	 * The metadata problems of one action against the actions already
	 * accepted for exposure. An empty list means the action may
	 * decorate a chat.
	 */
	private List<String> problems(
		DataActionConfig action,
		List<DataActionConfig> accepted
	) {
		List<String> problems = new ArrayList<String>();
		if( action == null ) {
			problems.add("the action is missing");
			return problems;
		}
		if( (action.getId() == null) ||
			!ACTION_ID.matcher(action.getId()).matches() ) {
			problems.add("the id is missing or invalid");
		}
		if( (action.getOperation() == null) ||
			(!OPERATION_READ.equals(action.getOperation()) &&
				!OPERATION_WRITE.equals(action.getOperation())) ) {
			problems.add("the operation must be 'read' or 'upsert'");
		}
		if( (action.getKnowledgebase() == null) || action.getKnowledgebase().isBlank() ) {
			problems.add("the action must name its KB");
		}
		if( action.getTable() == null ) {
			problems.add("the action must configure its table");
		}
		if( (action.getDescription() == null) ||
			action.getDescription().isBlank() ) {
			problems.add("the description is missing");
		}
		String toolName = this.toolName(action);
		if( !TOOL_NAME.matcher(toolName).matches() ) {
			problems.add("the tool name is invalid: " + toolName);
		}
		for( DataActionConfig other : accepted ) {
			if( other == null ) {
				continue;
			}
			if( other.getId() != null &&
				other.getId().equals(action.getId()) ) {
				problems.add("the id duplicates another action");
			}
			if( this.toolName(other).equals(toolName) ) {
				problems.add(
					"the tool name duplicates another action's: " + toolName
				);
			}
		}
		return problems;
	}

	/** The configured actions, tolerating a missing collection. */
	private List<DataActionConfig> configured() {
		List<DataActionConfig> actions = new ArrayList<DataActionConfig>();
		try {
			Config config = this.configLoader.loadConfig();
			if( (config != null) && (config.getDataActions() != null) ) {
				actions.addAll(config.getDataActions());
			}
		} catch( Exception e ) {
			logger.warn(
				"Cannot load the data-action configuration: {}",
				e.getClass().getSimpleName()
			);
		}
		// Keep only the well-formed entries; the metadata validation
		// above reports the rest.
		List<DataActionConfig> present = new ArrayList<DataActionConfig>();
		for( DataActionConfig action : actions ) {
			if( action != null ) {
				present.add(action);
			}
		}
		return present;
	}

}