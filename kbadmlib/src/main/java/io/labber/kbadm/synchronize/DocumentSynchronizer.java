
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
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.EndpointConfig;
import io.labber.kbadm.config.KnowledgebaseConfig;
import io.labber.kbadm.config.TextsplitterConfig;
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
	 * The share of the embedding model's input context a chunk may
	 * take, in percent. The text splitter counts tokens with an
	 * approximate tokenizer that undercounts dense (numeric, table)
	 * text by up to about 1.5x against the embedding model's own
	 * tokenizer, so a chunk at the declared context size would be
	 * rejected; this margin keeps even the densest chunks under the
	 * model's limit.
	 */
	public static final int EMBEDDING_CONTEXT_SAFETY_PERCENT = 60;

	/**
	 * Build a synchronizer for a knowledge base from its named
	 * textsplitter configuration, with the knowledge base's own
	 * config block overriding the splitter values key for key. A
	 * knowledgebase can thus size its chunks to its embedding model
	 * - the mxbai embedding models stop at 512 tokens - without
	 * having to name a splitter of its own.
	 *
	 * <p>The chunk size is additionally clamped to the embedding
	 * model's accepted input size when the configuration declares
	 * one ({@code embeddingContextSize}, read from the knowledge
	 * base's config first and its endpoint's second): the splitter's
	 * token count is only an approximation of the model's, so the
	 * configured size alone cannot be trusted to stay under the
	 * model's context. The clamped size takes
	 * {@value #EMBEDDING_CONTEXT_SAFETY_PERCENT}% of the declared
	 * context; a configured size already at or below that wins.
	 *
	 * @param store
	 * @param driver
	 * @param knowledgebase the knowledge base's config, may be null
	 * @param endpoint the knowledge base's endpoint config, may be
	 * null; its {@code embeddingContextSize} backs the clamp when
	 * the knowledge base does not declare one
	 * @param textsplitter the named textsplitter config, may be null
	 * @return
	 */
	public static DocumentSynchronizer forKnowledgebase(
		IStore store,
		IDriver driver,
		KnowledgebaseConfig knowledgebase,
		EndpointConfig endpoint,
		TextsplitterConfig textsplitter
	) {

		int chunkSize = intValue(knowledgebase, textsplitter, "defaultChunkSize", 0);
		int contextSize = embeddingContextSize(knowledgebase, endpoint);

		// Clamp the chunk size to what the embedding model accepts,
		// keeping the safety margin for the tokenizer approximation;
		// a configured size already within the clamped size wins.
		if( (contextSize > 0) &&
			((chunkSize <= 0) ||
				(chunkSize * 100 > contextSize * EMBEDDING_CONTEXT_SAFETY_PERCENT)) ) {
			chunkSize = contextSize * EMBEDDING_CONTEXT_SAFETY_PERCENT / 100;
			System.out.println(
				" Clamped chunk size to " + chunkSize + " tokens for embedding context "
					+ contextSize + " (" + EMBEDDING_CONTEXT_SAFETY_PERCENT + "%)"
			);
		}

		return new DocumentSynchronizer(
			store,
			driver,
			chunkSize,
			intValue(knowledgebase, textsplitter, "minimumChunkSize", 0),
			intValue(knowledgebase, textsplitter, "minimumChunkLenght", 0),
			intValue(knowledgebase, textsplitter, "maximumNumberChunks", 0),
			booleanValue(knowledgebase, textsplitter, "keepSeparator", true)
		);

	}

	/**
	 * The input size the knowledge base's embedding model accepts,
	 * in tokens: the knowledge base's own config wins over its
	 * endpoint's {@code embeddingContextSize}; zero when neither
	 * declares one, which leaves the chunk size unclamped.
	 *
	 * @param knowledgebase
	 * @param endpoint
	 * @return
	 */
	protected static int embeddingContextSize(
		KnowledgebaseConfig knowledgebase,
		EndpointConfig endpoint
	) {

		Object value = (knowledgebase != null)
			&& (knowledgebase.getConfig() != null)
				? knowledgebase.getConfig().get("embeddingContextSize")
				: null;

		if( value == null ) {
			value = (endpoint != null)
				&& (endpoint.getConfig() != null)
					? endpoint.getConfig().get("embeddingContextSize")
					: null;
		}

		if( value != null ) {
			try {
				return Integer.parseInt(value.toString());
			} catch( NumberFormatException e ) {
				// Fall through to "not declared".
			}
		}

		return 0;

	}

	/**
	 * Read an integer splitter value: the knowledge base's own
	 * config wins over the named textsplitter's, which wins over
	 * the fallback.
	 *
	 * @param knowledgebase
	 * @param textsplitter
	 * @param key
	 * @param fallback
	 * @return
	 */
	private static int intValue(
		KnowledgebaseConfig knowledgebase,
		TextsplitterConfig textsplitter,
		String key,
		int fallback
	) {

		Object value = (knowledgebase != null)
			&& (knowledgebase.getConfig() != null)
				? knowledgebase.getConfig().get(key)
				: null;

		if( value != null ) {
			try {
				return Integer.parseInt(value.toString());
			} catch( NumberFormatException e ) {
				// Fall through to the textsplitter value.
			}
		}

		return (textsplitter != null)
			? textsplitter.getIntValue(key, fallback)
			: fallback;

	}

	/**
	 * Read a boolean splitter value with the knowledge base's own
	 * config winning over the named textsplitter's.
	 *
	 * @param knowledgebase
	 * @param textsplitter
	 * @param key
	 * @param fallback
	 * @return
	 */
	private static boolean booleanValue(
		KnowledgebaseConfig knowledgebase,
		TextsplitterConfig textsplitter,
		String key,
		boolean fallback
	) {

		Object value = (knowledgebase != null)
			&& (knowledgebase.getConfig() != null)
				? knowledgebase.getConfig().get(key)
				: null;

		if( value != null ) {
			return Boolean.parseBoolean(value.toString());
		}

		return (textsplitter != null)
			? textsplitter.getBooleanValue(key, fallback)
			: fallback;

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
		return this.synchronize(file, null);
	}

	/**
	 * Synchronize a document into the store from a file with an
	 * import context: the document name, the tags derived from its
	 * import path, the file's own created/modified timestamps, and
	 * the optional SHA-256 content hash. A document whose content
	 * hash is already registered, or whose name and modified time
	 * match a Complete registration, is skipped without repair;
	 * anything else runs the full ingest/reconcile lifecycle and the
	 * import metadata is stamped into the document row, the tag
	 * links, and the chunk metadata. Returns the validated document
	 * with its status/reason verdict.
	 *
	 * @param file
	 * @param context the import metadata, or null for the legacy
	 * behavior
	 * @return
	 * @throws KBException
	 */
	public Document synchronize(
		File file, 
		ImportContext context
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

		String document = (context != null) && (context.getName() != null) ? context.getName() : file.getName();

		// Content-level dedup: the very same content is already
		// registered Complete within this import's scope. A shared
		// store's other organization' rows never satisfy the dedup:
		// they are not readable by this scope, so skipping would
		// leave the document missing here.
		if( (context != null) && (context.getSha256() != null) ) {
			Document same = this.getDriver().findDocumentBySha256(context.getSha256());
			if( (same != null) && Status.COMPLETE.getStatus().equals(same.getStatus())
				&& this.documentInScope(same, context) ) {
				System.out.println(" Document " + document + " content hash already registered, skip");
				return same;
			}
		}

		// Ingest the file into the vector store when the document is
		// not yet registered in the document store; a registered
		// document is reconciled against the file instead, which
		// leaves matching documents alone and repairs or re-ingests
		// the ones that drifted. Only rows within the import's scope
		// count as registered: an identically named row of another
		// organization must never be reconciled against.
		Collection<Document> documents = this.scopedDocuments(
			this.getDriver().getDocuments(document), context
		);
		if( (documents == null) || (documents.size() == 0) ) {
			this.ingestDocument(file, context);
		} else {
			Document existing = documents.iterator().next();

			// Name and modified-time dedup: the same file version is
			// already registered Complete and carries the scope, so
			// skip it without repair (the ToSort re-import case). A
			// legacy row that still lacks the scope metadata is not
			// skipped: the re-import stamps it.
			if( this.matchesComplete(existing, context)
				&& !this.scopeDrift(existing, null, context) ) {
				System.out.println(" Document " + document + " already registered at the same modified time, skip");
				return existing;
			}

			this.reconcileDocument(
				existing, 
				null, 
				file, 
				context
			);
		}

		// Validate the document's chunks against the vector store and
		// register the document, with its chunk links, when it is not
		// yet in the document store.
		Document cdocument = this.synchronizeDocument(document, context);
		System.out.println(" Chunk check for document: " + document + ": " + cdocument.getStatus().toString() + ", " + cdocument.getReason().toString());

		return cdocument;

	}

	/**
	 * Whether a registered document matches the import context's
	 * modified time and is Complete, the skip-without-repair rule
	 * for re-imports of an unchanged file.
	 *
	 * @param document the registered document
	 * @param context the import metadata
	 * @return
	 */
	public boolean matchesComplete(
		Document document, 
		ImportContext context
	) {

		if( (context == null) || (context.getModified() == null) ) {
			return false;
		}

		if( document.getModified() == null ) {
			return false;
		}

		if( !Status.COMPLETE.getStatus().equals(document.getStatus()) ) {
			return false;
		}

		// One second of slack absorbs sub-second timestamp rounding.
		return Math.abs(
			document.getModified().getTime() - context.getModified().getTime()
		) < 1000;

	}

	/**
	 * The registered documents within an import's scope. An import
	 * without scope keeps every row (the legacy behavior); a scoped
	 * import only ever reconciles against rows of its own knowledgebase
	 * and organization, so identically named rows of a shared store's 
	 * other organizations are never touched.
	 *
	 * @param documents the rows the driver returned for one name
	 * @param context the import metadata, or null
	 * @return the in-scope rows
	 */
	protected Collection<Document> scopedDocuments(
		Collection<Document> documents, 
		ImportContext context
	) {
		if( (documents == null) || documents.isEmpty() ) {
			return documents;
		}
		if( (context == null) || !context.isScoped() ) {
			return documents;
		}
		Collection<Document> scoped = new ArrayList<Document>();
		for( Document document : documents ) {
			if( this.documentInScope(document, context) ) {
				scoped.add(document);
			}
		}
		return scoped;
	}

	/**
	 * The chunks within an import's scope, by the same policy as
	 * rows: a scoped import only sees chunks of its own knowledgebase
	 * and organization; a private store still sees its legacy unscoped
	 * chunks. An unscoped import keeps every chunk.
	 *
	 * @param chunks the chunks the driver returned for one source
	 * @param context the import metadata, or null
	 * @return the in-scope chunks
	 */
	protected Collection<Chunk> scopedChunks(
		Collection<Chunk> chunks, 
		ImportContext context
	) {
		if( (chunks == null) || chunks.isEmpty() ) {
			return chunks;
		}
		if( (context == null) || !context.isScoped() ) {
			return chunks;
		}
		Collection<Chunk> scoped = new ArrayList<Chunk>();
		for( Chunk chunk : chunks ) {
			if( this.chunkInScope(chunk, context) ) {
				scoped.add(chunk);
			}
		}
		return scoped;
	}

	/** Whether a registry row belongs to the import's scope. */
	protected boolean documentInScope(
		Document document, 
		ImportContext context
	) {
		if( (document == null) || (context == null) || !context.isScoped() ) {
			return true;
		}
		return scopeMatches(document.getKnowledgebase(), document.getOrganization(), context);
	}

	/** Whether a vector chunk belongs to the import's scope. */
	protected boolean chunkInScope(
		Chunk chunk, 
		ImportContext context
	) {
		if( (chunk == null) || (context == null) || !context.isScoped() ) {
			return true;
		}
		String knowledgebase = null;
		String organization = null;
		Map<String, Object> metadata = this.chunkMetadata(chunk);
		if( metadata != null ) {
			Object rowKnowledgebase = metadata.get("knowledgebase");
			Object rowOrganization = metadata.get("organization");
			knowledgebase = (rowKnowledgebase == null) ? null : rowKnowledgebase.toString();
			organization = (rowOrganization == null) ? null : rowOrganization.toString();
		}
		return scopeMatches(knowledgebase, organization, context);
	}

	/**
	 * The shared scope policy for one registry row or chunk: a
	 * shared physical store requires the exact knowledgebase and
	 * organization, while a private store also accepts legacy rows
	 * without scope metadata. Incomplete scope metadata is never a
	 * legacy row.
	 *
	 * @param rowKnowledgebase the row's knowledgebase value, or null
	 * @param rowOrganization the row's organization value, or null
	 * @param context the import metadata, scoped
	 * @return
	 */
	protected static boolean scopeMatches(
		String rowKnowledgebase, 
		String rowOrganization, 
		ImportContext context
	) {
		boolean hasKnowledgebase = (rowKnowledgebase != null) && !rowKnowledgebase.trim().isEmpty();
		boolean hasOrganization = (rowOrganization != null) && !rowOrganization.trim().isEmpty();
		if( !hasKnowledgebase && !hasOrganization ) {
			// A legacy row without scope is only in scope in a
			// KB-private store.
			return !context.isSharedStore();
		}
		if( !hasKnowledgebase || !hasOrganization ) {
			return false;
		}
		return Config.normalizeKb(rowKnowledgebase).equals(Config.normalizeKb(context.getKnowledgebase()))
			&& rowOrganization.trim().equals(context.getOrganization().trim());
	}

	/**
	 * Whether re-importing over a stored document must replace its
	 * chunks: the registry row or any stored chunk lacks the scope
	 * the import carries (or carries a different one). Unchanged
	 * legacy documents are therefore never skipped or left alone in
	 * a scope-aware re-import; they are re-ingested so they gain the
	 * metadata.
	 *
	 * @param document the registered row, possibly null
	 * @param chunks the document's stored chunks, possibly null
	 * @param context the import metadata, or null
	 * @return true when the stored state must be replaced
	 */
	protected boolean scopeDrift(
		Document document, 
		Collection<Chunk> chunks, 
		ImportContext context
	) {
		if( (context == null) || !context.isScoped() ) {
			return false;
		}
		if( !this.documentInScope(document, context) ) {
			return true;
		}
		if( chunks != null ) {
			for( Chunk chunk : chunks ) {
				if( !this.chunkInScope(chunk, context) ) {
					return true;
				}
			}
		}
		return false;
	}

	/** Parse a chunk's metadata JSON, or null when unreadable. */
	@SuppressWarnings("unchecked")
	protected Map<String, Object> chunkMetadata(
		Chunk chunk
	) {
		if( (chunk == null) || (chunk.getMetadata() == null) ) {
			return null;
		}
		try {
			return new com.fasterxml.jackson.databind.ObjectMapper()
				.readValue(chunk.getMetadata(), Map.class);
		} catch( Exception e ) {
			return null;
		}
	}

	/** The chunk metadata's parent_document_id, or null. */
	protected String parentDocumentId(
		Chunk chunk
	) {
		Map<String, Object> metadata = this.chunkMetadata(chunk);
		Object parent = (metadata == null) ? null : metadata.get("parent_document_id");
		return (parent == null) ? null : parent.toString();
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
		this.ingestDocument(file, null);
	}

	/**
	 * Ingest a file into the vector store with an import context: the
	 * document name comes from the context when it carries one, and
	 * the context's tags are stamped into every chunk's metadata.
	 *
	 * @param file
	 * @param context the import metadata, or null for the legacy
	 * behavior
	 * @throws KBException
	 */
	public void ingestDocument(
		File file, 
		ImportContext context
	) throws KBException {

		String text = this.extractText(file);

		String document = (context != null) && (context.getName() != null) ? context.getName() : file.getName();

		if( text.trim().isEmpty() ) {
			// An empty file has no text to embed; like a document
			// without chunks, it stays unregistered.
			System.out.println(" Document " + document + " is empty, skip ingest");
			return;
		}

		this.ingestText(document, text, context);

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
		this.ingestText(document, text, null);
	}

	/**
	 * Ingest text into the vector store with an import context: the
	 * context's tags are stamped into every chunk's metadata
	 * alongside the lifecycle metadata, so retrieval can restrict
	 * matches to the document's tags.
	 *
	 * @param document the document name, which doubles as the source
	 * @param text the document text
	 * @param context the import metadata, or null for the legacy
	 * behavior
	 * @throws KBException
	 */
	public void ingestText(
		String document, 
		String text, 
		ImportContext context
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
			if( (context != null) && context.isScoped() ) {
				// The retrieval scope: a shared physical store only
				// serves chunks whose knowledgebase and organization
				// match exactly.
				metadata.put("knowledgebase", Config.normalizeKb(context.getKnowledgebase()));
				metadata.put("organization", context.getOrganization().trim());
			}
			if( (context != null) && (context.getTags() != null) && !context.getTags().isEmpty() ) {
				metadata.put("tags", new ArrayList<String>(context.getTags()));
			}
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
	 * broken chunk set is replaced copy-on-write — the fresh content
	 * is embedded first, and the superseded chunks, links and
	 * document row are dropped only once the new rows are stored,
	 * so a failed embedding cannot destroy the document.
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
		this.reconcileDocument(document, text, file, null);
	}

	/**
	 * Reconcile a re-synchronized document against what is already
	 * stored, with an import context: the re-ingest of drifted
	 * content stamps the context's tags into the fresh chunks, so a
	 * reconciled document keeps its tag metadata.
	 *
	 * @param document the registered document
	 * @param text the fresh text, or null to extract from the file
	 * @param file the file to re-ingest from, or null for text
	 * @param context the import metadata, or null for the legacy
	 * behavior
	 * @throws KBException
	 */
	protected void reconcileDocument(
		Document document, 
		String text, 
		File file, 
		ImportContext context
	) throws KBException {

		IDriver driver = this.getDriver();

		String name = document.getName();

		if( (text == null) && (file == null) ) {
			throw new KBException("No fresh content to reconcile with.");
		}

		if( text == null ) {
			text = this.extractText(file);
		}

		// Only chunks within the import's scope take part: a shared
		// store's other organizations' chunks must never be reconciled
		// against or repaired through this document.
		Collection<Chunk> storedChunks = driver.getChunks(name);
		Collection<Chunk> chunks = this.scopedChunks(storedChunks, context);
		Collection<DocumentChunk> documentChunks = driver.getDocumentChunks(document);

		ValidationStatus validation = new DocumentValidator(
			document, 
			chunks, 
			documentChunks
		).status();

		boolean complete = (validation.getStatus() == Status.COMPLETE);
		boolean same = this.chunksMatch(chunks, text);
		boolean drift = this.scopeDrift(document, chunks, context);

		if( complete && same && !drift ) {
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

		if( same && repair.isRepaired() && !drift ) {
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
		// re-ingest the fresh content copy-on-write. The new chunks
		// are embedded and stamped first, under the same source
		// name, and only once they are safely stored does the
		// superseded state go — so an embedding failure (an
		// oversized chunk, a downed endpoint) leaves the document
		// intact instead of destroying it. The stale rows are
		// named by their ids, not by the source name, because the
		// fresh rows carry that name too — and a shared store's
		// identically named chunks of other documents must not go
		// either: only chunks in this scope or stamped with this
		// document's own parent id are removed.
		List<String> staleChunkIds = new ArrayList<String>();
		if( storedChunks != null ) {
			for( Chunk chunk : storedChunks ) {
				if( (chunk == null) || (chunk.getId() == null) ) {
					continue;
				}
				if( this.chunkInScope(chunk, context)
					|| document.getId().equals(this.parentDocumentId(chunk)) ) {
					staleChunkIds.add(chunk.getId());
				}
			}
		}

		if( file != null ) {
			this.ingestDocument(file, context);
		} else {
			this.ingestText(name, text, context);
		}

		// The fresh rows are stored; drop the superseded ones. The
		// chunk links go first: document_chunk references both
		// document_store and vector_store.
		driver.deleteDocumentChunks(document);
		driver.deleteChunks(staleChunkIds);
		driver.deleteDocument(document);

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
		return this.synchronizeText(document, text, null);
	}

	/**
	 * Synchronize a text document into the store with an import
	 * context: the lookup of an already registered document and its
	 * chunks is restricted to the context's organization scope, so a
	 * shared store's identically named document of another organization
	 * is never reconciled against, and the fresh chunks and the document
	 * row are stamped with the scope. Returns the validated document with
	 * its status/reason verdict.
	 *
	 * @param document the document name, which doubles as the source
	 * @param text the document text
	 * @param context the import metadata, or null for the legacy
	 * behavior
	 * @return
	 * @throws KBException
	 */
	public Document synchronizeText(
		String document, 
		String text, 
		ImportContext context
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document does not exist.");
		}

		// Ingest the text when the document is not yet registered in
		// the document store within this scope; a registered document
		// is reconciled against the text instead.
		Collection<Document> documents = this.scopedDocuments(
			this.getDriver().getDocuments(document), context
		);
		if( (documents == null) || (documents.size() == 0) ) {
			this.ingestText(document, text, context);
		} else {
			this.reconcileDocument(
				documents.iterator().next(), 
				text, 
				null, 
				context
			);
		}

		// Validate the document's chunks against the vector store and
		// register the document, with its chunk links, when it is not
		// yet in the document store.
		Document cdocument = this.synchronizeDocument(document, context);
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
		return this.synchronizeDocument(document, null);
	}

	/**
	 * Synchronize a document into the store by name with an import
	 * context. The document's chunks are expected to be embedded and
	 * stamped with the source metadata in the vector store already;
	 * this validates them against the document name and, when the
	 * document is not yet registered in the document store, inserts
	 * the document row and the document chunk links. The context's
	 * timestamps, content hash, and tags are stamped into the
	 * document row and its tag links; a document that is already
	 * registered gets its metadata refreshed instead. Returns the
	 * validated document.
	 *
	 * @param document
	 * @param context the import metadata, or null for the legacy
	 * behavior
	 * @return
	 * @throws KBException
	 */
	public Document synchronizeDocument(
		String document, 
		ImportContext context
	) throws KBException {

		if( document == null ) {
			throw new KBException("Document does not exist.");
		}

		IDriver driver = this.getDriver();

		// A scoped import validates against the chunks of its own
		// scope only; a shared store's other organization' chunks
		// never link into this document's registration.
		Collection<Chunk> chunks = this.scopedChunks(
			driver.getChunks(document), context
		);

		String documentId = null;
		if( (chunks != null) && (chunks.size() > 0) ) {
			documentId = new Metadata(chunks.iterator().next()).getParentDocumentId();
		}

		Document cdocument = this.applyContext(
			new DocumentValidator(
				new Document().withName(document).withDescription(document).withId(documentId), 
				(chunks != null) ? chunks : new ArrayList<Chunk>()
			).validate(), 
			context
		);

		// Register the document and link its chunks when the document
		// is not yet in the document store. Only rows within the
		// import's scope count: a shared store's identically named
		// row of another organization is neither updated nor skipped.
		Collection<Document> documents = this.scopedDocuments(
			driver.getDocuments(document), context
		);
		if( (documents != null) && (documents.size() > 0) ) {
			System.out.println(" Document " + document + " already exists, skip insert");
			if( context != null ) {
				// Refresh the stored row's verdict and import
				// metadata (timestamps, hash, tags) in place.
				driver.updateDocument(cdocument);
				if( (cdocument.getTags() != null) && !cdocument.getTags().isEmpty() ) {
					driver.saveTags(cdocument, cdocument.getTags());
				}
			}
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
	 * Stamp an import context's metadata onto a document: the
	 * file's own created/modified timestamps, the content hash, the
	 * tags, and the organization retrieval scope. Values the context
	 * does not carry are left as the validator set them.
	 *
	 * @param document the document to stamp
	 * @param context the import metadata, or null
	 * @return the stamped document
	 */
	protected Document applyContext(
		Document document, 
		ImportContext context
	) {

		if( (document == null) || (context == null) ) {
			return document;
		}

		if( context.isScoped() ) {
			document.setKnowledgebase(Config.normalizeKb(context.getKnowledgebase()));
			document.setOrganization(context.getOrganization().trim());
		}

		if( context.getCreated() != null ) {
			document.setCreated(context.getCreated());
		}

		if( context.getModified() != null ) {
			document.setModified(context.getModified());
		}

		if( (context.getSha256() != null) && !context.getSha256().trim().isEmpty() ) {
			document.setSha256(context.getSha256().trim().toLowerCase());
		}

		if( (context.getTags() != null) && !context.getTags().isEmpty() ) {
			document.setTags(new ArrayList<String>(context.getTags()));
		}

		return document;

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

		// Register the document's tags in the store's tag tables;
		// documents without tags carry none.
		if( (document.getTags() != null) && !document.getTags().isEmpty() ) {
			driver.saveTags(document, document.getTags());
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
