
// 
// Copyright (c) 2024, 2025, 2026, John Grundback
// All rights reserved.
// 

package io.labber.kbadm.synchronize;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

// import org.springframework.ai.document.Document;
// import org.springframework.ai.reader.tika.TikaDocumentReader;
// import org.springframework.ai.transformer.splitter.TokenTextSplitter;
// import org.springframework.core.io.FileSystemResource;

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
		this.store = store;
		this.driver = driver;
	}

	/**
	 * 
	 * @param file
	 * @throws KBException
	 */
	public void synchronize(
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

		// Validate the document's chunks against the vector store and
		// register the document, with its chunk links, when it is not
		// yet in the document store.
		Document cdocument = this.synchronizeDocument(document);
		System.out.println(" Chunk check for document: " + document + ": " + cdocument.getStatus().toString() + ", " + cdocument.getReason().toString());

//		List<Document> documents = new TikaDocumentReader(new FileSystemResource(file)).get();
//		for( Document largeDocument : documents ) {
//			TokenTextSplitter textSplitter = new TokenTextSplitter();
//			if( this.chunkSize > 0 ) {
//				// TokenTextSplitter
//				textSplitter = new TokenTextSplitter(
//					this.chunkSize,
//					this.minChunkSizeChars,
//					this.minChunkLengthToEmbed,
//					this.maxNumChunks,
//					this.keepSeparator
//				);
//			}
//			// else {
//			// TokenTextSplitter textSplitter = new TokenTextSplitter();
//			// }
//			this.driver.vectorStore().accept(
//				textSplitter.split(
//					largeDocument
//				)
//			);
//		}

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
