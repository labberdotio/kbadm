
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.synchronize;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

/**
 * The import metadata that travels with a document into the
 * synchronization lifecycle: the document name it should be
 * registered under, the tags derived from its import path, the
 * file's own created/modified timestamps, and the optional SHA-256
 * hex digest of its content used for content-level dedup.
 *
 * A null context keeps the legacy behavior: the file name is the
 * document name and every timestamp is the ingest time.
 *
 * @author john
 *
 */
public class ImportContext {

	protected String name;
	protected List<String> tags;
	protected Timestamp created;
	protected Timestamp modified;
	protected String sha256;
	protected String knowledgebase;
	protected String organization;
	protected boolean sharedStore;

	/**
	 * 
	 */
	public ImportContext() {
		// 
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
	 * @param name
	 * @return
	 */
	public ImportContext withName(String name) {
		this.name = name;
		return this;
	}

	/**
	 * 
	 * @param tags
	 * @return
	 */
	public ImportContext withTags(List<String> tags) {
		this.tags = new ArrayList<String>(tags);
		return this;
	}

	/**
	 * 
	 * @param created
	 * @return
	 */
	public ImportContext withCreated(Timestamp created) {
		this.created = created;
		return this;
	}

	/**
	 * 
	 * @param modified
	 * @return
	 */
	public ImportContext withModified(Timestamp modified) {
		this.modified = modified;
		return this;
	}

	/**
	 * 
	 * @param sha256
	 * @return
	 */
	public ImportContext withSha256(String sha256) {
		this.sha256 = sha256;
		return this;
	}

	/**
	 * The canonical knowledge-base scope the import belongs to, or
	 * null for a legacy import without scope.
	 *
	 * @return
	 */
	public String getKnowledgebase() {
		return knowledgebase;
	}

	/**
	 * 
	 * @param knowledgebase
	 */
	public void setKnowledgebase(String knowledgebase) {
		this.knowledgebase = knowledgebase;
	}

	/**
	 * The organization scope the import belongs to, or null for a
	 * legacy import without scope.
	 *
	 * @return
	 */
	public String getOrganization() {
		return organization;
	}

	/**
	 * 
	 * @param organization
	 */
	public void setOrganization(String organization) {
		this.organization = organization;
	}

	/**
	 * Whether the target store is a shared physical store, where
	 * every registry row and chunk must carry the exact organization
	 * scope. A private store keeps its legacy unscoped rows.
	 *
	 * @return
	 */
	public boolean isSharedStore() {
		return sharedStore;
	}

	/**
	 * 
	 * @param sharedStore
	 */
	public void setSharedStore(boolean sharedStore) {
		this.sharedStore = sharedStore;
	}

	/**
	 * 
	 * @param knowledgebase
	 * @return
	 */
	public ImportContext withKnowledgebase(String knowledgebase) {
		this.knowledgebase = knowledgebase;
		return this;
	}

	/**
	 * 
	 * @param organization
	 * @return
	 */
	public ImportContext withOrganization(String organization) {
		this.organization = organization;
		return this;
	}

	/**
	 * 
	 * @param sharedStore
	 * @return
	 */
	public ImportContext withSharedStore(boolean sharedStore) {
		this.sharedStore = sharedStore;
		return this;
	}

	/**
	 * Whether the context carries a complete retrieval scope: both a
	 * knowledge-base name and an organization.
	 *
	 * @return
	 */
	public boolean isScoped() {
		return (knowledgebase != null) && !knowledgebase.trim().isEmpty()
			&& (organization != null) && !organization.trim().isEmpty();
	}

}