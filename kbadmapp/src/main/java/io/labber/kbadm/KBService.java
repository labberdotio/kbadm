package io.labber.kbadm;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.labber.kbadm.chat.ChatService;
import io.labber.kbadm.config.Config;
import io.labber.kbadm.config.ConfigLoader;
import io.labber.kbadm.config.KnowledgebaseConfig;
import io.labber.kbadm.config.TextsplitterConfig;
import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.synchronize.DocumentSynchronizer;
import io.labber.kbadm.store.StoreDriverBuilder;

@Service
public class KBService {

	private static final Logger logger = LoggerFactory.getLogger(KBService.class);

	// @Autowired
	// protected ChatClient customOllamaChatClient;

	// @Autowired
	// protected VectorStore vectorStore;

	// @Value("${app.resource}")
	// private Resource documentResource;

	@Autowired
	protected StoreDriverBuilder storeDriverBuilder;

	@Autowired
	protected ConfigLoader configLoader;

	// Serializes whole model objects (like a Document) for the
	// endpoints that hand them out as JSON.
	protected static final ObjectMapper DOCUMENT_MAPPER =
		new ObjectMapper();

	public Answer findRefs(
		String kb, 
		Question question
	) throws Exception {

		Config config = null;

		try {

			config = configLoader.loadConfig();

			// vectorStore.
			// SearchRequest.builder().query(question.question()).build();
			List<Document> relevantDocuments = storeDriverBuilder.getDriver(
				kb, 
				config
			).vectorStore().similaritySearch(
				SearchRequest.builder().query(question.question()).build()
			); // .withTopK(5));
			System.out.println(relevantDocuments);
			for( Document document : relevantDocuments ) {
				System.out.println(" >> RDOC: " + document.getId());
			}
	
			return new Answer(".");

		} catch( Exception e ) {
			throw e;
		} finally {
			// 
		}

	}

	/**
	 * 
	 * @param kb
	 * @param question
	 * @return
	 * @throws Exception 
	 */
	public Answer runPrompt(
		String kb, 
		Question question
	) throws Exception {

		Config config = null;

		try {

			config = configLoader.loadConfig();

			IDriver driver = storeDriverBuilder.getDriver(
				kb, 
				config
			);

			ChatResponse response = driver.chatClient().prompt()
				.advisors(QuestionAnswerAdvisor.builder(
					driver.vectorStore()).searchRequest(
						SearchRequest.builder()
						.topK(ChatService.KB_SEARCH_TOP_K).build()
					).build()
				)
				.user(
					question.question()
				).call().chatResponse();

			if( response != null ) {
				String answer = response.getResult().getOutput().getText();
				return new Answer(answer);
			}

			return new Answer("Sorry, I couldn't find an answer to your question.");

		} catch( Exception e ) {
			throw e;
		} finally {
			// 
		}

	}

	/**
	 * Load documents into a knowledge base through the full document
	 * lifecycle: every file is ingested (extract, split, embed with
	 * the lifecycle chunk metadata), validated, and registered with
	 * its document row and chunk links by the DocumentSynchronizer.
	 * The text splitting comes from the knowledge base's textsplitter
	 * configuration. Returns the validator verdict for each document.
	 *
	 * @param kb
	 * @param files the document file paths to load
	 * @return
	 * @throws Exception
	 */
	public List<io.labber.kbadm.model.Document> loadDocuments(
		String kb, 
		List<String> files
	) throws Exception {

		Config config = configLoader.loadConfig();

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(kb);
		TextsplitterConfig textsplitter = config.getTextsplitterConfig(
			kb, 
			knowledgebase
		);
		if( textsplitter == null ) {
			textsplitter = new TextsplitterConfig();
		}

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			config
		);

		DocumentSynchronizer synchronizer = new DocumentSynchronizer(
			driver.getStore(), 
			driver, 
			textsplitter.getIntValue("defaultChunkSize", 0), 
			textsplitter.getIntValue("minimumChunkSize", 0), 
			textsplitter.getIntValue("minimumChunkLenght", 0), 
			textsplitter.getIntValue("maximumNumberChunks", 0), 
			textsplitter.getBooleanValue("keepSeparator", true)
		);

		List<io.labber.kbadm.model.Document> documents = new ArrayList<io.labber.kbadm.model.Document>();

		if( files != null ) {
			for( String file : files ) {
				documents.add(
					synchronizer.synchronize(new File(file))
				);
			}
		}

		return documents;

	}

	/**
	 * Import one uploaded document into a knowledge base through the
	 * full document lifecycle, carrying the import context (tags,
	 * the file's timestamps, and the content hash): an unchanged
	 * re-import is skipped, a drifted one is reconciled, and a new
	 * one is ingested. Returns the action taken together with the
	 * validator verdict for the document.
	 *
	 * @param kb the knowledge base name
	 * @param file the uploaded document's file on the server
	 * @param context the import metadata for the document
	 * @return
	 * @throws Exception
	 */
	public Map<String, Object> importDocument(
		String kb, 
		File file, 
		io.labber.kbadm.synchronize.ImportContext context
	) throws Exception {

		if( (file == null) || !file.exists() ) {
			throw new IllegalArgumentException("No document file given.");
		}

		if( context == null ) {
			context = new io.labber.kbadm.synchronize.ImportContext();
		}

		if( (context.getName() == null) || (context.getName().trim().isEmpty()) ) {
			context.setName(file.getName());
		}

		Config config = configLoader.loadConfig();

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(kb);
		TextsplitterConfig textsplitter = config.getTextsplitterConfig(
			kb, 
			knowledgebase
		);
		if( textsplitter == null ) {
			textsplitter = new TextsplitterConfig();
		}

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			config
		);

		DocumentSynchronizer synchronizer = new DocumentSynchronizer(
			driver.getStore(), 
			driver, 
			textsplitter.getIntValue("defaultChunkSize", 0), 
			textsplitter.getIntValue("minimumChunkSize", 0), 
			textsplitter.getIntValue("minimumChunkLenght", 0), 
			textsplitter.getIntValue("maximumNumberChunks", 0), 
			textsplitter.getBooleanValue("keepSeparator", true)
		);

		// Decide the action before the lifecycle runs: the same
		// content or the same file version already registered
		// Complete is skipped, a registered document with drifted
		// content is reconciled, anything else is ingested.
		String action = "ingested";

		io.labber.kbadm.model.Document sameHash = driver.findDocumentBySha256(
			context.getSha256()
		);
		if( (sameHash != null) && io.labber.kbadm.model.Status.COMPLETE.getStatus().equals(sameHash.getStatus()) ) {
			action = "skipped";
		} else {
			Collection<io.labber.kbadm.model.Document> documents = driver.getDocuments(context.getName());
			if( (documents != null) && (documents.size() > 0) ) {
				io.labber.kbadm.model.Document existing = documents.iterator().next();
				if( synchronizer.matchesComplete(existing, context) ) {
					action = "skipped";
				} else {
					action = "reconciled";
				}
			}
		}

		io.labber.kbadm.model.Document document = synchronizer.synchronize(
			file, 
			context
		);

		Map<String, Object> result = new LinkedHashMap<String, Object>();
		result.put("action", action);
		result.put("name", document.getName());
		result.put("id", document.getId());
		result.put("status", document.getStatus());
		result.put("reason", document.getReason());
		result.put("sha256", document.getSha256());
		result.put("chunks", document.getChunks());

		return result;

	}

	/**
	 * List the configured knowledge bases with the endpoint,
	 * vectorstore and textsplitter each one binds, for the admin
	 * UI's knowledge base list.
	 *
	 * @return one summary row per knowledge base
	 * @throws Exception
	 */
	public List<Map<String, Object>> listKnowledgebases() throws Exception {

		Config config = configLoader.loadConfig();

		List<Map<String, Object>> knowledgebases = new ArrayList<Map<String, Object>>();

		for( KnowledgebaseConfig knowledgebase : config.getKnowledgebases() ) {
			if( (knowledgebase == null) || (knowledgebase.getName() == null) ) {
				continue;
			}
			Map<String, Object> summary = new LinkedHashMap<String, Object>();
			summary.put("name", knowledgebase.getName());
			summary.put("endpoint", knowledgebase.getEndpoint());
			summary.put("vectorstore", knowledgebase.getVectorstore());
			summary.put("textsplitter", knowledgebase.getTextsplitter());
			knowledgebases.add(summary);
		}

		return knowledgebases;

	}

	/**
	 * List the documents registered in a knowledge base, newest
	 * first, over the knowledge base's document store table.
	 *
	 * @param kb the knowledge base name
	 * @return the registered documents with their validator verdicts
	 * @throws Exception
	 */
	public List<io.labber.kbadm.model.Document> listDocuments(
		String kb
	) throws Exception {

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			configLoader.loadConfig()
		);

		// The driver queries its own schema's document registry, so
		// knowledge bases sharing a database each list their own
		// documents.
		return new ArrayList<>(driver.listDocuments());

	}

	/**
	 * List every tag that holds documents across the configured
	 * knowledge bases, each naming the knowledge base whose store
	 * carries it and the number of documents linked to it. Tags no
	 * document carries any more are left out. The desktop turns
	 * these into tag folders opening a tag-filtered Files view.
	 *
	 * @return one row per (knowledge base, tag) pair
	 * @throws Exception
	 */
	public List<Map<String, Object>> listTags(
	) throws Exception {

		Config config = configLoader.loadConfig();

		List<Map<String, Object>> tags = new ArrayList<Map<String, Object>>();

		for( KnowledgebaseConfig knowledgebase : config.getKnowledgebases() ) {
			if( (knowledgebase == null) || (knowledgebase.getName() == null) ) {
				continue;
			}
			IDriver driver = storeDriverBuilder.getDriver(
				knowledgebase.getName(), 
				config
			);
			for( Map.Entry<String, Long> entry : driver.tagCounts().entrySet() ) {
				// Tags no document carries any more would open an
				// empty Files view; the desktop only wants the
				// tags that still hold documents.
				if( entry.getValue() == null || entry.getValue() == 0 ) {
					continue;
				}
				Map<String, Object> row = new LinkedHashMap<String, Object>();
				row.put("tag", entry.getKey());
				row.put("kb", knowledgebase.getName());
				row.put("documents", entry.getValue());
				tags.add(row);
			}
		}

		return tags;

	}

	/**
	 * Delete a registered document from a knowledge base: the
	 * document chunk link rows, the vector chunk rows stamped with
	 * the document's source name, and finally the document row.
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @throws Exception
	 */
	public void deleteDocument(
		String kb, 
		String id
	) throws Exception {

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			configLoader.loadConfig()
		);

		io.labber.kbadm.model.Document document = driver.findDocument(id);

		if( document == null ) {
			throw new KBException("Document " + id + " is not registered in " + kb);
		}

		driver.deleteDocumentChunks(document);
		driver.deleteChunks(document.getName());
		driver.deleteDocument(document);

	}

	/**
	 * Replace the tags of a registered document: the document row's
	 * denormalized tag column and the store's normalized tag
	 * tables are both rewritten with the new set, so the change
	 * shows up in the document listing and the tag links alike.
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @param tags the document's new tags; an empty list clears them
	 * @return the updated document
	 * @throws Exception
	 */
	public io.labber.kbadm.model.Document setDocumentTags(
		String kb, 
		String id, 
		List<String> tags
	) throws Exception {

		io.labber.kbadm.model.Document document = this.findDocument(kb, id);

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			configLoader.loadConfig()
		);

		document.setTags(tags);

		driver.updateDocument(document);
		driver.saveTags(document, tags);

		return document;

	}

	/**
	 * Build the document synchronizer for a knowledge base from its
	 * textsplitter configuration, the way loadDocuments does, so the
	 * save path runs the same document lifecycle as ingestion.
	 *
	 * @param kb the knowledge base name
	 * @param config the loaded configuration
	 * @return the knowledge base's document synchronizer
	 * @throws Exception
	 */
	private DocumentSynchronizer synchronizer(
		String kb, 
		Config config
	) throws Exception {

		KnowledgebaseConfig knowledgebase = config.getKnowledgebaseConfig(kb);
		TextsplitterConfig textsplitter = config.getTextsplitterConfig(
			kb, 
			knowledgebase
		);
		if( textsplitter == null ) {
			textsplitter = new TextsplitterConfig();
		}

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			config
		);

		return new DocumentSynchronizer(
			driver.getStore(), 
			driver, 
			textsplitter.getIntValue("defaultChunkSize", 0), 
			textsplitter.getIntValue("minimumChunkSize", 0), 
			textsplitter.getIntValue("minimumChunkLenght", 0), 
			textsplitter.getIntValue("maximumNumberChunks", 0), 
			textsplitter.getBooleanValue("keepSeparator", true)
		);

	}

	/**
	 * Find a registered document in a knowledge base by its UUID,
	 * throwing a KBException when it is not registered.
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @return the document row
	 * @throws Exception
	 */
	private io.labber.kbadm.model.Document findDocument(
		String kb, 
		String id
	) throws Exception {

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			configLoader.loadConfig()
		);

		io.labber.kbadm.model.Document document = driver.findDocument(id);

		if( document == null ) {
			throw new KBException("Document " + id + " is not registered in " + kb);
		}

		return document;

	}

	/**
	 * Extract the chunk_index metadata value from a chunk, or -1
	 * when the metadata is missing or unreadable.
	 *
	 * @param chunk the chunk
	 * @return the chunk index, or -1
	 */
	private int chunkIndex(
		io.labber.kbadm.model.Chunk chunk
	) {
		try {
			return com.google.gson.JsonParser
				.parseString(chunk.getMetadata())
				.getAsJsonObject()
				.get("chunk_index")
				.getAsInt();
		} catch( Exception e ) {
			return -1;
		}
	}

	/**
	 * Get one registered document in full: the document row with
	 * all of its fields (verdict, tags, timestamps, content hash)
	 * plus its text - its chunks read from the vector store,
	 * ordered by their chunk_index metadata and concatenated. The
	 * editing UIs open a document through this one call.
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @return the whole document, its text under "text"
	 * @throws Exception
	 */
	public Map<String, Object> getDocument(
		String kb, 
		String id
	) throws Exception {

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			configLoader.loadConfig()
		);

		io.labber.kbadm.model.Document document = this.findDocument(
			kb, 
			id
		);

		List<io.labber.kbadm.model.Chunk> chunks = new ArrayList<io.labber.kbadm.model.Chunk>(
			driver.getChunks(document)
		);
		chunks.sort(
			(a, b) -> Integer.compare(
				this.chunkIndex(a), 
				this.chunkIndex(b)
			)
		);

		StringBuilder text = new StringBuilder();
		for( io.labber.kbadm.model.Chunk chunk : chunks ) {
			if( text.length() > 0 ) {
				text.append("\n\n");
			}
			text.append(chunk.getContent());
		}

		// Hand out the document model as it is - id, name,
		// description, verdict, tags, timestamps, hash - with the
		// reconstructed text alongside.
		Map<String, Object> result = DOCUMENT_MAPPER.convertValue(
			document, 
			new TypeReference<LinkedHashMap<String, Object>>() {}
		);
		result.put("text", text.toString());

		return result;

	}

	/**
	 * Create a document in a knowledge base from text that was
	 * never a file: ingest it through the document lifecycle
	 * (split, embed, link, validate) like synchronizeText does,
	 * then stamp the row with the caller's description and tags -
	 * the provenance derived content carries back to its source,
	 * and the tags marking it as derived. Returns the validated
	 * document.
	 *
	 * @param kb the knowledge base name
	 * @param name the document name, which doubles as the source
	 * @param description the document description, possibly null
	 * for the lifecycle's default
	 * @param text the document text
	 * @param tags the document's tags, possibly null
	 * @return the created document with its validator verdict
	 * @throws Exception
	 */
	public io.labber.kbadm.model.Document createDocument(
		String kb, 
		String name, 
		String description, 
		String text, 
		List<String> tags
	) throws Exception {

		if( (name == null) || name.trim().isEmpty() ) {
			throw new IllegalArgumentException("No document name given.");
		}
		if( text == null ) {
			throw new IllegalArgumentException("No document text given.");
		}

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			configLoader.loadConfig()
		);

		io.labber.kbadm.model.Document document = this.synchronizer(
			kb, 
			configLoader.loadConfig()
		).synchronizeText(
			name, 
			text
		);

		// Stamp the provenance description and the tags onto the
		// registered row: updateDocument rewrites the description
		// unconditionally and saveTags rewrites the normalized tag
		// tables.
		if( (description != null) && !description.trim().isEmpty() ) {
			document.setDescription(description);
		}
		if( tags != null ) {
			document.setTags(tags);
			driver.updateDocument(document);
			driver.saveTags(document, tags);
		} else if( description != null ) {
			document.setTags(null);
			driver.updateDocument(document);
		}

		return document;

	}

	/**
	 * Save the edited text of a registered document through the
	 * document lifecycle: synchronizeText reconciles the stored
	 * chunks against the new text - identical data is left alone,
	 * changed or broken chunk sets are dropped and re-ingested -
	 * then validates and re-registers. Returns the updated
	 * document with its validator verdict.
	 *
	 * @param kb the knowledge base name
	 * @param id the document UUID
	 * @param text the edited document text
	 * @return the updated document
	 * @throws Exception
	 */
	public io.labber.kbadm.model.Document saveDocumentText(
		String kb, 
		String id, 
		String text
	) throws Exception {

		if( text == null ) {
			throw new IllegalArgumentException("No document text given.");
		}

		io.labber.kbadm.model.Document document = this.findDocument(
			kb, 
			id
		);

		return this.synchronizer(
			kb, 
			configLoader.loadConfig()
		).synchronizeText(
			document.getName(), 
			text
		);

	}

}
