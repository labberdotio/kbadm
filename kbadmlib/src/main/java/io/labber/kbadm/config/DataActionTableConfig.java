//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-side description of an existing table used by a data action.
 * The values here are configuration, never request parameters.
 *
 * <p>The action's logical vocabulary lives in {@link #getFields()
 * fields}: each field names a business value, binds it to a physical
 * column, and declares its type and role. The physical unique key
 * ({@link #getKeyColumns() keyColumns}, optionally pinned per column
 * through {@link #getFixedValues() fixedValues}) and the optimistic
 * locking {@link #getVersionColumn() versionColumn} complete the
 * description; no field vocabulary is hardcoded in the executor.</p>
 */
public class DataActionTableConfig {

	private String schema;
	private String name;
	private List<String> keyColumns = new ArrayList<String>();
	private Map<String, Object> fixedValues = new LinkedHashMap<String, Object>();
	private List<DataActionFieldConfig> fields = new ArrayList<DataActionFieldConfig>();
	private String versionColumn;

	public String getSchema() {
		return schema;
	}

	public void setSchema(
		String schema
	) {
		this.schema = schema;
	}

	public String getName() {
		return name;
	}

	public void setName(
		String name
	) {
		this.name = name;
	}

	public List<String> getKeyColumns() {
		return keyColumns;
	}

	public void setKeyColumns(
		List<String> keyColumns
	) {
		this.keyColumns = keyColumns;
	}

	public Map<String, Object> getFixedValues() {
		return fixedValues;
	}

	public void setFixedValues(
		Map<String, Object> fixedValues
	) {
		this.fixedValues = fixedValues;
	}

	/**
	 * The action's logical fields: the configured vocabulary. An
	 * action without fields is invalid and never executes.
	 *
	 * @return
	 */
	public List<DataActionFieldConfig> getFields() {
		return fields;
	}

	/**
	 * 
	 * @param fields
	 */
	public void setFields(
		List<DataActionFieldConfig> fields
	) {
		this.fields = fields;
	}

	public String getVersionColumn() {
		return versionColumn;
	}

	public void setVersionColumn(
		String versionColumn
	) {
		this.versionColumn = versionColumn;
	}

}