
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

	private boolean saveToKb;

	private String chatId;

	private String kb;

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
	 * Save the image attachments into the knowledge base as
	 * documents: each image is transcribed by the vision model and
	 * the transcription goes through the full document lifecycle.
	 * Off by default, so casual image questions do not accumulate in
	 * the KB.
	 * 
	 * @return
	 */
	public boolean isSaveToKb() {
		return saveToKb;
	}

	/**
	 * 
	 * @param saveToKb
	 */
	public void setSaveToKb(
		boolean saveToKb
	) {
		this.saveToKb = saveToKb;
	}

	/**
	 * The chat this request belongs to: the UUID of the chat the
	 * server reported when the chat was created, so the conversation
	 * continues with its stored history. Null or invalid starts a new
	 * chat; the server reports the new chat's id through the stream's
	 * first event.
	 * 
	 * @return
	 */
	public String getChatId() {
		return chatId;
	}

	/**
	 * 
	 * @param chatId
	 */
	public void setChatId(
		String chatId
	) {
		this.chatId = chatId;
	}

	/**
	 * The knowledge base the chat answers from: its vector store
	 * and its chat memory. Null or empty falls back to the
	 * configured default (kbadm.chat.kb).
	 * 
	 * @return
	 */
	public String getKb() {
		return kb;
	}

	/**
	 * 
	 * @param kb
	 */
	public void setKb(
		String kb
	) {
		this.kb = kb;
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
