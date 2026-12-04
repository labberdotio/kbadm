
//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.List;

/**
 * 
 * @author john
 *
 */
public class ChatRequest {

	private String prompt;

	private List<ChatAttachment> attachments;

	/**
	 * 
	 * @return
	 */
	public String getPrompt() {
		return prompt;
	}

	/**
	 * 
	 * @param prompt
	 */
	public void setPrompt(
		String prompt
	) {
		this.prompt = prompt;
	}

	/**
	 * The files attached to the prompt (images the vision model reads
	 * directly); may be null or empty.
	 * 
	 * @return
	 */
	public List<ChatAttachment> getAttachments() {
		return attachments;
	}

	/**
	 * 
	 * @param attachments
	 */
	public void setAttachments(
		List<ChatAttachment> attachments
	) {
		this.attachments = attachments;
	}

	/**
	 * 
	 * @return
	 */
	@Deprecated
	public String getMessage() {
		return prompt;
	}

}
