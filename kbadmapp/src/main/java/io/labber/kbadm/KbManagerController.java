//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The knowledge base manager's endpoints: the store health of
 * every configured knowledge base, the creation options, and the
 * create/upgrade/repair actions on a knowledge base.
 *
 * @author john
 *
 */
@RestController
@RequestMapping("/api/kbmgr")
public class KbManagerController {

	@Autowired
	protected KbManagerService kbManagerService;

	public KbManagerController() {
	}

	/**
	 * The store health of every configured knowledge base: which
	 * lifecycle tables exist, the counts, the verdict breakdown and
	 * the overall verdict (ok / needs-repair / missing-tables).
	 *
	 * @return one health row per knowledge base
	 * @throws Exception
	 */
	@GetMapping("/status")
	public List<Map<String, Object>> status() throws Exception {
		return this.kbManagerService.listStatuses();
	}

	/**
	 * The creation options: the configured endpoints with their
	 * models, the datasources and the textsplitters a new knowledge
	 * base can bind.
	 *
	 * @return the option lists
	 * @throws Exception
	 */
	@GetMapping("/options")
	public Map<String, Object> options() throws Exception {
		return this.kbManagerService.creationOptions();
	}

	/**
	 * Create a new knowledge base: a PostgreSQL schema in the
	 * chosen datasource's database, the full init schema over it,
	 * and the config entries persisted to the live config file.
	 *
	 * @param body the request: "name" (required), optionally
	 * "datasource", "endpoint", "textsplitter", "embeddingModel",
	 * "model", "dimensions", "defaultChunkSize"
	 * @return the created knowledge base with its tables
	 * @throws Exception
	 */
	@PostMapping
	public Map<String, Object> create(
		@RequestBody Map<String, Object> body
	) throws Exception {
		return this.kbManagerService.createKnowledgebase(body);
	}

	/**
	 * Upgrade a knowledge base's store: the idempotent init schema
	 * runs again over it, so a store that has fallen behind the
	 * current lifecycle gains the missing tables.
	 *
	 * @param kb the knowledge base name
	 * @return the upgrade result with the tables created, if any
	 * @throws Exception
	 */
	@PostMapping("/{kb}/upgrade")
	public Map<String, Object> upgrade(
		@PathVariable("kb") String kb
	) throws Exception {
		return this.kbManagerService.upgradeKnowledgebase(kb);
	}

	/**
	 * Repair a knowledge base's store: broken chunk link sets are
	 * rebuilt from the stored chunks and orphaned chunk groups are
	 * re-registered as documents, both without re-embedding.
	 *
	 * @param kb the knowledge base name
	 * @return the repair summary with per-document details
	 * @throws Exception
	 */
	@PostMapping("/{kb}/repair")
	public Map<String, Object> repair(
		@PathVariable("kb") String kb
	) throws Exception {
		return this.kbManagerService.repairKnowledgebase(kb);
	}

	/**
	 * Errors travel to the manager UI as a JSON message under the
	 * request's status: 400 for bad input and unknown knowledge
	 * bases, 500 for everything that went wrong underneath.
	 *
	 * @param e the thrown exception
	 * @return the error body
	 */
	@ExceptionHandler(Exception.class)
	public ResponseEntity<Map<String, Object>> error(
		Exception e
	) {
		HttpStatus status = (e instanceof IllegalArgumentException)
			? HttpStatus.BAD_REQUEST
			: HttpStatus.INTERNAL_SERVER_ERROR;
		String message = (e.getMessage() == null)
			? e.getClass().getSimpleName()
			: e.getMessage();
		return ResponseEntity
			.status(status)
			.body(Map.of("message", message));
	}

}