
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

}