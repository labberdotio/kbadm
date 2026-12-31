//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

/**
 * One logical field of a data action's table: the business vocabulary
 * of the action is configuration, not code. A field names a value the
 * action reads and writes, binds it to a physical column, and declares
 * its type and role:
 *
 * <ul>
 * <li>{@code key} — part of the row's natural key; the request supplies
 * its value unless the physical column is server-fixed through the
 * table's fixed values.</li>
 * <li>{@code value} — an updatable business value; optional fields may
 * be absent from a request row, in which case an insert leaves the
 * column at its default and an update leaves it unchanged.</li>
 * <li>{@code provenance} — stamped by the server, never by the
 * request: exactly one field must declare the {@code documentId}
 * provenance (the ownership key reconciling rows to their source
 * document), and at most one may declare {@code documentName}.</li>
 * </ul>
 *
 * <p>The optional {@code minimum}/{@code maximum} bound numeric fields;
 * {@code description} is what the model reads for the field in the
 * tool's input schema.</p>
 */
public class DataActionFieldConfig {

	public static final String ROLE_KEY = "key";
	public static final String ROLE_VALUE = "value";
	public static final String ROLE_PROVENANCE = "provenance";

	public static final String PROVENANCE_DOCUMENT_ID = "documentId";
	public static final String PROVENANCE_DOCUMENT_NAME = "documentName";

	public static final String TYPE_INTEGER = "integer";
	public static final String TYPE_NUMBER = "number";
	public static final String TYPE_STRING = "string";
	public static final String TYPE_DATETIME = "datetime";
	public static final String TYPE_BOOLEAN = "boolean";
	public static final String TYPE_UUID = "uuid";

	private String name;
	private String column;
	private String type;
	private String role;
	private String provenance;
	private boolean optional;
	private Double minimum;
	private Double maximum;
	private String description;

	public String getName() {
		return name;
	}

	public void setName(
		String name
	) {
		this.name = name;
	}

	public String getColumn() {
		return column;
	}

	public void setColumn(
		String column
	) {
		this.column = column;
	}

	public String getType() {
		return type;
	}

	public void setType(
		String type
	) {
		this.type = type;
	}

	public String getRole() {
		return role;
	}

	public void setRole(
		String role
	) {
		this.role = role;
	}

	/**
	 * The provenance kind, meaningful only for a provenance-role
	 * field: {@code documentId} or {@code documentName}.
	 *
	 * @return
	 */
	public String getProvenance() {
		return provenance;
	}

	/**
	 * 
	 * @param provenance
	 */
	public void setProvenance(
		String provenance
	) {
		this.provenance = provenance;
	}

	public boolean isOptional() {
		return optional;
	}

	public void setOptional(
		boolean optional
	) {
		this.optional = optional;
	}

	public Double getMinimum() {
		return minimum;
	}

	public void setMinimum(
		Double minimum
	) {
		this.minimum = minimum;
	}

	public Double getMaximum() {
		return maximum;
	}

	public void setMaximum(
		Double maximum
	) {
		this.maximum = maximum;
	}

	public String getDescription() {
		return description;
	}

	public void setDescription(
		String description
	) {
		this.description = description;
	}

}