//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm;

import java.io.File;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import io.labber.kbadm.chat.ChatService;

/**
 * The scan endpoint: clients post scanned images (photos of bills,
 * receipts or pages) and the knowledge base's vision model
 * transcribes each image faithfully; the transcription is saved
 * into the target knowledge base through the full document
 * lifecycle. PDFs are rendered to page images client-side before
 * upload, so the server only ever sees images and tables and
 * figures survive the scan.
 *
 * @author john
 *
 */
@RestController
public class ScanController {

	@Autowired
	protected ChatService chatService;

	public ScanController() {
	}

	/**
	 * Scan one uploaded image into a knowledge base. The multipart
	 * part "file" carries the image; the form field "name" may carry
	 * the document name (the client derives one from the source
	 * file's name and page number for rendered PDF pages). Returns
	 * the saved document's verdict with the transcription's
	 * character count.
	 *
	 * @param kb the knowledge base name
	 * @param file the uploaded image
	 * @param name the document name, or null to use the file name
	 * @return
	 * @throws Exception
	 */
	@PostMapping("/scan/{kb}")
	public Map<String, Object> scan(
		@PathVariable("kb") String kb,
		@RequestParam("file") MultipartFile file,
		@RequestParam(value = "name", required = false) String name
	) throws Exception {

		if( (file == null) || file.isEmpty() ) {
			throw new IllegalArgumentException("No image uploaded.");
		}

		String mimeType = file.getContentType();

		if( (mimeType == null) || (!mimeType.startsWith("image/")) ) {
			throw new IllegalArgumentException(
				"Only image uploads can be scanned, got: " + mimeType
			);
		}

		String document = this.sanitizeName(
			(name == null) ? file.getOriginalFilename() : name
		);

		return this.chatService.scan(kb, document, file.getBytes(), mimeType);

	}

	/**
	 * Reduce a document name to its base name; the path of the
	 * source file system carries no meaning on the server.
	 *
	 * @param name the document name
	 * @return the base name, or "scan" when it is absent
	 */
	protected String sanitizeName(
		String name
	) {

		if( (name == null) || (name.trim().isEmpty()) ) {
			return "scan";
		}

		String base = new File(name.replace('\\', '/')).getName().trim();

		return base.isEmpty() ? "scan" : base;

	}

}