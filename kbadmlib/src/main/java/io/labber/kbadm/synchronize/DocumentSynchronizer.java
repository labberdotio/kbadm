
// 
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.synchronize;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TextSplitter;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.core.io.FileSystemResource;

import io.labber.kbadm.KBException;
import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.model.Chunk;
import io.labber.kbadm.model.Document;
import io.labber.kbadm.model.DocumentChunk;
import io.labber.kbadm.model.Metadata;
import io.labber.kbadm.store.IStore;
import io.labber.kbadm.validator.DocumentValidator;

/**
 * 
 * @author john
 *
 */
public class DocumentSynchronizer implements IDocumentSynchronizer {

	int chunkSize;
	int minChunkSizeChars;
	int minChunkLengthToEmbed;
	int maxNumChunks;
	boolean keepSeparator;

	// @Autowired
	// protected VectorStore vectorStore;

	IStore store = null;
	IDriver driver = null;

	/**
	 * 
	 * @param store
	 * @param driver
	 */
	public DocumentSynchronizer(
		IStore store, 
		IDriver driver
	) {
		this(store, driver, 0, 0, 0, 0, true);
	}

	/**
	 * Build a synchronizer with an explicit text splitting
	 * configuration; a chunkSize of zero or less selects the
	 * TokenTextSplitter defaults.
	 *
	 * @param store
	 * @param driver
	 * @param chunkSize
	 * @param minChunkSizeChars
	 * @param minChunkLengthToEmbed
	 * @param maxNumChunks
	 * @param keepSeparator
	 */
	public DocumentSynchronizer(
		IStore store, 
		IDriver driver, 
		int chunkSize, 
		int minChunkSizeChars, 
		int minChunkLengthToEmbed, 
		int maxNumChunks, 
		boolean keepSeparator
	) {
		this.store = store;
		this.driver = driver;
		this.chunkSize = chunkSize;
		this.minChunkSizeChars = minChunkSizeChars;
		this.minChunkLengthToEmbed = minChunkLengthToEmbed;
		this.maxNumChunks = maxNumChunks;
		this.keepSeparator = keepSeparator;
	}

	/**
	 * Synchronize a document into the store from a file: ingest the
	 * file into the vector store when the document is not yet
	 * registered, then validate its chunks and register the document
	 * row with its chunk links. Returns the validated document with
	 * its status/reason verdict.
	 *
	 * @param file
	 * @return
	 * @throws KBException
	 */
	public Document synchronize(
		File file
	) throws KBException {

		if( file == null ) {
			throw new KBException("File does not exist.");
		}

		if( !file.exists() ) {
			throw new KBException("File " + file.getAbsolutePath() + " does not exist.");
		}

		if( !file.isFile() ) {
			throw new KBException("File " + file.getAbsolutePath() + " is not a file.");
		}

		if( !file.canRead() ) {
			throw new KBException("File " + file.getAbsolutePath() + " is not readable.");
		}

		String document = file.getName();

		// Ingest the file into the vector store when the document is
		// not yet registered in the document store; re-uploads skip
		// the ingest until repair-on-reupload lands.
		Collection<Document> documents = this.getDriver().getDocuments(document);
		if( (documents == null) || (documents.size() == 0) ) {
			this.ingestDocument(file);
		}

		// Validate the document's chunks against the vector store and
		// register the document, with its chunk links, when it is not
		// yet in the document store.
		Document cdocument = this.synchronizeDocument(document);
		System.out.println(" Chunk check for document: " + document + ": " + cdocument.getStatus().toString() + ", " + cdocument.getReason().toString());

		return cdocument;

	}

	/**
	 * 
	 * @param file
	 * @throws KBException
	 */
	public void synchronize(
		String file
	) throws KBException {

		if( file == null ) {
			throw new KBException("File does not exist.");
		}

		this.synchronize(new File(file));
	}

	/**
	 * 
	 * @param files
	 * @throws KBException
	 */
	public void synchronize(
		List<File> files
	) throws KBException {

		if( files == null ) {
			throw new KBException("Files does not exist.");
		}

		for( File file : files ) {
			this.synchronize(file);
		}
	}

	/**
	 * 
	 * @param files
	 * @throws KBException
	 */
	public void synchronize(
		String[] files
	) throws KBException {

		if( files == null ) {
			throw new KBException("Files does not exist.");
		}

		for( String file : files ) {
			this.synchronize(new File(file));
		}
	}

	/**
	 * Ingest a file into the vector store: extract its text with
	 * Tika, split it into chunks, stamp every chunk with the
	 * source/parent_document_id/chunk_index/total_chunks metadata the
	 * document lifecycle expects, and embed the chunks through the
	 * driver's vector store. The document row and the chunk links are
	 * registered afterwards by synchronizeDocument(); this method only
	 * writes the vector rows.
	 *
	 * @param file
	 * @throws KBException
	 */
	public void ingestDocument(
		File file
	) throws KBException {

		if( file == null ) {
			throw new KBException("File does not exist.");
		}

		if( !file.exists() ) {
			throw new KBException("File " + file.getAbsolutePath() + " does not exist.");
		}

		if( !file.isFile() ) {
			throw new KBException("File " + file.getAbsolutePath() + " is not a file.");
		}

		if( !file.canRead() ) {
			throw new KBException("File " + file.getAbsolutePath() + " is not readable.");
		}

		String document = file.getName();

		if( file.length() == 0 ) {
			// An empty file has no text to embed; like a document
			// without chunks, it stays unregistered.
			System.out.println(" Document " + document + " is empty, skip ingest");
			return;
		}

		// Extract the text with Tika.
		List<org.springframework.ai.document.Document> documents = new TikaDocumentReader(
			new FileSystemResource(file)
		).get();

		StringBuilder text = new StringBuilder();
		if( documents != null ) {
			for( org.springframework.ai.document.Document largeDocument : documents ) {
				if( largeDocument == null || (largeDocument.getText() == null) ) {
					continue;
				}
				if( text.length() > 0 ) {
					text.append("\n\n");
				}
				text.append(
					largeDocument.getText()
				);
			}
		}

		this.ingestText(document, text.toString());

	}

	/**
	 * Ingest text into the vector store: split it into chunks, stamp
	 * every chunk with the source/parent_document_id/chunk_index/
	 * total_chunks metadata the document lifecycle expects, and
	 * embed the chunks through the driver's vector store. The
	 * document row and the chunk links are registered afterwards by
	 * synchronizeDocument(); this method only writes the vector rows.
	 *
	 * @param document the document name, which doubles as the source
	 * @param text the document text
	 * @throws KBException
	 */
	public void ingestText(
		String document, 
		String text
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document does not exist.");
		}

		if( (text == null) || (text.trim().isEmpty()) ) {
			// No text to embed; the document stays unregistered until
			// its chunks exist in the vector store.
			System.out.println(" Document " + document + " has no text, skip ingest");
			return;
		}

		String documentId = UUID.randomUUID().toString();

		// Split the text into chunks.
		TextSplitter textSplitter = new TokenTextSplitter();
		if( this.chunkSize > 0 ) {
			textSplitter = TokenTextSplitter.builder()
				.withChunkSize(this.chunkSize)
				.withMinChunkSizeChars(this.minChunkSizeChars)
				.withMinChunkLengthToEmbed(this.minChunkLengthToEmbed)
				.withMaxNumChunks(this.maxNumChunks)
				.withKeepSeparator(this.keepSeparator)
				.build();
		}

		List<org.springframework.ai.document.Document> splitDocuments = textSplitter.apply(
			List.of(
				new org.springframework.ai.document.Document(text)
			)
		);

		if( splitDocuments.isEmpty() ) {
			System.out.println(" Document " + document + " has no chunks, skip ingest");
			return;
		}

		// Stamp every chunk with the lifecycle metadata.
		int totalChunks = splitDocuments.size();
		for( int i = 0; i < totalChunks; i++ ) {
			org.springframework.ai.document.Document chunk = splitDocuments.get(i);
			Map<String, Object> metadata = chunk.getMetadata();
			metadata.put("source", document);
			metadata.put("parent_document_id", documentId);
			metadata.put("chunk_index", i);
			metadata.put("total_chunks", totalChunks);
		}

		// Embed the chunks through the driver's vector store.
		this.getDriver().vectorStore().add(splitDocuments);

	}

	/**
	 * Synchronize a text document into the store: when the document
	 * is not yet registered, ingest the text (split, stamp metadata,
	 * embed), then validate its chunks and register the document row
	 * with its chunk links, like synchronize(File) does for files.
	 * Returns the validated document with its status/reason verdict.
	 *
	 * @param document the document name, which doubles as the source
	 * @param text the document text
	 * @return
	 * @throws KBException
	 */
	public Document synchronizeText(
		String document, 
		String text
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document does not exist.");
		}

		// Ingest the text when the document is not yet registered in
		// the document store; re-uploads skip the ingest until
		// repair-on-reupload lands.
		Collection<Document> documents = this.getDriver().getDocuments(document);
		if( (documents == null) || (documents.size() == 0) ) {
			this.ingestText(document, text);
		}

		// Validate the document's chunks against the vector store and
		// register the document, with its chunk links, when it is not
		// yet in the document store.
		Document cdocument = this.synchronizeDocument(document);
		System.out.println(" Chunk check for document: " + document + ": " + cdocument.getStatus().toString() + ", " + cdocument.getReason().toString());

		return cdocument;

	}

	/**
	 * Synchronize a document into the store by name. The document's
	 * chunks are expected to be embedded and stamped with the source
	 * metadata in the vector store already; this validates them
	 * against the document name and, when the document is not yet
	 * registered in the document store, inserts the document row and
	 * the document chunk links. Returns the validated document.
	 *
	 * @param document
	 * @return
	 * @throws KBException
	 */
	public Document synchronizeDocument(
		String document
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document does not exist.");
		}

		IDriver driver = this.getDriver();

		Collection<Chunk> chunks = driver.getChunks(document);

		String documentId = null;
		if( (chunks != null) && (chunks.size() > 0) ) {
			documentId = new Metadata(chunks.iterator().next()).getParentDocumentId();
		}

		Document cdocument = new DocumentValidator(
			new Document().withName(document).withDescription(document).withId(documentId), 
			(chunks != null) ? chunks : new ArrayList<Chunk>()
		).validate();

		// Register the document and link its chunks when the document
		// is not yet in the document store.
		Collection<Document> documents = driver.getDocuments(document);
		if( (documents != null) && (documents.size() > 0) ) {
			System.out.println(" Document " + document + " already exists, skip insert");
		} else {
			if( (chunks == null) || (chunks.size() == 0) ) {
				// Nothing to link; the document stays unregistered
				// until its chunks are embedded.
				System.out.println(" Document " + document + " is empty, skip insert");
				return cdocument;
			}
			System.out.println(" Document " + document + " does not exist, inserting");
			this.insertDocument(cdocument, chunks);
		}

		return cdocument;
	}

	/**
	 * Insert the document row and its document chunk link rows into
	 * the store.
	 *
	 * @param document
	 * @param chunks
	 * @throws KBException
	 */
	public void insertDocument(
		Document document, 
		Collection<Chunk> chunks
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document is invalid, skip insert");
		}

		if( document.getName() == null ) {
			throw new KBException("Document is invalid, skip insert");
		}

		if( document.getId() == null ) {
			throw new KBException("Document is invalid, skip insert");
		}

		if( chunks == null ) {
			throw new KBException("Document is empty, skip insert");
		}

		if( chunks.size() == 0 ) {
			throw new KBException("Document is empty, skip insert");
		}

		IDriver driver = this.getDriver();

		driver.insertDocument(document);

		for( Chunk chunk : chunks ) {

			if( chunk == null ) {
				throw new KBException("Document chunk is invalid, skip insert");
			}

			if( chunk.getId() == null ) {
				throw new KBException("Document chunk is invalid, skip insert");
			}

			driver.insertDocumentChunk(
				new DocumentChunk()
					.withDocumentId(document.getId())
					.withVectorId(chunk.getId())
			);

		}

	}

	/**
	 * 
	 * @return
	 */
	protected IDriver getDriver() {
		return this.driver;
	}

	/**
	 * 
	 * @param document
	 * @param chunks
	 * @param documentChunks
	 * @return
	 * @throws KBException
	 */
	protected Document check(
		Document document, 
		Collection<Chunk> chunks, 
		Collection<DocumentChunk> documentChunks
	) throws KBException {
		return new DocumentValidator(
			document, 
			chunks, 
			documentChunks
		).validate();
	}

	/**
	 * 
	 * @param document
	 * @return
	 * @throws KBException
	 */
	protected Collection<Document> check(
		String document
	) throws KBException {

		IDriver driver = this.getDriver();

		Collection<Document> checks = new ArrayList<Document>();

		if( document == null ) {
			return checks;
		}

		Collection<Document> documents = driver.getDocuments(document);
		if( (documents != null) && (documents.size() > 0) ) {
			for( Document cdocument : documents ) {
				if( (document != null) && (cdocument.getName() != null) && (cdocument.getId() != null) ) {
					Document check = this.check(
						cdocument, 
						driver.getChunks(cdocument), 
						driver.getDocumentChunks(cdocument)
					);
					checks.add(check);
				}
			}
		}

		return checks;
	}

}
