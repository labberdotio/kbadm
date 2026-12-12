//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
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
 * figures survive the scan. A request may carry several "file"
 * parts - a PDF's rendered pages in order - which are stitched
 * into a single scanned document.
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
	 * Scan uploaded image(s) into a knowledge base. The multipart
	 * parts named "file" carry the images; one image saves as one
	 * document, while several parts are transcribed in order and
	 * stitched into a single document named after the "name" field
	 * (the client posts a PDF's rendered pages this way). Returns
	 * the saved document's verdict with the transcription's
	 * character count.
	 *
	 * @param kb the knowledge base name
	 * @param files the uploaded images, in page order when several
	 * @param name the document name, or null to use the file name
	 * @return
	 * @throws Exception
	 */
	@PostMapping("/scan/{kb}")
	public Map<String, Object> scan(
		@PathVariable("kb") String kb,
		@RequestParam("file") List<MultipartFile> files,
		@RequestParam(value = "name", required = false) String name
	) throws Exception {

		if( (files == null) || files.isEmpty() ) {
			throw new IllegalArgumentException("No image uploaded.");
		}

		List<byte[]> pages = new ArrayList<byte[]>();
		String mimeType = null;

		for( MultipartFile file : files ) {

			if( (file == null) || file.isEmpty() ) {
				throw new IllegalArgumentException(
					"One of the uploaded images is empty."
				);
			}

			String partType = file.getContentType();

			if( (partType == null) || (!partType.startsWith("image/")) ) {
				throw new IllegalArgumentException(
					"Only image uploads can be scanned, got: " + partType
				);
			}

			if( mimeType == null ) {
				mimeType = partType;
			}

			pages.add(file.getBytes());

		}

		String document = this.sanitizeName(
			(name == null) ? files.get(0).getOriginalFilename() : name
		);

		final long started = System.currentTimeMillis();
		Map<String, Object> result;

		try {

			if( pages.size() == 1 ) {
				result = this.chatService.scan(
					kb, document, pages.get(0), mimeType
				);
			} else {
				result = this.chatService.scanPages(
					kb, document, pages, mimeType
				);
			}

		} catch( Exception e ) {

			// The client may already be gone by now (a long scan
			// outlives the browser's patience), but the reason is
			// logged for diagnosis either way.
			System.out.println(
				" Scan request failed: " + kb + " / " + document
					+ " (" + pages.size() + " images) after "
					+ ((System.currentTimeMillis() - started) / 1000)
					+ "s: " + e.getMessage()
			);
			throw e;

		}

		System.out.println(
			" Scan request done: " + kb + " / " + document
				+ " (" + pages.size() + " images) in "
				+ ((System.currentTimeMillis() - started) / 1000) + "s"
		);

		return result;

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