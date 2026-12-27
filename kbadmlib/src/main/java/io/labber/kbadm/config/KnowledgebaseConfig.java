package io.labber.kbadm.config;

import java.util.Map;

public class KnowledgebaseConfig {

	private String name;
	private String endpoint;
	private String vectorstore;
	private String textsplitter;

	/**
	 * The organization this knowledge base is declared for. A KB and its
	 * datasource belong to exactly one organization; a chat principal may
	 * reach the KB only when its authenticated organization matches this
	 * declared value. A KB without a declared organization is unreachable
	 * (the runtime check fails closed). This is the authoritative
	 * organization binding, enforced per request rather than derived
	 * from the user roster at startup.
	 */
	private String organization;

	private Map<String, Object> config;

	/**
	 * 
	 * @return
	 */
	public String getName() {
		return name;
	}

	/**
	 * 
	 * @param name
	 */
	public void setName(String name) {
		this.name = name;
	}

	/**
	 * 
	 * @return
	 */
	public String getEndpoint() {
		return endpoint;
	}

	/**
	 * 
	 * @param endpoint
	 */
	public void setEndpoint(String endpoint) {
		this.endpoint = endpoint;
	}

	/**
	 * 
	 * @return
	 */
	public String getVectorstore() {
		return vectorstore;
	}

	/**
	 * 
	 * @param vectorstore
	 */
	public void setVectorstore(String vectorstore) {
		this.vectorstore = vectorstore;
	}

	/**
	 * 
	 * @return
	 */
	public String getTextsplitter() {
		return textsplitter;
	}

	/**
	 * 
	 * @param textsplitter
	 */
	public void setTextsplitter(String textsplitter) {
		this.textsplitter = textsplitter;
	}

	/**
	 * The organization this knowledge base is declared for; null when the
	 * configuration does not declare one (which makes the KB
	 * unreachable, since the runtime organization check fails closed).
	 * 
	 * @return the declared organization, possibly null
	 */
	public String getOrganization() {
		return organization;
	}

	/**
	 * 
	 * @param organization
	 */
	public void setOrganization(String organization) {
		this.organization = organization;
	}

	/**
	 * 
	 * @return
	 */
	public Map<String, Object> getConfig() {
		return config;
	}

	/**
	 * 
	 * @param config
	 */
	public void setConfig(Map<String, Object> config) {
		this.config = config;
	}

}
