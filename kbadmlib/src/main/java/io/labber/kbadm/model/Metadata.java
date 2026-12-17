package io.labber.kbadm.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.labber.kbadm.KBException;

public class Metadata {

	protected int chunk_index;
	protected int total_chunks;

	protected String source;
	protected String parent_document_id;

	// The document's tags, stamped by imports that carry them;
	// chunks ingested before the tag lifecycle do not have them.
	protected List<String> tags;

	/**
	 * 
	 * @param chunk
	 * @throws KBException
	 */
	@SuppressWarnings("unchecked")
	public Metadata(
		Chunk chunk
	) throws KBException {

		ObjectMapper mapper = new ObjectMapper();

		Map<String, Object> metadata;
		try {
			metadata = mapper.readValue(chunk.getMetadata(), Map.class);
		} catch (JsonProcessingException e) {
			throw new KBException(e);
		}

		this.init(metadata);

	}

	/**
	 * 
	 * @param metadatajson
	 * @throws KBException
	 */
	@SuppressWarnings("unchecked")
	public Metadata(
		String metadatajson
	) throws KBException {

		ObjectMapper mapper = new ObjectMapper();

		Map<String, Object> metadata;
		try {
			metadata = mapper.readValue(metadatajson, Map.class);
		} catch (JsonProcessingException e) {
			throw new KBException(e);
		}

		this.init(metadata);

	}

	/**
	 * Read the lifecycle fields out of a parsed metadata map; the
	 * tags are optional and read tolerantly, as either a JSON array
	 * or a comma-separated string.
	 *
	 * @param metadata
	 * @throws KBException
	 */
	@SuppressWarnings("unchecked")
	protected void init(
		Map<String, Object> metadata
	) throws KBException {

		this.chunk_index = Integer.parseInt(metadata.get("chunk_index").toString());
		this.total_chunks = Integer.parseInt(metadata.get("total_chunks").toString());

		this.source = metadata.get("source").toString();
		this.parent_document_id = metadata.get("parent_document_id").toString();

		Object tags = metadata.get("tags");
		if( tags != null ) {
			this.tags = new ArrayList<String>();
			if( tags instanceof List ) {
				for( Object tag : (List<Object>) tags ) {
					if( (tag != null) && !tag.toString().trim().isEmpty() ) {
						this.tags.add(tag.toString().trim());
					}
				}
			} else {
				for( String tag : tags.toString().split(",") ) {
					if( !tag.trim().isEmpty() ) {
						this.tags.add(tag.trim());
					}
				}
			}
		}

	}

	/**
	 * 
	 * @return
	 */
	public int getChunkIndex() {
		return chunk_index;
	}

	/**
	 * 
	 * @return
	 */
	public int getTotalChunks() {
		return total_chunks;
	}

	/**
	 * 
	 * @return
	 */
	public String getSource() {
		return source;
	}

	/**
	 * 
	 * @return
	 */
	public String getParentDocumentId() {
		return parent_document_id;
	}

	/**
	 * The document's tags, or null when the chunk was ingested
	 * without them.
	 *
	 * @return
	 */
	public List<String> getTags() {
		return tags;
	}

}
