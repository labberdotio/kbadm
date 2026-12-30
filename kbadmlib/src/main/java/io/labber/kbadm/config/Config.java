package io.labber.kbadm.config;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Locale;

public class Config {

	private Collection<EndpointConfig> endpoints = new ArrayList<EndpointConfig>();
	private Collection<DatasourceConfig> datasources = new ArrayList<DatasourceConfig>();
	private Collection<TextsplitterConfig> textsplitters = new ArrayList<TextsplitterConfig>();
	private Collection<VectorstoreConfig> vectorstores = new ArrayList<VectorstoreConfig>();
	private Collection<OrganizationConfig> organizations = new ArrayList<OrganizationConfig>();
	private Collection<KnowledgebaseConfig> knowledgebases = new ArrayList<KnowledgebaseConfig>();
	private Collection<DataActionConfig> dataActions = new ArrayList<DataActionConfig>();

	/**
	 * 
	 * @return
	 */
	public Collection<EndpointConfig> getEndpoints() {
		return endpoints;
	}

	/**
	 * 
	 * @param endpoints
	 */
	public void setEndpoints(Collection<EndpointConfig> endpoints) {
		this.endpoints = endpoints;
	}

	/**
	 * 
	 * @return
	 */
	public Collection<DatasourceConfig> getDatasources() {
		return datasources;
	}

	/**
	 * 
	 * @param datasources
	 */
	public void setDatasources(Collection<DatasourceConfig> datasources) {
		this.datasources = datasources;
	}

	/**
	 * 
	 * @return
	 */
	public Collection<TextsplitterConfig> getTextsplitters() {
		return textsplitters;
	}

	/**
	 * 
	 * @param textsplitters
	 */
	public void setTextsplitters(Collection<TextsplitterConfig> textsplitters) {
		this.textsplitters = textsplitters;
	}

	/**
	 * 
	 * @return
	 */
	public Collection<VectorstoreConfig> getVectorstores() {
		return vectorstores;
	}

	/**
	 * 
	 * @param vectorstores
	 */
	public void setVectorstores(Collection<VectorstoreConfig> vectorstores) {
		this.vectorstores = vectorstores;
	}

	/**
	 * 
	 * @return
	 */
	public Collection<OrganizationConfig> getOrganizations() {
		return organizations;
	}

	/**
	 * 
	 * @param organizations
	 */
	public void setOrganizations(Collection<OrganizationConfig> organizations) {
		this.organizations = organizations;
	}

	/**
	 * 
	 * @return
	 */
	public Collection<KnowledgebaseConfig> getKnowledgebases() {
		return knowledgebases;
	}

	/**
	 * 
	 * @param knowledgebases
	 */
	public void setKnowledgebases(Collection<KnowledgebaseConfig> knowledgebases) {
		this.knowledgebases = knowledgebases;
	}

	/**
	 * Fixed data actions over existing tables. This collection is empty
	 * for configurations that do not use the data-action API.
	 *
	 * @return the registered data actions
	 */
	public Collection<DataActionConfig> getDataActions() {
		return dataActions;
	}

	/**
	 *
	 * @param dataActions the registered data actions
	 */
	public void setDataActions(Collection<DataActionConfig> dataActions) {
		this.dataActions = dataActions;
	}

	/**
	 * Canonical knowledge-base identity. Configuration lookup has always
	 * been case-insensitive; authorization must use the same identity so
	 * a case variant cannot select a different security scope.
	 *
	 * @param knowledgebase the configured or requested name
	 * @return trimmed lowercase name, or null for a null input
	 */
	public static String normalize(
		String knowledgebase
	) {
		return knowledgebase == null ? null : knowledgebase.trim().toLowerCase(Locale.ROOT);
	}

	/**
	 * 
	 * @param kb
	 * @return
	 */
	public KnowledgebaseConfig getKnowledgebaseConfig(
		String kb
	) {
		String normalized = normalize(kb);
		if( normalized == null || normalized.isEmpty() ) {
			return null;
		}
		KnowledgebaseConfig match = null;
		for( KnowledgebaseConfig knowledgebase : this.getKnowledgebases() ) {
			if( knowledgebase != null &&
				normalize(knowledgebase.getName()) != null &&
				normalize(knowledgebase.getName()).equals(normalized) ) {
				if( match != null ) {
					throw new IllegalStateException(
						"Duplicate knowledge base name: " + kb
					);
				}
				match = knowledgebase;
			}
		}
		return match;
	}

	/**
	 * 
	 * @param kb
	 * @param knowledgebase
	 * @return
	 */
	public EndpointConfig getEndpointConfig(
		String kb, 
		KnowledgebaseConfig knowledgebase
	) {
		Config config = this;
		if( (knowledgebase != null) && 
			(knowledgebase.getEndpoint() != null) ) {
			for( EndpointConfig endpoint : config.getEndpoints() ) {
				if( endpoint != null ) {
					if( endpoint.getName() != null ) {
						if( endpoint.getName().equalsIgnoreCase(
							knowledgebase.getEndpoint()
						) ) {
							return endpoint;
						}
					}
				}
			}
		}
		return null;
	}

	/**
	 * The knowledge base's chat endpoint: the endpoint named by the
	 * knowledge base config's optional "chatEndpoint" key when it is
	 * present and resolvable, otherwise the knowledge base's normal
	 * endpoint. The chat endpoint supplies the chat model while the
	 * normal endpoint keeps supplying the embedding model, so a
	 * knowledge base can chat through a different backend (AWS
	 * Bedrock) without moving its embeddings.
	 *
	 * @param kb
	 * @param knowledgebase
	 * @return
	 */
	public EndpointConfig getChatEndpointConfig(
		String kb, 
		KnowledgebaseConfig knowledgebase
	) {
		if( (knowledgebase != null) && 
			(knowledgebase.getConfig() != null) ) {
			Object chatEndpoint = knowledgebase.getConfig().get("chatEndpoint");
			if( (chatEndpoint != null) && 
				(!chatEndpoint.toString().isEmpty()) ) {
				for( EndpointConfig endpoint : this.getEndpoints() ) {
					if( (endpoint != null) && 
						(endpoint.getName() != null) && 
						(endpoint.getName().equalsIgnoreCase(
							chatEndpoint.toString()
						) ) ) {
						return endpoint;
					}
				}
			}
		}
		return this.getEndpointConfig(kb, knowledgebase);
	}

	/**
	 * 
	 * @param kb
	 * @param knowledgebase
	 * @return
	 */
	public VectorstoreConfig getVectorstoreConfig(
		String kb, 
		KnowledgebaseConfig knowledgebase
	) {
		Config config = this;
		if( (knowledgebase != null) && 
			(knowledgebase.getVectorstore() != null) ) {
			for( VectorstoreConfig vectorstore : config.getVectorstores() ) {
				if( vectorstore != null ) {
					if( vectorstore.getName() != null ) {
						if( vectorstore.getName().equalsIgnoreCase(
							knowledgebase.getVectorstore()
						) ) {
							return vectorstore;
						}
					}
				}
			}
		}
		return null;
	}

	/**
	 * 
	 * @param kb
	 * @param vectorstore
	 * @return
	 */
	public DatasourceConfig getDatasourceConfig(
		String kb, 
		VectorstoreConfig vectorstore
	) {
		Config config = this;
		if( (vectorstore != null) && 
			(vectorstore.getDatasource() != null) ) {
			for( DatasourceConfig datasource : config.getDatasources() ) {
				if( datasource != null ) {
					if( datasource.getName() != null ) {
						if( datasource.getName().equalsIgnoreCase(
							vectorstore.getDatasource()
						) ) {
							return datasource;
						}
					}
				}
			}
		}
		return null;
	}

	/**
	 * 
	 * @param kb
	 * @param knowledgebase
	 * @return
	 */
	public TextsplitterConfig getTextsplitterConfig(
		String kb, 
		KnowledgebaseConfig knowledgebase
	) {
		Config config = this;
		if( (knowledgebase != null) && 
			(knowledgebase.getTextsplitter() != null) ) {
			for( TextsplitterConfig textsplitter : config.getTextsplitters() ) {
				if( textsplitter != null ) {
					if( textsplitter.getName() != null ) {
						if( textsplitter.getName().equalsIgnoreCase(
							knowledgebase.getTextsplitter()
						) ) {
							return textsplitter;
						}
					}
				}
			}
		}
		return null;
	}

	/**
	 * Whether another configured knowledge base can resolve to the same
	 * physical vector store. The comparison includes the datasource and
	 * the schema/table (or backend equivalent), not just the vectorstore
	 * name: two names can still point at one physical table.
	 *
	 * <p>An unresolved configuration is treated as shared rather than
	 * private. That is the fail-closed choice: without a complete chain we
	 * cannot prove that legacy unscoped rows are safe to read.</p>
	 *
	 * @param kb the knowledge base to inspect
	 * @return true when sharing is possible
	 * @throws IllegalStateException when the selected KB chain is incomplete
	 */
	public boolean isVectorStoreShared(
		String kb
	) {
		KnowledgebaseConfig knowledgebase = this.getKnowledgebaseConfig(kb);
		if( knowledgebase == null ) {
			throw new IllegalStateException(
				"Unknown knowledge base: " + kb
			);
		}
		VectorstoreConfig vectorstore = this.getVectorstoreConfig(
			kb, knowledgebase
		);
		DatasourceConfig datasource = this.getDatasourceConfig(
			kb, vectorstore
		);
		if( vectorstore == null || datasource == null ) {
			throw new IllegalStateException(
				"Incomplete vector-store configuration for knowledge base: " + kb
			);
		}

		String selected = this.physicalStoreKey(vectorstore, datasource);
		int matches = 0;
		if( this.getKnowledgebases() != null ) {
			for( KnowledgebaseConfig candidate : this.getKnowledgebases() ) {
				if( candidate == null ) {
					continue;
				}
				VectorstoreConfig candidateStore = this.getVectorstoreConfig(
					candidate.getName(), candidate
				);
				DatasourceConfig candidateDatasource = this.getDatasourceConfig(
					candidate.getName(), candidateStore
				);
				if( candidateStore == null || candidateDatasource == null ) {
					return true;
				}
				if( selected.equals(
					this.physicalStoreKey(candidateStore, candidateDatasource)
				) ) {
					matches++;
				}
			}
		}
		return matches > 1;
	}

	/** A non-secret physical-location key for sharing detection. */
	private String physicalStoreKey(
		VectorstoreConfig vectorstore,
		DatasourceConfig datasource
	) {
		java.util.Map<String, Object> datasourceConfig =
			(datasource.getConfig() == null)
				? java.util.Map.of() : datasource.getConfig();
		java.util.Map<String, Object> storeConfig =
			(vectorstore.getConfig() == null)
				? java.util.Map.of() : vectorstore.getConfig();

		String location = stringValue(datasourceConfig, "url");
		if( location == null ) {
			location = stringValue(datasourceConfig, "uri");
		}
		if( location == null ) {
			location = "datasource:" + datasource.getName();
		}
		String schema = stringValue(storeConfig, "schemaName");
		if( schema == null ) {
			schema = stringValue(storeConfig, "database");
		}
		if( schema == null ) {
			schema = "public";
		}
		String table = stringValue(storeConfig, "vectorTableName");
		if( table == null ) {
			table = stringValue(storeConfig, "collectionName");
		}
		if( table == null ) {
			table = stringValue(storeConfig, "indexName");
		}
		if( table == null ) {
			table = vectorstore.getName();
		}
		return location + "\n" + schema + "\n" + table;
	}

	/** Read a config value without turning a missing value into "null". */
	private static String stringValue(
		java.util.Map<String, Object> values,
		String key
	) {
		Object value = values.get(key);
		if( value == null || value.toString().trim().isEmpty() ) {
			return null;
		}
		return value.toString().trim();
	}

}
