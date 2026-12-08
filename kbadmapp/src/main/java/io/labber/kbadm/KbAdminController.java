
//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.labber.kbadm.model.Document;

/**
 * Read/manage endpoints for the admin UI: list the configured
 * knowledge bases and manage the documents registered in one.
 *
 * @author john
 *
 */
@RestController
@RequestMapping("/api/kbs")
public class KbAdminController {

	@Autowired
	protected KBService kbService;

	public KbAdminController() {
	}

	/**
	 * List the configured knowledge bases with the endpoint,
	 * vectorstore and textsplitter each one binds.
	 *
	 * @return one summary row per knowledge base
	 * @throws Exception
	 */
	@GetMapping
	public List<Map<String, Object>> list() throws Exception {
		return this.kbService.listKnowledgebases();
	}

	/**
	 * List the documents registered in a knowledge base, newest
	 * first, with their validator verdicts.
	 *
	 * @param kb the knowledge base name
	 * @return the registered documents
	 * @throws Exception
	 */
	@GetMapping("/{kb}/documents")
	public List<Document> documents(
		@PathVariable("kb") String kb
	) throws Exception {
		return this.kbService.listDocuments(kb);
	}

	/**
	 * Delete a registered document from a knowledge base: its chunk
	 * link rows, its vector chunk rows and its document row.
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @throws Exception
	 */
	@DeleteMapping("/{kb}/documents/{id}")
	public void deleteDocument(
		@PathVariable("kb") String kb, 
		@PathVariable("id") String id
	) throws Exception {
		this.kbService.deleteDocument(kb, id);
	}

	/**
	 * Get the text of a registered document: its chunks read from
	 * the vector store, ordered by their chunk_index metadata and
	 * concatenated, with the document's verdict alongside.
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @return the document's id, name, status, chunk count and text
	 * @throws Exception
	 */
	@GetMapping("/{kb}/documents/{id}")
	public Map<String, Object> documentText(
		@PathVariable("kb") String kb, 
		@PathVariable("id") String id
	) throws Exception {
		return this.kbService.getDocumentText(kb, id);
	}

	/**
	 * Replace the tags of a registered document. The request body
	 * carries the new tag set under "tags"; an empty list clears
	 * the document's tags.
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @param body the request body, the tags under "tags"
	 * @return the updated document
	 * @throws Exception
	 */
	@PutMapping("/{kb}/documents/{id}/tags")
	public Document setDocumentTags(
		@PathVariable("kb") String kb, 
		@PathVariable("id") String id, 
		@RequestBody Map<String, List<String>> body
	) throws Exception {
		return this.kbService.setDocumentTags(
			kb, 
			id, 
			body == null ? null : body.get("tags")
		);
	}

	/**
	 * Save the edited text of a registered document through the
	 * document lifecycle: the stored chunks are reconciled against
	 * the new text and drifted or broken chunk sets are dropped and
	 * re-ingested. The request body carries the text under "text".
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @param body the request body, the text under "text"
	 * @return the updated document with its validator verdict
	 * @throws Exception
	 */
	@PutMapping("/{kb}/documents/{id}")
	public Document saveDocumentText(
		@PathVariable("kb") String kb, 
		@PathVariable("id") String id, 
		@RequestBody Map<String, String> body
	) throws Exception {
		return this.kbService.saveDocumentText(
			kb, 
			id, 
			body == null ? null : body.get("text")
		);
	}

}