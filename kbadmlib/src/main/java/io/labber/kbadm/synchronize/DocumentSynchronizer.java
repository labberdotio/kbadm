
// 
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.synchronize;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
import io.labber.kbadm.model.Status;
import io.labber.kbadm.store.IStore;
import io.labber.kbadm.validator.DocumentRepairer;
import io.labber.kbadm.validator.DocumentValidator;
import io.labber.kbadm.validator.RepairStatus;
import io.labber.kbadm.validator.ValidationStatus;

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
	 * registered, reconcile the stored document against the file when
	 * it is (repairing or re-ingesting as the validator and repairer
	 * require), then validate its chunks and register the document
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
		// not yet registered in the document store; a registered
		// document is reconciled against the file instead, which
		// leaves matching documents alone and repairs or re-ingests
		// the ones that drifted.
		Collection<Document> documents = this.getDriver().getDocuments(document);
		if( (documents == null) || (documents.size() == 0) ) {
			this.ingestDocument(file);
		} else {
			this.reconcileDocument(
				documents.iterator().next(), 
				null, 
				file
			);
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

		String text = this.extractText(file);

		String document = file.getName();

		if( text.trim().isEmpty() ) {
			// An empty file has no text to embed; like a document
			// without chunks, it stays unregistered.
			System.out.println(" Document " + document + " is empty, skip ingest");
			return;
		}

		this.ingestText(document, text);

	}

	/**
	 * Extract the text of a file with Tika, concatenating the texts
	 * of the extracted documents. An empty file extracts to the
	 * empty string.
	 *
	 * @param file
	 * @return
	 * @throws KBException
	 */
	protected String extractText(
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

		if( file.length() == 0 ) {
			// An empty file has no text to extract.
			return "";
		}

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

		return text.toString();

	}

	/**
	 * Split text into chunks with the configured text splitter; a
	 * chunkSize of zero or less selects the TokenTextSplitter
	 * defaults. Empty text splits into no chunks.
	 *
	 * @param text
	 * @return
	 */
	protected List<org.springframework.ai.document.Document> splitText(
		String text
	) {

		List<org.springframework.ai.document.Document> splitDocuments = new ArrayList<org.springframework.ai.document.Document>();

		if( (text == null) || (text.trim().isEmpty()) ) {
			return splitDocuments;
		}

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

		splitDocuments.addAll(
			textSplitter.apply(
				List.of(
					new org.springframework.ai.document.Document(text)
				)
			)
		);

		return splitDocuments;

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
		List<org.springframework.ai.document.Document> splitDocuments = this.splitText(text);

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
	 * Reconcile a re-synchronized document against what is already
	 * stored. The validator judges the registered document, its
	 * chunks, and its links; the fresh content is split and compared
	 * with the stored chunks. When the document validates Complete
	 * and the fresh content produces the same chunks, the document
	 * is left alone. Otherwise the repairer decides: a document
	 * whose chunks are intact but whose links are broken is repaired
	 * by dropping the document row and its links, which the
	 * registration step rebuilds from the stored chunks; a stale or
	 * broken chunk set is dropped entirely and re-ingested from the
	 * fresh content.
	 *
	 * Exactly one of text and file must carry the fresh content: the
	 * file is extracted with Tika when text is null.
	 *
	 * @param document the registered document
	 * @param text the fresh text, or null to extract from the file
	 * @param file the file to re-ingest from, or null for text
	 * @throws KBException
	 */
	protected void reconcileDocument(
		Document document, 
		String text, 
		File file
	) throws KBException {

		IDriver driver = this.getDriver();

		String name = document.getName();

		if( (text == null) && (file == null) ) {
			throw new KBException("No fresh content to reconcile with.");
		}

		if( text == null ) {
			text = this.extractText(file);
		}

		Collection<Chunk> chunks = driver.getChunks(name);
		Collection<DocumentChunk> documentChunks = driver.getDocumentChunks(document);

		ValidationStatus validation = new DocumentValidator(
			document, 
			chunks, 
			documentChunks
		).status();

		boolean complete = (validation.getStatus() == Status.COMPLETE);
		boolean same = this.chunksMatch(chunks, text);

		if( complete && same ) {
			// The document validates Complete and the fresh content
			// produces the same chunks that are already stored;
			// leave the document alone.
			System.out.println(" Document " + name + " matches the store, leave alone");
			return;
		}

		RepairStatus repair = new DocumentRepairer(
			document, 
			chunks, 
			documentChunks
		).status();

		System.out.println(" Document " + name + " needs repair: " + repair.getStatus().getStatus() + ", " + repair.getReason());

		if( same && repair.isRepaired() ) {
			// The chunks are intact and unchanged; only the document
			// row and its chunk links are broken. Drop them; the
			// registration step rebuilds both from the stored chunks.
			// The chunk links go first: document_chunk references
			// both document_store and vector_store.
			driver.deleteDocumentChunks(document);
			driver.deleteDocument(document);
			return;
		}

		// The content changed or the chunks themselves are broken:
		// drop everything stored for this document and re-ingest the
		// fresh content. The chunk links go first: document_chunk
		// references both document_store and vector_store.
		driver.deleteDocumentChunks(document);
		driver.deleteChunks(name);
		driver.deleteDocument(document);

		if( file != null ) {
			this.ingestDocument(file);
		} else {
			this.ingestText(name, text);
		}

	}

	/**
	 * Compare the stored chunks against the chunks the fresh content
	 * produces: the text is split with the same configuration and
	 * the chunk texts must match the stored chunk contents, in chunk
	 * index order.
	 *
	 * @param chunks the stored chunks, by source name
	 * @param text the fresh content text
	 * @return
	 * @throws KBException
	 */
	protected boolean chunksMatch(
		Collection<Chunk> chunks, 
		String text
	) throws KBException {

		List<org.springframework.ai.document.Document> splitDocuments = this.splitText(text);

		if( (chunks == null) || (chunks.isEmpty()) ) {
			return splitDocuments.isEmpty();
		}

		if( chunks.size() != splitDocuments.size() ) {
			return false;
		}

		// The store does not guarantee any order; compare the chunks
		// in chunk index order.
		List<Chunk> ordered = new ArrayList<Chunk>(chunks);
		ordered.sort(
			Comparator.comparingInt(
				chunk -> {
					try {
						return new Metadata(chunk).getChunkIndex();
					} catch( KBException e ) {
						// An unreadable metadata sorts last; the
						// comparison fails on content anyway.
						return Integer.MAX_VALUE;
					}
				}
			)
		);

		for( int i = 0; i < ordered.size(); i++ ) {
			String stored = ordered.get(i).getContent();
			String fresh = splitDocuments.get(i).getText();
			if( (stored == null) ? (fresh != null) : !stored.equals(fresh) ) {
				return false;
			}
		}

		return true;

	}

	/**
	 * Synchronize a text document into the store: when the document
	 * is not yet registered, ingest the text (split, stamp metadata,
	 * embed); when it is, reconcile the stored document against the
	 * text, leaving matching documents alone and repairing or
	 * re-ingesting the ones that drifted. Then validate the chunks
	 * and register the document row with its chunk links, like
	 * synchronize(File) does for files. Returns the validated
	 * document with its status/reason verdict.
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
		// the document store; a registered document is reconciled
		// against the text instead.
		Collection<Document> documents = this.getDriver().getDocuments(document);
		if( (documents == null) || (documents.size() == 0) ) {
			this.ingestText(document, text);
		} else {
			this.reconcileDocument(
				documents.iterator().next(), 
				text, 
				null
			);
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
