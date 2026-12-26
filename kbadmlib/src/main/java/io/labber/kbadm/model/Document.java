
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.model;

import java.sql.Timestamp;
import java.util.List;

/**
 * 
 * @author john
 *
 */
public class Document {

	// [id, name, description]

	protected String id;
	protected String name;
	protected String description;

	protected int chunks;
	protected int total;
	protected String status;
	protected String reason;

	// The file's own timestamps: created is the file birth time and
	// modified its last modification time; timestamp is when the
	// document was ingested (or last verified).
	protected Timestamp created;
	protected Timestamp modified;
	protected Timestamp timestamp;

	// The SHA-256 hex digest of the document's content, for
	// content-level dedup, and the document's tags, derived from
	// its import path.
	protected String sha256;
	protected List<String> tags;

	// Retrieval scope stamped by scoped imports. Null values are the
	// legacy, unscoped representation; they are only safe in a private
	// physical store.
	protected String knowledgebase;
	protected String organization;

	/**
	 * 
	 * @return
	 */
	public String getId() {
		return id;
	}

	/**
	 * 
	 * @param id
	 */
	public void setId(String id) {
		this.id = id;
	}

	/**
	 * 
	 * @return
	 */
	public String getName() {
		return name;
	}

	/**
	 * 
	 * @param name
	 */
	public void setName(String name) {
		this.name = name;
	}

	/**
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
	public void setDescription(String description) {
		this.description = description;
	}

	/**
	 * 
	 * @return
	 */
	public int getChunks() {
		return chunks;
	}

	/**
	 * 
	 * @param chunks
	 */
	public void setChunks(int chunks) {
		this.chunks = chunks;
	}

	/**
	 * 
	 * @return
	 */
	public int getTotal() {
		return total;
	}

	/**
	 * 
	 * @param total
	 */
	public void setTotal(int total) {
		this.total = total;
	}

	/**
	 * 
	 * @return
	 */
	public String getStatus() {
		return status;
	}

	/**
	 * 
	 * @param status
	 */
	public void setStatus(String status) {
		this.status = status;
	}

	/**
	 * 
	 * @return
	 */
	public String getReason() {
		return reason;
	}

	/**
	 * 
	 * @param reason
	 */
	public void setReason(String reason) {
		this.reason = reason;
	}

	/**
	 * 
	 * @return
	 */
	public Timestamp getCreated() {
		return created;
	}

	/**
	 * 
	 * @param created
	 */
	public void setCreated(Timestamp created) {
		this.created = created;
	}

	/**
	 * 
	 * @return
	 */
	public Timestamp getModified() {
		return modified;
	}

	/**
	 * 
	 * @param modified
	 */
	public void setModified(Timestamp modified) {
		this.modified = modified;
	}

	/**
	 * 
	 * @return
	 */
	public Timestamp getTimestamp() {
		return timestamp;
	}

	/**
	 * 
	 * @param timestamp
	 */
	public void setTimestamp(Timestamp timestamp) {
		this.timestamp = timestamp;
	}

	/**
	 * 
	 * @return
	 */
	public String getSha256() {
		return sha256;
	}

	/**
	 * 
	 * @param sha256
	 */
	public void setSha256(String sha256) {
		this.sha256 = sha256;
	}

	/**
	 * 
	 * @return
	 */
	public List<String> getTags() {
		return tags;
	}

	/**
	 * 
	 * @param tags
	 */
	public void setTags(List<String> tags) {
		this.tags = tags;
	}

	/**
	 * The canonical knowledge-base scope of this registration, or null
	 * for a legacy row in a private store.
	 *
	 * @return
	 */
	public String getKnowledgebase() {
		return knowledgebase;
	}

	/**
	 * @param knowledgebase
	 */
	public void setKnowledgebase(String knowledgebase) {
		this.knowledgebase = knowledgebase;
	}

	/**
	 * The organization scope of this registration, or null for a legacy row.
	 *
	 * @return
	 */
	public String getOrganization() {
		return organization;
	}

	/**
	 * @param organization
	 */
	public void setOrganization(String organization) {
		this.organization = organization;
	}

	/**
	 * 
	 * @param id
	 * @return
	 */
	public Document withId(String id) {
		this.id = id;
		return this;
	}

	/**
	 * 
	 * @param name
	 * @return
	 */
	public Document withName(String name) {
		this.name = name;
		return this;
	}

	/**
	 * 
	 * @param description
	 * @return
	 */
	public Document withDescription(String description) {
		this.description = description;
		return this;
	}

	/**
	 * 
	 * @param chunks
	 * @return
	 */
	public Document withChunks(int chunks) {
		this.chunks = chunks;
		return this;
	}

	/**
	 * 
	 * @param total
	 * @return
	 */
	public Document withTotal(int total) {
		this.total = total;
		return this;
	}

	/**
	 * 
	 * @param status
	 * @return
	 */
	public Document withStatus(String status) {
		this.status = status;
		return this;
	}

	/**
	 * 
	 * @param reason
	 * @return
	 */
	public Document withReason(String reason) {
		this.reason = reason;
		return this;
	}

	/**
	 * 
	 * @param created
	 * @return
	 */
	public Document withCreated(Timestamp created) {
		this.created = created;
		return this;
	}

	/**
	 * 
	 * @param modified
	 * @return
	 */
	public Document withModified(Timestamp modified) {
		this.modified = modified;
		return this;
	}

	/**
	 * 
	 * @param timestamp
	 * @return
	 */
	public Document withTimestamp(Timestamp timestamp) {
		this.timestamp = timestamp;
		return this;
	}

	/**
	 * 
	 * @param sha256
	 * @return
	 */
	public Document withSha256(String sha256) {
		this.sha256 = sha256;
		return this;
	}

	/**
	 * 
	 * @param tags
	 * @return
	 */
	public Document withTags(List<String> tags) {
		this.tags = tags;
		return this;
	}

	/**
	 * @param knowledgebase
	 * @return
	 */
	public Document withKnowledgebase(String knowledgebase) {
		this.knowledgebase = knowledgebase;
		return this;
	}

	/**
	 * @param organization
	 * @return
	 */
	public Document withOrganization(String organization) {
		this.organization = organization;
		return this;
	}

}
