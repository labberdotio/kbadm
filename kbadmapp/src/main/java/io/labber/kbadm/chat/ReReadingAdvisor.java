package io.labber.kbadm.chat;

import java.util.Map;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.prompt.PromptTemplate;

public class ReReadingAdvisor implements BaseAdvisor {

	private static final String DEFAULT_RE2_ADVISE_TEMPLATE = """
			{re2_input_query}
			Read the question again: {re2_input_query}
			""";

	private final String re2AdviseTemplate;

	private int order = 0;

	public ReReadingAdvisor() {
		this(DEFAULT_RE2_ADVISE_TEMPLATE);
	}

	public ReReadingAdvisor(String re2AdviseTemplate) {
		this.re2AdviseTemplate = re2AdviseTemplate;
	}

	/**
	 * Reverse of this advisor's augmentation: given user text that
	 * was rendered through the re-reading template, recover the
	 * original question. Used by the RAG vector store wrapper so
	 * retrieval searches the plain question instead of the doubled
	 * text, which ranks poorly.
	 * 
	 * @param text the augmented (or plain) user text
	 * @return the original question when the text carries the
	 *  re-reading duplication, otherwise the text unchanged
	 */
	public static String unwrap(
		String text
	) {
		if( text == null ) {
			return null;
		}
		String prefix = "Read the question again: ";
		int marker = text.indexOf("\n" + prefix);
		if( marker < 0 ) {
			return text;
		}
		String question = text.substring(0, marker);
		String rest = text.substring(marker + 1 + prefix.length());
		// The template renders "question\nRead the question again:
		// question"; anything else that merely contains the marker
		// is left alone.
		if( rest.equals(question) || rest.equals(question + "\n") ) {
			return question;
		}
		return text;
	}

	@Override
	public ChatClientRequest before(ChatClientRequest chatClientRequest, AdvisorChain advisorChain) {
		String augmentedUserText = PromptTemplate.builder()
			.template(this.re2AdviseTemplate)
			.variables(Map.of("re2_input_query", chatClientRequest.prompt().getUserMessage().getText()))
			.build()
			.render();

		return chatClientRequest.mutate()
			.prompt(chatClientRequest.prompt().augmentUserMessage(augmentedUserText))
			.build();
	}

	@Override
	public ChatClientResponse after(ChatClientResponse chatClientResponse, AdvisorChain advisorChain) {
		return chatClientResponse;
	}

	@Override
	public int getOrder() {
		return this.order;
	}

	public ReReadingAdvisor withOrder(int order) {
		this.order = order;
		return this;
	}

}
