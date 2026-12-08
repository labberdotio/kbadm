
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.driver;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.core.JdbcTemplate;

import io.labber.kbadm.KBException;
import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.store.IStore;
import io.labber.kbadm.store.IStoreConfig;
import io.labber.kbadm.store.IStoreMetadata;

/**
 * 
 * @author john
 *
 */
public interface IDriver {

	/**
	 * 
	 * @return
	 */
	public IStore getStore();

	/**
	 * 
	 * @return
	 */
	public IStoreConfig getConfig();

	/**
	 * 
	 * @return
	 */
	public IStoreMetadata getMetadata();

	/**
	 * 
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Collection<Document> getDocuments(
		String document
	) throws KBException;

	/**
	 * List all documents registered in this store's document registry,
	 * newest first.
	 *
	 * @return
	 * @throws KBException
	 */
	public Collection<Document> listDocuments(
	) throws KBException;

	/**
	 * Find one registered document by its UUID.
	 *
	 * @param id the document UUID
	 * @return the document, or null when the id is not registered
	 * @throws KBException
	 */
	public Document findDocument(
		String id
	) throws KBException;

	/**
	 * 
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Collection<Chunk> getChunks(
		String document
	) throws KBException;

	/**
	 * 
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Collection<Chunk> getChunks(
		Document document
	) throws KBException;

	/**
	 * 
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Collection<DocumentChunk> getDocumentChunks(
		Document document
	) throws KBException;

	/**
	 * Insert a document row into the document store. The document is
	 * expected to carry an id (UUID), a name, and the validator's
	 * status/reason verdict.
	 *
	 * @param document
	 * @throws KBException
	 */
	public void insertDocument(
		Document document
	) throws KBException;

	/**
	 * Insert one document chunk link row, linking a document to one of
	 * its vector chunks.
	 *
	 * @param documentChunk
	 * @throws KBException
	 */
	public void insertDocumentChunk(
		DocumentChunk documentChunk
	) throws KBException;

	/**
	 * Delete the document row from the document store.
	 *
	 * @param document
	 * @throws KBException
	 */
	public void deleteDocument(
		Document document
	) throws KBException;

	/**
	 * Delete the document chunk link rows of a document.
	 *
	 * @param document
	 * @throws KBException
	 */
	public void deleteDocumentChunks(
		Document document
	) throws KBException;

	/**
	 * Delete the vector chunk rows stamped with the given source
	 * document name.
	 *
	 * @param document
	 * @throws KBException
	 */
	public void deleteChunks(
		String document
	) throws KBException;

	/**
	 * Delete specific vector chunk rows by their ids. The
	 * copy-on-write reconcile path embeds the fresh chunks before
	 * dropping the superseded ones, and the fresh rows carry the
	 * same source name, so the stale rows have to be named by id.
	 *
	 * @param ids the vector row ids
	 * @throws KBException
	 */
	public void deleteChunks(
		Collection<String> ids
	) throws KBException;

	/**
	 * Find one registered document by the SHA-256 hex digest of its
	 * content, for content-level dedup, or null when no document
	 * with that hash is registered. Backends without a document
	 * registry do not support the lookup and return null.
	 *
	 * @param sha256 the content hash
	 * @return
	 * @throws KBException
	 */
	public default Document findDocumentBySha256(
		String sha256
	) throws KBException {
		return null;
	}

	/**
	 * Replace the tag links of a document: the document's tags are
	 * registered in the store's tag table and linked to the
	 * document, replacing any previous link set. Backends without a
	 * document registry ignore the call.
	 *
	 * @param document the registered document
	 * @param tags the document's tags
	 * @throws KBException
	 */
	public default void saveTags(
		Document document, 
		Collection<String> tags
	) throws KBException {
		// Backends without a document registry have no tag tables.
	}

	/**
	 * The tags linked to a registered document, in the store's tag
	 * table. Backends without a document registry return an empty
	 * collection.
	 *
	 * @param document the registered document
	 * @return
	 * @throws KBException
	 */
	public default Collection<String> getTags(
		Document document
	) throws KBException {
		return new ArrayList<String>();
	}

	/**
	 * The tags registered in the store's tag table, each with the
	 * number of documents linked to it, keyed by tag name.
	 * Backends without a document registry return an empty map.
	 *
	 * @return tag name to document count
	 * @throws KBException
	 */
	public default Map<String, Long> tagCounts(
	) throws KBException {
		return new LinkedHashMap<String, Long>();
	}

	/**
	 * Update an already registered document row in place: the
	 * validator verdict, the import metadata (timestamps, content
	 * hash, tags), with null values left as they are stored.
	 * Backends without a document registry ignore the call.
	 *
	 * @param document the document row to update
	 * @throws KBException
	 */
	public default void updateDocument(
		Document document
	) throws KBException {
		// Backends without a document registry have no rows to update.
	}

	/**
	 * 
	 * @return
	 * @throws KBException
	 */
	public ChatClient chatClient(
	) throws KBException;
	

	/**
	 * 
	 * @return
	 * @throws KBException
	 */
	public VectorStore vectorStore(
	) throws KBException;

	/**
	 * The JDBC template over the store's datasource, for the SQL
	 * lifecycle tables and adjacent SQL-backed state (like the chat
	 * history). Null on backends without a JDBC datasource.
	 *
	 * @return
	 */
	public JdbcTemplate jdbcTemplate(
	);

	/**
	 * 
	 * @param embeddingModel
	 * @return
	 * @throws KBException
	 */
	// public VectorStore vectorStore(
	// 	EmbeddingModel embeddingModel
	// ) throws KBException;

}
