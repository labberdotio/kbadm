
// 
// Copyright (c) 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.driver;

import java.util.Collection;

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
