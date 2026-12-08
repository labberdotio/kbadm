package io.labber.kbadm;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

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
					driver.vectorStore()).build()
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

		IDriver driver = storeDriverBuilder.getDriver(
			kb, 
			config
		);

		DocumentSynchronizer synchronizer = new DocumentSynchronizer(
			driver.getStore(), 
			driver, 
			this.readInt(textsplitter, "defaultChunkSize", 0), 
			this.readInt(textsplitter, "minimumChunkSize", 0), 
			this.readInt(textsplitter, "minimumChunkLenght", 0), 
			this.readInt(textsplitter, "maximumNumberChunks", 0), 
			this.readBoolean(textsplitter, "keepSeparator", true)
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
	 * Read an integer value from a textsplitter configuration, falling
	 * back to the given default when the key is missing or invalid.
	 *
	 * @param textsplitter
	 * @param key
	 * @param fallback
	 * @return
	 */
	protected int readInt(
		TextsplitterConfig textsplitter, 
		String key, 
		int fallback
	) {

		Map<String, Object> config = (textsplitter != null) ? textsplitter.getConfig() : null;
		if( config != null ) {
			Object value = config.get(key);
			if( value != null ) {
				try {
					return Integer.parseInt(value.toString());
				} catch( NumberFormatException e ) {
					// Fall through to the default.
				}
			}
		}

		return fallback;

	}

	/**
	 * Read a boolean value from a textsplitter configuration, falling
	 * back to the given default when the key is missing.
	 *
	 * @param textsplitter
	 * @param key
	 * @param fallback
	 * @return
	 */
	protected boolean readBoolean(
		TextsplitterConfig textsplitter, 
		String key, 
		boolean fallback
	) {

		Map<String, Object> config = (textsplitter != null) ? textsplitter.getConfig() : null;
		if( config != null ) {
			Object value = config.get(key);
			if( value != null ) {
				return Boolean.parseBoolean(value.toString());
			}
		}

		return fallback;

	}

}
