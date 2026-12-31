//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

/**
 * A fixed, server-registered data action. The action id is a business
 * operation name; it is not a SQL or table name.
 *
 * <p>The action's chat-tool surface — the name the model sees and the
 * description it reads — is configuration like everything else: the
 * tool layer discovers actions from this metadata instead of carrying
 * action-specific code. A missing {@code toolName} falls back to the
 * id with dots turned into underscores.</p>
 */
public class DataActionConfig {

	private String id;
	private String toolName;
	private String description;
	private String knowledgebase;
	private boolean enabled;
	private String operation;
	private DataActionTableConfig table;

	public String getId() {
		return id;
	}

	public void setId(
		String id
	) {
		this.id = id;
	}

	/**
	 * The name of the chat tool exposed for this action, or null to
	 * derive one from the id.
	 *
	 * @return
	 */
	public String getToolName() {
		return toolName;
	}

	/**
	 * 
	 * @param toolName
	 */
	public void setToolName(
		String toolName
	) {
		this.toolName = toolName;
	}

	/**
	 * The description the model reads for this action's tool, or null
	 * when none is configured.
	 *
	 * @return
	 */
	public String getDescription() {
		return description;
	}

	/**
	 * 
	 * @param description
	 */
	public void setDescription(
		String description
	) {
		this.description = description;
	}

	public String getKnowledgebase() {
		return knowledgebase;
	}

	public void setKnowledgebase(
		String knowledgebase
	) {
		this.knowledgebase = knowledgebase;
	}

	public boolean isEnabled() {
		return enabled;
	}

	public void setEnabled(
		boolean enabled
	) {
		this.enabled = enabled;
	}

	public String getOperation() {
		return operation;
	}

	public void setOperation(
		String operation
	) {
		this.operation = operation;
	}

	public DataActionTableConfig getTable() {
		return table;
	}

	public void setTable(
		DataActionTableConfig table
	) {
		this.table = table;
	}

}
