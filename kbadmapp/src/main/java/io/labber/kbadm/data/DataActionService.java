//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.data;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;


import io.labber.kbadm.WireJson;
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.ChatSecurity;
import io.labber.kbadm.config.DataActionConfig;
import io.labber.kbadm.config.DataActionFieldConfig;
import io.labber.kbadm.config.DataActionTableConfig;
import io.labber.kbadm.config.DatasourceConfig;
import io.labber.kbadm.config.KnowledgebaseConfig;
import io.labber.kbadm.config.VectorstoreConfig;

/**
 * The executor for the fixed, configuration-registered data actions. It
 * reads and writes existing tables only; it never creates or alters
 * database objects.
 *
 * <p>Everything business-shaped is configuration: which actions exist,
 * which table they touch, their unique key and server-fixed key values,
 * their optimistic-locking column, and their field vocabulary — the
 * names, physical columns, types, roles, optionality, bounds, and
 * descriptions of the values an action reads and writes. No business
 * field is hardcoded here; the kWh actions are one possible field set,
 * not the reason this executor exists. What remains in code is the
 * executor's invariants: bind parameters for values, validated quoted
 * identifiers, ownership reconciliation against the source document,
 * single-use plans, and the transactional apply.</p>
 */
@Service
public class DataActionService {

	private static final String READ_OPERATION =
		DataActionRegistry.OPERATION_READ;
	private static final String WRITE_OPERATION =
		DataActionRegistry.OPERATION_WRITE;
	private static final int MAX_ROWS = 1000;
	private static final int MAX_ACTIVE_PLANS = 100;
	private static final Duration PLAN_TTL = Duration.ofMinutes(10);
	private static final int NANOS_PER_MICROSECOND = 1000;
	private static final Pattern IDENTIFIER = Pattern.compile(
		"[A-Za-z_][A-Za-z0-9_]*"
	);
	/** The read-result key carrying the version column; fields may not claim it. */
	private static final String VERSION_KEY = "version";
	private static final Set<String> SUPPORTED_TYPES = Set.of(
		DataActionFieldConfig.TYPE_INTEGER,
		DataActionFieldConfig.TYPE_NUMBER,
		DataActionFieldConfig.TYPE_STRING,
		DataActionFieldConfig.TYPE_DATETIME,
		DataActionFieldConfig.TYPE_BOOLEAN,
		DataActionFieldConfig.TYPE_UUID
	);
	private static final Set<String> SUPPORTED_ROLES = Set.of(
		DataActionFieldConfig.ROLE_KEY,
		DataActionFieldConfig.ROLE_VALUE,
		DataActionFieldConfig.ROLE_PROVENANCE
	);

	private final ConfigLoader configLoader;
	private final ConcurrentHashMap<String, StoredPlan> plans =
		new ConcurrentHashMap<String, StoredPlan>();

	@Autowired
	public DataActionService(
		ConfigLoader configLoader
	) {
		this.configLoader = configLoader;
	}

	/**
	 * Read a bounded, fixed projection for one imported document, for
	 * the configured read action named by {@code actionId}. The
	 * request contains only the server-generated document UUID; the
	 * table, key, fixed predicates, field vocabulary, and column
	 * mappings come from the action's configuration.
	 *
	 * @param request the document-scoped read request
	 * @param actionId the configured read action to execute
	 * @param context the authenticated action context
	 * @return the rows linked to that document
	 */
	public DataActionReadResult read(
		DataActionReadRequest request,
		String actionId,
		DataActionContext context
	) {
		UUID documentId = request == null ? null : request.sourceDocumentId();
		try {
			requireAction(context, actionId);
			purgeExpiredPlans();
			if( (request == null) || (documentId == null) ) {
				throw new IllegalArgumentException(
					"sourceDocumentId is required."
				);
			}
			Config config = this.loadConfigOrThrow();
			DataActionConfig action = this.resolveActionConfig(
				config, actionId, READ_OPERATION, context
			);
			Target target = this.buildTarget(action, config);
			String sourceName = sourceName(target, documentId);
			List<RowState> rows = readDocumentRows(target, documentId);
			if( rows.size() > MAX_ROWS ) {
				throw new DataActionConflictException(
					"The document has too many rows to return in one read."
				);
			}

			List<Map<String, Object>> rendered =
				new ArrayList<Map<String, Object>>();
			for( RowState row : rows ) {
				rendered.add(readResult(row, target.table));
			}
			DataActionAuditLogger.record(
				actionId, null, documentId, "read", rendered.size(), null,
				context
			);
			return new DataActionReadResult(
				actionId, documentId, sourceName, rendered
			);
		} catch( RuntimeException e ) {
			DataActionAuditLogger.record(
				actionId, null, documentId, "failed", 0,
				e.getClass().getSimpleName(), context
			);
			throw e;
		}
	}

	/**
	 * Validate a request against the configured write action named by
	 * {@code actionId} and return a plan without writing anything. The
	 * plan is bound to that action: confirming it resolves the same
	 * configuration, and a configuration change invalidates it.
	 *
	 * @param request the extracted rows
	 * @param actionId the configured write action to plan for
	 * @param context the authenticated action context
	 * @return the plan to confirm
	 */
	public DataActionPlan plan(
		DataActionWriteRequest request,
		String actionId,
		DataActionContext context
	) {
		UUID documentId = request == null ? null : request.sourceDocumentId();
		String planId = null;
		try {
			requireAction(context, actionId);
			purgeExpiredPlans();
			// The request shape is checked before any database work.
			if( (request == null) || (request.sourceDocumentId() == null) ) {
				throw new IllegalArgumentException(
					"sourceDocumentId is required."
				);
			}
			if( (request.rows() == null) || request.rows().isEmpty() ) {
				throw new IllegalArgumentException(
					"At least one row is required."
				);
			}
			if( request.rows().size() > MAX_ROWS ) {
				throw new IllegalArgumentException(
					"A plan can contain at most " + MAX_ROWS + " rows."
				);
			}

			// The rows are coerced and validated against the configured
			// fields before any database work happens.
			Config config = this.loadConfigOrThrow();
			DataActionConfig action = this.resolveActionConfig(
				config, actionId, WRITE_OPERATION, context
			);
			List<Map<String, Object>> validated = validateRows(
				request.rows(), action.getTable()
			);
			Target target = this.buildTarget(action, config);
			String sourceName = sourceName(
				target, request.sourceDocumentId()
			);

			List<PlannedRow> planned = new ArrayList<PlannedRow>();
			for( Map<String, Object> row : validated ) {
				RowState before = readRow(target, row, false);
				checkRowOwnership(
					target, request.sourceDocumentId(), before
				);
				planned.add(new PlannedRow(row, before));
			}

			planId = UUID.randomUUID().toString();
			Instant expiresAt = Instant.now().plus(PLAN_TTL);
			DataActionPlan result = new DataActionPlan(
				planId, actionId, request.sourceDocumentId(), sourceName,
				expiresAt, changes(planned, target.table)
			);
			storePlan(planId, new StoredPlan(
				actionId, target, request.sourceDocumentId(), sourceName,
				planned, expiresAt, context
			));
			DataActionAuditLogger.record(
				actionId, planId, documentId, "planned",
				planned.size(), null, context
			);
			return result;
		} catch( RuntimeException e ) {
			DataActionAuditLogger.record(
				actionId, planId, documentId, "failed", 0,
				e.getClass().getSimpleName(), context
			);
			throw e;
		}
	}

	/**
	 * Apply a previously returned plan once. The plan carries its own
	 * action id: the action, its grant, and its configuration are those
	 * of the plan that was created, never of a request parameter. The
	 * plan is consumed before execution so a retry cannot apply the
	 * same change twice. An apply attempt consumes the plan even on
	 * failure; after a failure or ambiguous timeout, create and
	 * validate a fresh plan rather than blindly replaying it.
	 *
	 * @param planId the plan to confirm
	 * @param context the authenticated action context
	 * @return the committed changes
	 */
	public DataActionResult apply(
		String planId,
		DataActionContext context
	) {
		StoredPlan plan = null;
		try {
			if( (planId == null) || planId.isBlank() ) {
				throw new IllegalArgumentException("planId is required.");
			}

			plan = plans.get(planId);
			if( plan == null ) {
				purgeExpiredPlans();
				throw new DataActionConflictException(
					"The plan is unknown or has already been applied."
				);
			}
			requireAction(context, plan.actionId);
			if( !sameOwner(plan, context) ) {
				throw new DataActionConflictException(
					"The plan is not available to this conversation."
				);
			}
			if( !Instant.now().isBefore(plan.expiresAt) ) {
				plans.remove(planId, plan);
				throw new DataActionConflictException(
					"The plan has expired; create a new plan."
				);
			}
			purgeExpiredPlans();

			Config config = this.loadConfigOrThrow();
			DataActionConfig action = this.resolveActionConfig(
				config, plan.actionId, WRITE_OPERATION, context
			);
			Target current = this.buildTarget(action, config);
			if( !plan.target.signature.equals(current.signature) ) {
				plans.remove(planId, plan);
				throw new DataActionConflictException(
					"The data-action configuration changed; create a new plan."
				);
			}
			if( !plans.remove(planId, plan) ) {
				throw new DataActionConflictException(
					"The plan is already being applied."
				);
			}

			try {
				execute(plan, current);
			} catch( DuplicateKeyException e ) {
				throw new DataActionConflictException(
					"A target row changed while the plan was being applied.",
					e
				);
			}

			DataActionResult result = new DataActionResult(
				planId, plan.actionId, plan.rows.size(),
				changes(plan.rows, current.table)
			);
			DataActionAuditLogger.record(
				plan.actionId, planId, plan.sourceDocumentId, "applied",
				plan.rows.size(), null, context
			);
			return result;
		} catch( RuntimeException e ) {
			DataActionAuditLogger.record(
				(plan == null) ? null : plan.actionId, planId,
				(plan == null) ? null : plan.sourceDocumentId,
				"failed", 0,
				e.getClass().getSimpleName(), context
			);
			throw e;
		}
	}

	/** Store a plan while enforcing the in-memory plan bound. */
	private void storePlan(
		String planId,
		StoredPlan plan
	) {
		synchronized( this.plans ) {
			purgeExpiredPlans();
			if( this.plans.size() >= MAX_ACTIVE_PLANS ) {
				throw new DataActionConflictException(
					"Too many active data-action plans; retry later."
				);
			}
			this.plans.put(planId, plan);
		}
	}

	/** Lazily discard expired plans on API activity. */
	private void purgeExpiredPlans() {
		Instant now = Instant.now();
		this.plans.entrySet().removeIf(
			entry -> !now.isBefore(entry.getValue().expiresAt)
		);
	}

	/** Require the exact registered action in the authenticated context. */
	private void requireAction(
		DataActionContext context,
		String actionId
	) {
		if( (context == null) || !context.allows(actionId) ) {
			throw new AccessDeniedException(
				"The requested data action is not granted."
			);
		}
	}

	/**
	 * A plan can only be confirmed by its original authenticated owner,
	 * and only while that owner still holds the grant for the plan's
	 * own action.
	 */
	private boolean sameOwner(
		StoredPlan plan,
		DataActionContext supplied
	) {
		if( (plan == null) || (supplied == null) ) {
			return false;
		}
		DataActionContext planned = plan.context;
		return (planned != null) &&
			Objects.equals(planned.principal(), supplied.principal()) &&
			Objects.equals(planned.organization(), supplied.organization()) &&
			Objects.equals(planned.knowledgebase(), supplied.knowledgebase()) &&
			Objects.equals(
				planned.conversationId(), supplied.conversationId()
			) && planned.allows(plan.actionId) &&
			supplied.allows(plan.actionId);
	}

	/** Load the configuration, failing closed when it is unavailable. */
	private Config loadConfigOrThrow() {
		try {
			Config config = configLoader.loadConfig();
			if( config == null ) {
				throw new IllegalStateException(
					"The data-action configuration is empty."
				);
			}
			return config;
		} catch( IOException e ) {
			throw new IllegalStateException(
				"Unable to load the data-action configuration.", e
			);
		}
	}

	/**
	 * Resolve one enabled action by id and operation from the
	 * configuration, and require that it belongs to the context's KB.
	 * Pure configuration work: no database access happens here.
	 */
	private DataActionConfig resolveActionConfig(
		Config config,
		String actionId,
		String operation,
		DataActionContext context
	) {
		DataActionConfig action = null;
		if( config.getDataActions() != null ) {
			for( DataActionConfig candidate : config.getDataActions() ) {
				if( (candidate != null) &&
					(actionId.equals(candidate.getId())) ) {
					if( action != null ) {
						throw new IllegalStateException(
							"Duplicate data-action id: " + actionId
						);
					}
					action = candidate;
				}
			}
		}
		if( action == null ) {
			throw new IllegalStateException(
				"Data action '" + actionId + "' is not configured."
			);
		}
		if( !action.isEnabled() ) {
			throw new IllegalStateException(
				"Data action '" + actionId + "' is disabled."
			);
		}
		if( !operation.equals(action.getOperation()) ) {
			throw new IllegalStateException(
				"Data action '" + actionId + "' has the wrong operation."
			);
		}
		if( (action.getKnowledgebase() == null) || action.getKnowledgebase().isBlank() ) {
			throw new IllegalStateException(
				"The data action must name its knowledgebase in configuration."
			);
		}
		if( !ChatSecurity.normalizeKb(action.getKnowledgebase()).equals(
			ChatSecurity.normalizeKb(context.knowledgebase())
		) ) {
			throw new DataActionConflictException(
				"The data action does not belong to this knowledgebase."
			);
		}
		return action;
	}

	/**
	 * Build the execution target for a resolved action: the KB's
	 * vector-store schema, the datasource, the table validation, and
	 * the live database-metadata validation.
	 */
	private Target buildTarget(
		DataActionConfig action,
		Config config
	) {
		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(
			action.getKnowledgebase()
		);
		if( knowledgebase == null ) {
			throw new IllegalStateException(
				"The data action's knowledgebase is not configured."
			);
		}
		VectorstoreConfig vectorstore = config.getVectorstoreConfig(
			action.getKnowledgebase(), knowledgebase
		);
		if( vectorstore == null ) {
			throw new IllegalStateException(
				"The data action's vector store is not configured."
			);
		}
		DatasourceConfig datasource = config.getDatasourceConfig(
			action.getKnowledgebase(), vectorstore
		);
		if( datasource == null ) {
			throw new IllegalStateException(
				"The data action's datasource is not configured."
			);
		}

		Map<String, Object> vectorConfig = vectorstore.getConfig();
		Map<String, Object> datasourceConfig = datasource.getConfig();
		String kbSchema = requiredConfigString(
			vectorConfig == null ? null : vectorConfig.get("schemaName"),
			"vector store schemaName"
		);
		String driver = requiredConfigString(
			datasourceConfig == null ? null : datasourceConfig.get("driver"),
			"datasource driver"
		);
		String url = requiredConfigString(
			datasourceConfig == null ? null : datasourceConfig.get("url"),
			"datasource url"
		);

		DriverManagerDataSource dataSource =
			new DriverManagerDataSource();
		dataSource.setDriverClassName(driver);
		dataSource.setUrl(url);
		dataSource.setUsername(configString(
			datasourceConfig.get("username")
		));
		dataSource.setPassword(configString(
			datasourceConfig.get("password")
		));

		String signature = WireJson.toJson(action) + "|" +
			WireJson.toJson(kbSchema) + "|" + WireJson.toJson(url) + "|" +
			WireJson.toJson(driver);
		Target target = new Target(
			action, kbSchema, dataSource, new JdbcTemplate(dataSource),
			signature
		);
		validateDatabaseMetadata(target);
		return target;
	}

	// ------------------------------------------------------------------
	// The configured field vocabulary.
	// ------------------------------------------------------------------

	private static List<DataActionFieldConfig> fields(
		DataActionTableConfig table
	) {
		return (table.getFields() == null)
			? List.of() : table.getFields();
	}

	private static List<DataActionFieldConfig> fieldsWithRole(
		DataActionTableConfig table,
		String role
	) {
		List<DataActionFieldConfig> matched =
			new ArrayList<DataActionFieldConfig>();
		for( DataActionFieldConfig field : fields(table) ) {
			if( role.equals(field.getRole()) ) {
				matched.add(field);
			}
		}
		return matched;
	}

	private static List<DataActionFieldConfig> requestFields(
		DataActionTableConfig table
	) {
		// The fields a request row may carry: the key fields that are
		// not server-fixed, plus every value field. Provenance is
		// stamped by the server, never by the request.
		List<DataActionFieldConfig> requestFields = new ArrayList<>();
		requestFields.addAll(nonFixedKeyFields(table));
		requestFields.addAll(fieldsWithRole(
			table, DataActionFieldConfig.ROLE_VALUE
		));
		return requestFields;
	}

	private static List<DataActionFieldConfig> nonFixedKeyFields(
		DataActionTableConfig table
	) {
		List<DataActionFieldConfig> matched = new ArrayList<>();
		for( DataActionFieldConfig field
				: fieldsWithRole(table, DataActionFieldConfig.ROLE_KEY) ) {
			if( !table.getFixedValues().containsKey(field.getColumn()) ) {
				matched.add(field);
			}
		}
		return matched;
	}

	private static DataActionFieldConfig provenanceField(
		DataActionTableConfig table,
		String kind
	) {
		for( DataActionFieldConfig field
				: fieldsWithRole(table, DataActionFieldConfig.ROLE_PROVENANCE) ) {
			if( kind.equals(field.getProvenance()) ) {
				return field;
			}
		}
		return null;
	}

	private static DataActionFieldConfig documentIdField(
		DataActionTableConfig table
	) {
		return provenanceField(
			table, DataActionFieldConfig.PROVENANCE_DOCUMENT_ID
		);
	}

	private static DataActionFieldConfig documentNameField(
		DataActionTableConfig table
	) {
		return provenanceField(
			table, DataActionFieldConfig.PROVENANCE_DOCUMENT_NAME
		);
	}

	/**
	 * Validate and coerce the request rows field by field against the
	 * configured vocabulary: unknown fields are rejected, required
	 * fields must be present, every value is coerced to its configured
	 * type and bounds, and the rows must not collide on their natural
	 * key.
	 */
	private List<Map<String, Object>> validateRows(
		List<Map<String, Object>> rows,
		DataActionTableConfig table
	) {
		List<Map<String, Object>> validated = new ArrayList<>();
		Set<List<Object>> keys = new HashSet<List<Object>>();
		boolean keyed = !nonFixedKeyFields(table).isEmpty();

		List<DataActionFieldConfig> requestFields = requestFields(table);
		Set<String> known = new HashSet<String>();
		for( DataActionFieldConfig field : requestFields ) {
			known.add(field.getName());
		}

		for( Map<String, Object> row : rows ) {
			if( row == null ) {
				throw new IllegalArgumentException(
					"Each row must be an object."
				);
			}
			for( String key : row.keySet() ) {
				if( !known.contains(key) ) {
					throw new IllegalArgumentException(
						"Unknown field in row: " + key
					);
				}
			}
			Map<String, Object> coerced = new LinkedHashMap<>();
			List<Object> key = new ArrayList<Object>();
			for( DataActionFieldConfig field : requestFields ) {
				Object raw = row.get(field.getName());
				if( raw == null ) {
					if( !field.isOptional() ) {
						throw new IllegalArgumentException(
							"Field " + field.getName() + " is required."
						);
					}
					continue;
				}
				Object value = coerce(field, raw);
				coerced.put(field.getName(), value);
				if( DataActionFieldConfig.ROLE_KEY.equals(field.getRole()) ) {
					key.add(value);
				}
			}
			if( keyed && !keys.add(key) ) {
				throw new IllegalArgumentException(
					"Duplicate row key in the request."
				);
			}
			validated.add(coerced);
		}
		return validated;
	}

	/** Coerce one raw request value to the field's configured type. */
	private static Object coerce(
		DataActionFieldConfig field,
		Object raw
	) {
		String name = field.getName();
		String type = field.getType();
		if( type == null ) {
			throw new IllegalArgumentException(
				"Field " + name + " has no configured type."
			);
		}
		switch( type ) {
			case DataActionFieldConfig.TYPE_INTEGER: {
				if( !(raw instanceof Number) ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be a whole number."
					);
				}
				double number = ((Number) raw).doubleValue();
				if( !Double.isFinite(number) || (number != Math.rint(number)) ||
					(number < Integer.MIN_VALUE) || (number > Integer.MAX_VALUE) ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be a whole number."
					);
				}
				checkBounds(field, number);
				return (int) number;
			}
			case DataActionFieldConfig.TYPE_NUMBER: {
				if( !(raw instanceof Number) ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be a finite number."
					);
				}
				double number = ((Number) raw).doubleValue();
				if( !Double.isFinite(number) ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be a finite number."
					);
				}
				checkBounds(field, number);
				return number;
			}
			case DataActionFieldConfig.TYPE_STRING: {
				if( !(raw instanceof String) ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be a string."
					);
				}
				return raw;
			}
			case DataActionFieldConfig.TYPE_DATETIME: {
				if( !(raw instanceof String) ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be an ISO local date-time string."
					);
				}
				try {
					LocalDateTime parsed = LocalDateTime.parse((String) raw);
					// PostgreSQL timestamps have microsecond precision.
					// Normalize before both duplicate detection and
					// binding so distinct inputs cannot collapse to the
					// same database key.
					return parsed.withNano(
						(parsed.getNano() / NANOS_PER_MICROSECOND) *
						NANOS_PER_MICROSECOND
					);
				} catch( DateTimeParseException e ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be an ISO local date-time" +
						" without an offset.",
						e
					);
				}
			}
			case DataActionFieldConfig.TYPE_BOOLEAN: {
				if( !(raw instanceof Boolean) ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be a boolean."
					);
				}
				return raw;
			}
			case DataActionFieldConfig.TYPE_UUID: {
				if( !(raw instanceof String) ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be a UUID string."
					);
				}
				try {
					return UUID.fromString((String) raw);
				} catch( IllegalArgumentException e ) {
					throw new IllegalArgumentException(
						"Field " + name + " must be a UUID.",
						e
					);
				}
			}
			default:
				throw new IllegalStateException(
					"Unsupported field type: " + type
				);
		}
	}

	private static void checkBounds(
		DataActionFieldConfig field,
		double value
	) {
		if( (field.getMinimum() != null) && (value < field.getMinimum()) ) {
			throw new IllegalArgumentException(
				"Field " + field.getName() + " must be at least " +
				field.getMinimum() + "."
			);
		}
		if( (field.getMaximum() != null) && (value > field.getMaximum()) ) {
			throw new IllegalArgumentException(
				"Field " + field.getName() + " must be at most " +
				field.getMaximum() + "."
			);
		}
	}

	/** Read the source document name from the configured knowledgebase schema. */
	private String sourceName(
		Target target,
		UUID sourceDocumentId
	) {
		return sourceName(target, sourceDocumentId, false);
	}

	/**
	 * Read the source document name, optionally locking its row. Apply locks
	 * the document before target rows so a concurrent rename or delete cannot
	 * change provenance in the middle of a transaction.
	 */
	private String sourceName(
		Target target,
		UUID sourceDocumentId,
		boolean forUpdate
	) {
		String sql = "SELECT " + identifier("name") + " FROM " +
			qualified(target.kbSchema, "document_store") + " WHERE " +
			identifier("id") + " = ?" + (forUpdate ? " FOR UPDATE" : "");
		List<String> names = target.jdbc.query(
			sql, (rs, rowNum) -> rs.getString(1), sourceDocumentId
		);
		if( names.isEmpty() ) {
			throw new IllegalArgumentException(
				"The source document does not exist in the configured KB."
			);
		}
		if( names.size() != 1 ) {
			throw new DataActionConflictException(
				"The source document identity is ambiguous."
			);
		}
		return names.get(0);
	}

	/**
	 * Read one target row by the configured natural key, optionally
	 * locking it for update. The projection covers the value fields,
	 * the ownership column, and the version column.
	 */
	private RowState readRow(
		Target target,
		Map<String, Object> row,
		boolean forUpdate
	) {
		DataActionTableConfig table = target.table;
		List<String> selectColumns = versionCheckColumns(table);
		String sql = "SELECT " + quotedColumns(selectColumns) +
			" FROM " + qualified(table.getSchema(), table.getName()) +
			" WHERE " + predicates(table.getKeyColumns()) +
			(forUpdate ? " FOR UPDATE" : "");
		List<RowState> rows = target.jdbc.query(
			sql,
			(rs, rowNum) -> rowState(rs, selectColumns, table),
			keyValues(table, row)
		);
		if( rows.size() > 1 ) {
			throw new DataActionConflictException(
				"The configured key does not identify one target row."
			);
		}
		return rows.isEmpty() ? null : rows.get(0);
	}

	/**
	 * Prevent an update from taking ownership of another document's row.
	 * The immutable document UUID is authoritative; sourceName is mutable
	 * provenance and may be stale after a document rename.
	 */
	private void checkRowOwnership(
		Target target,
		UUID sourceDocumentId,
		RowState row
	) {
		if( row == null ) {
			return;
		}
		DataActionFieldConfig field = documentIdField(target.table);
		Object rowDocument = row.values.get(field.getColumn());
		if( !sourceDocumentId.equals(rowDocument) ) {
			throw new DataActionConflictException(
				"The target row belongs to a different source document."
			);
		}
	}

	/**
	 * Read the fixed document-scoped projection, with a hard row bound.
	 * The document UUID is the ownership key; a renamed document must not
	 * make its existing rows disappear from subsequent reads.
	 */
	private List<RowState> readDocumentRows(
		Target target,
		UUID sourceDocumentId
	) {
		DataActionTableConfig table = target.table;
		DataActionFieldConfig ownership = documentIdField(table);
		List<String> selectColumns = readColumns(table);
		List<String> fixedColumns = fixedKeyColumns(table);
		List<String> orderColumns = new ArrayList<String>();
		for( DataActionFieldConfig field : nonFixedKeyFields(table) ) {
			orderColumns.add(field.getColumn());
		}
		String sql = "SELECT " + quotedColumns(selectColumns) +
			" FROM " + qualified(table.getSchema(), table.getName()) +
			" WHERE " + predicates(fixedColumns) + " AND " +
			identifier(ownership.getColumn()) + " = ?" +
			(orderColumns.isEmpty() ? "" : " ORDER BY " +
				String.join(", ",
					orderColumns.stream().map(
						DataActionService::identifier
					).toList()
				)
			) +
			" LIMIT ?";
		List<Object> values = new ArrayList<Object>();
		for( String column : fixedColumns ) {
			values.add(table.getFixedValues().get(column));
		}
		values.add(sourceDocumentId);
		values.add(MAX_ROWS + 1);
		return target.jdbc.query(
			sql, (rs, rowNum) -> rowState(rs, selectColumns, table),
			values.toArray()
		);
	}

	private RowState rowState(
		ResultSet rs,
		List<String> selectColumns,
		DataActionTableConfig table
	) throws SQLException {
		Map<String, Object> values =
			new LinkedHashMap<String, Object>();
		for( String column : selectColumns ) {
			values.put(column, rs.getObject(column));
		}
		return new RowState(
			values, rs.getTimestamp(table.getVersionColumn())
		);
	}

	/** One read-result row: the configured fields plus the version. */
	private Map<String, Object> readResult(
		RowState row,
		DataActionTableConfig table
	) {
		Map<String, Object> result = new LinkedHashMap<String, Object>();
		for( DataActionFieldConfig field : requestFields(table) ) {
			result.put(
				field.getName(),
				renderValue(field, row.values.get(field.getColumn()))
			);
		}
		result.put(
			VERSION_KEY,
			(row.version == null) ? null : row.version.toInstant().toString()
		);
		return result;
	}

	/** Render a stored or coerced value into its JSON-friendly form. */
	private static Object renderValue(
		DataActionFieldConfig field,
		Object value
	) {
		if( value == null ) {
			return null;
		}
		if( DataActionFieldConfig.TYPE_DATETIME.equals(field.getType()) ) {
			if( value instanceof Timestamp ) {
				return ((Timestamp) value).toLocalDateTime().toString();
			}
			if( value instanceof LocalDateTime ) {
				return value.toString();
			}
		}
		if( value instanceof UUID ) {
			return value.toString();
		}
		return value;
	}

	/** Execute all changes in one transaction with row version checks. */
	private void execute(
		StoredPlan plan,
		Target target
	) {
		TransactionTemplate transaction = new TransactionTemplate(
			new DataSourceTransactionManager(target.dataSource)
		);
		transaction.execute(status -> {
			String currentSourceName = sourceName(
				target, plan.sourceDocumentId, true
			);
			if( !Objects.equals(plan.sourceName, currentSourceName) ) {
				throw new DataActionConflictException(
					"The source document changed after the plan was created."
				);
			}
			List<PlannedRow> ordered = new ArrayList<PlannedRow>(plan.rows);
			ordered.sort(keyOrder(target.table));
			for( PlannedRow planned : ordered ) {
				RowState current = readRow(
					target, planned.row, true
				);
				checkRowOwnership(target, plan.sourceDocumentId, current);
				if( !sameVersion(planned.before, current) ) {
					throw new DataActionConflictException(
						"A target row changed after the plan was created."
					);
				}
				if( planned.before == null ) {
					insert(target, plan, planned);
				} else {
					update(target, plan, planned);
				}
			}
			return null;
		});
	}

	/** Order planned rows by their natural key fields, deterministically. */
	private static Comparator<PlannedRow> keyOrder(
		DataActionTableConfig table
	) {
		List<DataActionFieldConfig> orderFields = nonFixedKeyFields(table);
		return (a, b) -> {
			for( DataActionFieldConfig field : orderFields ) {
				Object left = a.row.get(field.getName());
				Object right = b.row.get(field.getName());
				@SuppressWarnings("unchecked")
				int comparison = ((Comparable<Object>) left).compareTo(right);
				if( comparison != 0 ) {
					return comparison;
				}
			}
			return 0;
		};
	}

	private void insert(
		Target target,
		StoredPlan plan,
		PlannedRow planned
	) {
		DataActionTableConfig table = target.table;
		Timestamp version = Timestamp.from(Instant.now());
		List<String> columns = new ArrayList<String>(table.getKeyColumns());
		List<Object> values = new ArrayList<Object>();
		for( String column : table.getKeyColumns() ) {
			values.add(bindValue(keyValue(table, column, planned.row)));
		}
		addProvenance(table, plan, columns, values, planned);
		for( DataActionFieldConfig field
				: fieldsWithRole(table, DataActionFieldConfig.ROLE_VALUE) ) {
			Object value = planned.row.get(field.getName());
			if( value == null ) {
				// An absent optional value leaves the column at its
				// database default.
				continue;
			}
			columns.add(field.getColumn());
			values.add(bindValue(value));
		}
		columns.add(table.getVersionColumn());
		values.add(version);

		String sql = "INSERT INTO " +
			qualified(table.getSchema(), table.getName()) + " (" +
			quotedColumns(columns) + ") VALUES (" +
			placeholders(columns.size()) + ")";
		int count = target.jdbc.update(sql, values.toArray());
		if( count != 1 ) {
			throw new DataActionConflictException(
				"The insert did not affect exactly one row."
			);
		}
	}

	private void update(
		Target target,
		StoredPlan plan,
		PlannedRow planned
	) {
		DataActionTableConfig table = target.table;
		Timestamp version = Timestamp.from(Instant.now());
		List<String> setColumns = new ArrayList<String>();
		List<Object> values = new ArrayList<Object>();
		addProvenance(table, plan, setColumns, values, planned);
		for( DataActionFieldConfig field
				: fieldsWithRole(table, DataActionFieldConfig.ROLE_VALUE) ) {
			Object value = planned.row.get(field.getName());
			if( value == null ) {
				// An absent optional value leaves the stored column
				// unchanged.
				continue;
			}
			setColumns.add(field.getColumn());
			values.add(bindValue(value));
		}
		setColumns.add(table.getVersionColumn());
		values.add(version);

		List<String> assignments = new ArrayList<String>();
		for( String column : setColumns ) {
			assignments.add(identifier(column) + " = ?");
		}
		for( String column : table.getKeyColumns() ) {
			values.add(bindValue(keyValue(table, column, planned.row)));
		}

		String sql = "UPDATE " +
			qualified(table.getSchema(), table.getName()) + " SET " +
			String.join(", ", assignments) + " WHERE " +
			predicates(table.getKeyColumns());
		int count = target.jdbc.update(sql, values.toArray());
		if( count != 1 ) {
			throw new DataActionConflictException(
				"The update did not affect exactly one row."
			);
		}
	}

	/** Add the server-stamped provenance columns and their values. */
	private static void addProvenance(
		DataActionTableConfig table,
		StoredPlan plan,
		List<String> columns,
		List<Object> values,
		PlannedRow planned
	) {
		DataActionFieldConfig document = documentIdField(table);
		columns.add(document.getColumn());
		values.add(bindValue(plan.sourceDocumentId));
		DataActionFieldConfig name = documentNameField(table);
		if( name != null ) {
			columns.add(name.getColumn());
			values.add(bindValue(plan.sourceName));
		}
	}

	/** Bind one coerced value to its JDBC type. */
	private static Object bindValue(
		Object value
	) {
		return (value instanceof LocalDateTime)
			? Timestamp.valueOf((LocalDateTime) value)
			: value;
	}

	private Object[] keyValues(
		DataActionTableConfig table,
		Map<String, Object> row
	) {
		Object[] values = new Object[table.getKeyColumns().size()];
		for( int i = 0; i < values.length; i++ ) {
			values[i] = bindValue(
				keyValue(table, table.getKeyColumns().get(i), row)
			);
		}
		return values;
	}

	private static Object keyValue(
		DataActionTableConfig table,
		String column,
		Map<String, Object> row
	) {
		if( table.getFixedValues().containsKey(column) ) {
			return table.getFixedValues().get(column);
		}
		for( DataActionFieldConfig field
				: fieldsWithRole(table, DataActionFieldConfig.ROLE_KEY) ) {
			if( column.equals(field.getColumn()) ) {
				Object value = row.get(field.getName());
				if( value == null ) {
					throw new IllegalStateException(
						"Key field value is missing: " + field.getName()
					);
				}
				return value;
			}
		}
		throw new IllegalStateException(
			"Key column is not covered by fixed values or key fields: " +
			column
		);
	}

	private List<DataActionPlan.Change> changes(
		List<PlannedRow> planned,
		DataActionTableConfig table
	) {
		List<DataActionPlan.Change> changes =
			new ArrayList<DataActionPlan.Change>();
		List<DataActionFieldConfig> shown = requestFields(table);
		for( PlannedRow item : planned ) {
			changes.add(new DataActionPlan.Change(
				(item.before == null) ? "INSERT" : "UPDATE",
				renderRow(item.row, shown),
				(item.before == null) ? null
					: renderStored(item.before, table, shown)
			));
		}
		return changes;
	}

	private static Map<String, Object> renderRow(
		Map<String, Object> row,
		List<DataActionFieldConfig> shown
	) {
		Map<String, Object> values = new LinkedHashMap<String, Object>();
		for( DataActionFieldConfig field : shown ) {
			values.put(field.getName(), renderValue(field, row.get(field.getName())));
		}
		return values;
	}

	private static Map<String, Object> renderStored(
		RowState before,
		DataActionTableConfig table,
		List<DataActionFieldConfig> shown
	) {
		Map<String, Object> values = new LinkedHashMap<String, Object>();
		for( DataActionFieldConfig field : shown ) {
			values.put(
				field.getName(),
				renderValue(field, before.values.get(field.getColumn()))
			);
		}
		return values;
	}

	private static boolean sameVersion(
		RowState before,
		RowState current
	) {
		if( (before == null) || (current == null) ) {
			return before == current;
		}
		if( (before.version == null) ||
			!before.version.equals(current.version) ) {
			return false;
		}
		// Also compare the projected values: a database trigger is not
		// required to maintain updated_at for optimistic locking to work.
		return before.values.equals(current.values);
	}

	/** The columns the version and ownership checks project. */
	private static List<String> versionCheckColumns(
		DataActionTableConfig table
	) {
		List<String> columns = new ArrayList<String>();
		for( DataActionFieldConfig field
				: fieldsWithRole(table, DataActionFieldConfig.ROLE_VALUE) ) {
			columns.add(field.getColumn());
		}
		columns.add(documentIdField(table).getColumn());
		columns.add(table.getVersionColumn());
		return columns;
	}

	/** The columns the read projection returns. */
	private static List<String> readColumns(
		DataActionTableConfig table
	) {
		List<String> columns = new ArrayList<String>();
		for( DataActionFieldConfig field : requestFields(table) ) {
			columns.add(field.getColumn());
		}
		columns.add(table.getVersionColumn());
		return columns;
	}

	private static List<String> fixedKeyColumns(
		DataActionTableConfig table
	) {
		List<String> columns = new ArrayList<String>();
		for( String column : table.getKeyColumns() ) {
			if( table.getFixedValues().containsKey(column) ) {
				columns.add(column);
			}
		}
		return columns;
	}

	private static String predicates(
		List<String> columns
	) {
		List<String> predicates = new ArrayList<String>();
		for( String column : columns ) {
			predicates.add(identifier(column) + " = ?");
		}
		return String.join(" AND ", predicates);
	}

	private static String quotedColumns(
		List<String> columns
	) {
		List<String> quoted = new ArrayList<String>();
		for( String column : columns ) {
			quoted.add(identifier(column));
		}
		return String.join(", ", quoted);
	}

	private static String placeholders(
		int count
	) {
		return String.join(", ", Collections.nCopies(count, "?"));
	}

	private static String qualified(
		String schema,
		String table
	) {
		return identifier(schema) + "." + identifier(table);
	}

	private static String identifier(
		String value
	) {
		if( (value == null) || !IDENTIFIER.matcher(value).matches() ) {
			throw new IllegalStateException(
				"Invalid SQL identifier in data-action configuration."
			);
		}
		return "\"" + value + "\"";
	}

	/** Validate the configured existing table against the action. */
	private static void validateTable(
		DataActionTableConfig table,
		String operation
	) {
		if( table == null ) {
			throw new IllegalStateException("The data action has no table.");
		}
		boolean write = "upsert".equals(operation);
		if( !write && !"read".equals(operation) ) {
			throw new IllegalStateException(
				"Unsupported data-action operation: " + operation
			);
		}
		identifier(table.getSchema());
		identifier(table.getName());
		identifier(table.getVersionColumn());

		List<DataActionFieldConfig> fields = fields(table);
		if( fields.isEmpty() ) {
			throw new IllegalStateException(
				"The data action must configure its fields."
			);
		}

		Set<String> names = new HashSet<String>();
		Set<String> columns = new HashSet<String>();
		int documentIdCount = 0;
		int documentNameCount = 0;
		for( DataActionFieldConfig field : fields ) {
			if( field == null ) {
				throw new IllegalStateException(
					"A configured field is missing."
				);
			}
			if( (field.getName() == null) ||
				!IDENTIFIER.matcher(field.getName()).matches() ) {
				throw new IllegalStateException(
					"Invalid field name in data-action configuration."
				);
			}
			if( VERSION_KEY.equals(field.getName()) ) {
				throw new IllegalStateException(
					"The field name 'version' is reserved."
				);
			}
			if( !names.add(field.getName()) ) {
				throw new IllegalStateException(
					"Duplicate field name in data-action configuration."
				);
			}
			identifier(field.getColumn());
			if( !columns.add(field.getColumn()) ) {
				throw new IllegalStateException(
					"Two fields map to the same database column."
				);
			}
			String role = field.getRole();
			if( !SUPPORTED_ROLES.contains(role) ) {
				throw new IllegalStateException(
					"Unsupported field role: " + role
				);
			}
			if( !SUPPORTED_TYPES.contains(field.getType()) ) {
				throw new IllegalStateException(
					"Unsupported field type: " + field.getType()
				);
			}
			boolean numeric = DataActionFieldConfig.TYPE_INTEGER.equals(
					field.getType()
				) ||
				DataActionFieldConfig.TYPE_NUMBER.equals(field.getType());
			if( !numeric &&
				((field.getMinimum() != null) || (field.getMaximum() != null)) ) {
				throw new IllegalStateException(
					"Field bounds apply to numeric fields only: " +
					field.getName()
				);
			}
			if( numeric && (field.getMinimum() != null) &&
				(field.getMaximum() != null) &&
				(field.getMinimum() > field.getMaximum()) ) {
				throw new IllegalStateException(
					"Field minimum exceeds its maximum: " + field.getName()
				);
			}
			if( DataActionFieldConfig.ROLE_PROVENANCE.equals(role) ) {
				String kind = field.getProvenance();
				if( DataActionFieldConfig.PROVENANCE_DOCUMENT_ID.equals(kind) ) {
					documentIdCount++;
				} else if( DataActionFieldConfig.PROVENANCE_DOCUMENT_NAME.equals(
						kind
					) ) {
					documentNameCount++;
				} else {
					throw new IllegalStateException(
						"A provenance field must declare provenance" +
						" 'documentId' or 'documentName': " + field.getName()
					);
				}
				if( field.isOptional() ) {
					throw new IllegalStateException(
						"Provenance fields cannot be optional: " +
						field.getName()
					);
				}
			} else {
				if( (field.getProvenance() != null) &&
					!field.getProvenance().isBlank() ) {
					throw new IllegalStateException(
						"Only provenance fields declare a provenance kind: " +
						field.getName()
					);
				}
				if( DataActionFieldConfig.ROLE_KEY.equals(role) &&
					field.isOptional() ) {
					throw new IllegalStateException(
						"Key fields cannot be optional: " + field.getName()
					);
				}
			}
		}
		if( documentIdCount != 1 ) {
			throw new IllegalStateException(
				"The action must declare exactly one documentId" +
				" provenance field."
			);
		}
		if( documentNameCount > 1 ) {
			throw new IllegalStateException(
				"The action declares more than one documentName" +
				" provenance field."
			);
		}
		if( write && fieldsWithRole(
				table, DataActionFieldConfig.ROLE_VALUE
			).isEmpty() ) {
			throw new IllegalStateException(
				"At least one value field is required for a write action."
			);
		}

		if( (table.getKeyColumns() == null) ||
			table.getKeyColumns().isEmpty() ) {
			throw new IllegalStateException(
				"The data action must configure a unique key."
			);
		}
		Set<String> keys = new HashSet<String>();
		for( String column : table.getKeyColumns() ) {
			identifier(column);
			if( !keys.add(column) ) {
				throw new IllegalStateException(
					"Duplicate key column in data-action configuration."
				);
			}
		}
		if( keys.contains(table.getVersionColumn()) ) {
			throw new IllegalStateException(
				"The version column cannot be part of the key."
			);
		}

		if( (table.getFixedValues() == null) ||
			table.getFixedValues().isEmpty() ) {
			throw new IllegalStateException(
				"fixedValues must contain at least one server-side key value."
			);
		}
		for( Map.Entry<String, Object> entry :
			table.getFixedValues().entrySet() ) {
			identifier(entry.getKey());
			if( !keys.contains(entry.getKey()) ) {
				throw new IllegalStateException(
					"Fixed values must be part of the configured key."
				);
			}
			if( entry.getValue() == null ) {
				throw new IllegalStateException(
					"Fixed key values cannot be null."
				);
			}
		}

		// Every key column is server-fixed or a key field's column, and
		// every key field maps into the configured key.
		Set<String> keyFieldColumns = new HashSet<String>();
		for( DataActionFieldConfig field : fields ) {
			if( DataActionFieldConfig.ROLE_KEY.equals(field.getRole()) ) {
				keyFieldColumns.add(field.getColumn());
			}
		}
		for( String column : keys ) {
			if( !table.getFixedValues().containsKey(column) &&
				!keyFieldColumns.contains(column) ) {
				throw new IllegalStateException(
					"Key column is not covered by fixed values or a key" +
					" field: " + column
				);
			}
		}
		for( String column : keyFieldColumns ) {
			if( !keys.contains(column) ) {
				throw new IllegalStateException(
					"A key field maps to a column outside the configured" +
					" key: " + column
				);
			}
		}
	}

	/** Validate that the configured existing table has the required shape. */
	private static void validateDatabaseMetadata(
		Target target
	) {
		DataActionTableConfig table = target.table;
		Set<String> required = new HashSet<String>();
		if( table.getKeyColumns() != null ) {
			required.addAll(table.getKeyColumns());
		}
		for( DataActionFieldConfig field : fields(table) ) {
			required.add(field.getColumn());
		}
		required.add(table.getVersionColumn());

		try( Connection connection = target.dataSource.getConnection() ) {
			DatabaseMetaData metadata = connection.getMetaData();
			boolean tableExists = false;
			try( ResultSet rs = metadata.getTables(
				null, table.getSchema(), table.getName(),
				new String[] { "TABLE" }
			) ) {
				tableExists = rs.next();
			}
			if( !tableExists ) {
				throw new IllegalStateException(
					"The configured data-action table does not exist."
				);
			}

			Set<String> actual = new HashSet<String>();
			try( ResultSet rs = metadata.getColumns(
				null, table.getSchema(), table.getName(), null
			) ) {
				while( rs.next() ) {
					actual.add(rs.getString("COLUMN_NAME"));
				}
			}
			if( !actual.containsAll(required) ) {
				throw new IllegalStateException(
					"The configured data-action table is missing columns."
				);
			}
			if( !hasUniqueKey(connection, table) ) {
				throw new IllegalStateException(
					"The configured data-action key is not uniquely constrained."
				);
			}
		} catch( SQLException e ) {
			throw new IllegalStateException(
				"Unable to validate the data-action table metadata.", e
			);
		}
	}

	/**
	 * Require a valid, full, non-partial PostgreSQL unique index with exactly
	 * the configured columns. DatabaseMetaData alone cannot distinguish a
	 * partial or expression index from a safe full unique constraint.
	 */
	private static boolean hasUniqueKey(
		Connection connection,
		DataActionTableConfig table
	) throws SQLException {
		String sql = "SELECT i.indexrelid::text AS index_name, " +
			"k.ordinality, a.attname " +
			"FROM pg_index i " +
			"JOIN pg_class t ON t.oid = i.indrelid " +
			"JOIN pg_namespace n ON n.oid = t.relnamespace " +
			"CROSS JOIN LATERAL unnest(i.indkey) WITH ORDINALITY " +
			"AS k(attnum, ordinality) " +
			"LEFT JOIN pg_attribute a ON a.attrelid = t.oid " +
			"AND a.attnum = k.attnum " +
			"WHERE n.nspname = ? AND t.relname = ? " +
			"AND i.indisunique AND i.indisvalid AND i.indisready " +
			"AND i.indpred IS NULL AND i.indexprs IS NULL " +
			"ORDER BY i.indexrelid, k.ordinality";
		Map<String, List<String>> uniqueIndexes =
			new LinkedHashMap<String, List<String>>();
		try( PreparedStatement statement = connection.prepareStatement(sql) ) {
			statement.setString(1, table.getSchema());
			statement.setString(2, table.getName());
			try( ResultSet rs = statement.executeQuery() ) {
				while( rs.next() ) {
					String index = rs.getString("index_name");
					String column = rs.getString("attname");
					uniqueIndexes.computeIfAbsent(
						index, key -> new ArrayList<String>()
					).add(column);
				}
			}
		}
		Set<String> keys = new HashSet<String>(table.getKeyColumns());
		for( List<String> columns : uniqueIndexes.values() ) {
			if( (columns.size() == keys.size()) &&
				new HashSet<String>(columns).equals(keys) ) {
				return true;
			}
		}
		return false;
	}

	private static String requiredConfigString(
		Object value,
		String name
	) {
		String result = configString(value);
		if( result == null || result.isBlank() ) {
			throw new IllegalStateException(
				"Missing data-action configuration: " + name
			);
		}
		return result;
	}

	private static String configString(
		Object value
	) {
		return value == null ? null : String.valueOf(value);
	}

	private static final class Target {

		private final DataActionTableConfig table;
		private final String kbSchema;
		private final DataSource dataSource;
		private final JdbcTemplate jdbc;
		private final String signature;

		private Target(
			DataActionConfig action,
			String kbSchema,
			DataSource dataSource,
			JdbcTemplate jdbc,
			String signature
		) {
			this.table = action.getTable();
			validateTable(this.table, action.getOperation());
			this.kbSchema = kbSchema;
			this.dataSource = dataSource;
			this.jdbc = jdbc;
			this.signature = signature;
		}

	}

	private static final class StoredPlan {

		private final String actionId;
		private final Target target;
		private final UUID sourceDocumentId;
		private final String sourceName;
		private final List<PlannedRow> rows;
		private final Instant expiresAt;
		private final DataActionContext context;

		private StoredPlan(
			String actionId,
			Target target,
			UUID sourceDocumentId,
			String sourceName,
			List<PlannedRow> rows,
			Instant expiresAt,
			DataActionContext context
		) {
			this.actionId = actionId;
			this.target = target;
			this.sourceDocumentId = sourceDocumentId;
			this.sourceName = sourceName;
			this.rows = rows;
			this.expiresAt = expiresAt;
			this.context = context;
		}

	}

	private static final class PlannedRow {

		private final Map<String, Object> row;
		private final RowState before;

		private PlannedRow(
			Map<String, Object> row,
			RowState before
		) {
			this.row = row;
			this.before = before;
		}

	}

	private static final class RowState {

		private final Map<String, Object> values;
		private final Timestamp version;

		private RowState(
			Map<String, Object> values,
			Timestamp version
		) {
			this.values = values;
			this.version = version;
		}

	}

}