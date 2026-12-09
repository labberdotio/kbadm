//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm;

import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import io.labber.kbadm.synchronize.ImportContext;

/**
 * The document upload endpoint: sync scripts on remote hosts post
 * file contents with their import metadata (path-derived tags, the
 * file's created/modified times, and an optional content hash) and
 * the document runs the full kbadm lifecycle in the target
 * knowledge base. The server never reads the remote file system.
 *
 * @author john
 *
 */
@RestController
public class ImportController {

	@Autowired
	protected KBService kbService;

	public ImportController() {
	}

	/**
	 * Import one uploaded document into a knowledge base. The
	 * multipart part "file" carries the document; the form fields
	 * carry the import metadata: "tags" (comma-separated, derived
	 * from the document's path on the source host), "created" and
	 * "modified" (the file's Unix timestamps in seconds), and
	 * "sha256" (the content hash, computed server-side when
	 * absent). Returns the action taken (ingested, reconciled, or
	 * skipped) with the document's validator verdict.
	 *
	 * @param kb the knowledge base name
	 * @param file the uploaded document
	 * @param tags the comma-separated path-derived tags
	 * @param created the file's birth time in Unix seconds
	 * @param modified the file's modification time in Unix seconds
	 * @param sha256 the content hash, or null
	 * @return
	 * @throws Exception
	 */
	@PostMapping("/import/{kb}")
	public Map<String, Object> importDocument(
		@PathVariable("kb") String kb, 
		@RequestParam("file") MultipartFile file, 
		@RequestParam(value = "tags", required = false) String tags, 
		@RequestParam(value = "created", required = false) Long created, 
		@RequestParam(value = "modified", required = false) Long modified, 
		@RequestParam(value = "sha256", required = false) String sha256
	) throws Exception {

		if( (file == null) || file.isEmpty() ) {
			throw new IllegalArgumentException("No document file uploaded.");
		}

		String name = this.sanitizeName(file.getOriginalFilename());

		File tempFile = File.createTempFile("kbadm_import_", "_" + name);
		try {
			file.transferTo(tempFile);

			// The content hash is the dedup key; compute it
			// server-side when the upload does not carry one.
			if( (sha256 == null) || (sha256.trim().isEmpty()) ) {
				sha256 = this.sha256(tempFile);
			}

			ImportContext context = new ImportContext()
				.withName(name)
				.withTags(this.parseTags(tags))
				.withCreated(this.toTimestamp(created))
				.withModified(this.toTimestamp(modified))
				.withSha256(sha256);

			return this.kbService.importDocument(kb, tempFile, context);
		} finally {
			if( !tempFile.delete() ) {
				tempFile.deleteOnExit();
			}
		}

	}

	/**
	 * The SHA-256 hex digest of a file's content, read in chunks so
	 * large uploads do not need to fit in memory.
	 *
	 * @param file the file to hash
	 * @return
	 * @throws Exception
	 */
	protected String sha256(
		File file
	) throws Exception {

		MessageDigest digest = MessageDigest.getInstance("SHA-256");

		try( java.io.InputStream in = Files.newInputStream(file.toPath()) ) {
			byte[] buffer = new byte[65536];
			int read;
			while( (read = in.read(buffer)) >= 0 ) {
				digest.update(buffer, 0, read);
			}
		}

		StringBuilder hex = new StringBuilder();
		for( byte b : digest.digest() ) {
			hex.append(String.format("%02x", b));
		}

		return hex.toString();

	}

	/**
	 * Reduce an uploaded file name to its base name; the path of
	 * the source file system carries no meaning on the server.
	 *
	 * @param name the uploaded file's original name
	 * @return the base name, or "document" when it is absent
	 */
	protected String sanitizeName(
		String name
	) {

		if( (name == null) || (name.trim().isEmpty()) ) {
			return "document";
		}

		String base = new File(name.replace('\\', '/')).getName().trim();

		return base.isEmpty() ? "document" : base;

	}

	/**
	 * Parse the comma-separated tag form field into a tag list;
	 * empty entries and stray commas inside entries are dropped.
	 *
	 * @param tags the comma-separated tags
	 * @return the tag list, never null
	 */
	protected List<String> parseTags(
		String tags
	) {

		List<String> parsed = new ArrayList<String>();

		if( (tags == null) || (tags.trim().isEmpty()) ) {
			return parsed;
		}

		for( String tag : tags.split(",") ) {
			String cleaned = tag.replace(",", "").trim();
			if( !cleaned.isEmpty() ) {
				parsed.add(cleaned);
			}
		}

		return parsed;

	}

	/**
	 * Convert a Unix timestamp in seconds to a Timestamp, or null
	 * when the value is absent.
	 *
	 * @param epochSeconds
	 * @return
	 */
	protected Timestamp toTimestamp(
		Long epochSeconds
	) {

		if( epochSeconds == null ) {
			return null;
		}

		return new Timestamp(epochSeconds * 1000L);

	}

}