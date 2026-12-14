
//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.Base64;

import org.springframework.ai.content.Media;
import org.springframework.util.MimeTypeUtils;
import org.springframework.util.StringUtils;

/**
 * A file attached to a chat prompt. The bytes travel base64 encoded in the
 * JSON request body, optionally with the data URL prefix
 * (data:image/png;base64,...) which is stripped before decoding. Only images
 * are forwarded to the model; the vision model reads them directly, so no
 * OCR is involved.
 * 
 * @author john
 *
 */
public class ChatAttachment {

	private String name;
	private String mimeType;
	private String data;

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
	public void setName(
		String name
	) {
		this.name = name;
	}

	/**
	 * 
	 * @return
	 */
	public String getMimeType() {
		return mimeType;
	}

	/**
	 * 
	 * @param mimeType
	 */
	public void setMimeType(
		String mimeType
	) {
		this.mimeType = mimeType;
	}

	/**
	 * 
	 * @return
	 */
	public String getData() {
		return data;
	}

	/**
	 * 
	 * @param data
	 */
	public void setData(
		String data
	) {
		this.data = data;
	}

	/**
	 * The mime type to use for the media: the explicit value when present,
	 * else the one encoded in the data URL prefix, else image/png.
	 * 
	 * @return the effective mime type
	 */
	public String effectiveMimeType() {
		if( StringUtils.hasText(this.mimeType) ) {
			return this.mimeType;
		}
		if( this.data != null && this.data.startsWith("data:") ) {
			int semicolon = this.data.indexOf(';');
			if( semicolon > 5 ) {
				return this.data.substring(5, semicolon);
			}
		}
		return "image/png";
	}

	/**
	 * 
	 * @return true when the attachment is an image
	 */
	public boolean isImage() {
		return this.effectiveMimeType().startsWith("image/");
	}

	/**
	 * Decode the base64 payload into a Spring AI Media instance that the
	 * chat model call sends to the OpenAI compatible endpoint as an image
	 * content part.
	 * 
	 * @return the media, null when the payload is absent or corrupt
	 */
	public Media toMedia() {
		if( !StringUtils.hasText(this.data) ) {
			return null;
		}
		String payload = this.data;
		if( payload.startsWith("data:") ) {
			int comma = payload.indexOf(',');
			if( comma >= 0 ) {
				payload = payload.substring(comma + 1);
			}
		}
		try {
			// the MIME decoder tolerates the line breaks some encoders
			// insert into base64 output
			byte[] bytes = Base64.getMimeDecoder().decode(payload);
			return Media.builder()
				.mimeType(MimeTypeUtils.parseMimeType(this.effectiveMimeType()))
				.data(bytes)
				.name(this.name)
				.build();
		} catch( Exception e ) {
			return null;
		}
	}

}
