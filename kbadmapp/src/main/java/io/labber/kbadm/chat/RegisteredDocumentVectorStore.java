//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.chat;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import io.labber.kbadm.config.Config;
import io.labber.kbadm.driver.IDriver;
import io.labber.kbadm.model.DocumentChunk;

/**
 * A read-only vector-store view restricted to documents registered in
 * one knowledge base and organization.
 *
 * <p>Registry membership is necessary but not sufficient: document and
 * chunk tables can be shared by vector tables in the same schema. The
 * wrapper therefore checks the lifecycle link, the document id and name,
 * and the knowledgebase/organization scope again after every similarity
 * search. In a shared physical store both registry rows and chunks must
 * carry the exact scope. A private store may still contain legacy rows
 * without scope metadata; those rows remain readable only there.</p>
 *
 * <p>The registry is loaded once per wrapper. ChatService creates the
 * wrapper for one request's advisor, so neither the allowlist nor the
 * authorization context is shared between concurrent requests. A
 * registry or link-table error is always an error; there is no fallback
 * to an unscoped search.</p>
 *
 * @author john
 */
public class RegisteredDocumentVectorStore implements VectorStore {

	private static final String PARENT_DOCUMENT_ID = "parent_document_id";
	private static final String SOURCE = "source";
	private static final String KNOWLEDGEBASE = "knowledgebase";
	private static final String ORGANIZATION = "organization";

	private final VectorStore delegate;
	private final IDriver driver;
	private final String knowledgebase;
	private final String organization;
	private final boolean sharedStore;

	private Registry registry;

	/**
	 * @param delegate the raw vector store
	 * @param driver the driver bound to the selected knowledge base
	 * @param knowledgebase the canonical knowledge-base name
	 * @param organization the authenticated organization
	 * @param sharedStore whether another knowledgebase can use the same physical store
	 */
	public RegisteredDocumentVectorStore(
		VectorStore delegate,
		IDriver driver,
		String knowledgebase,
		String organization,
		boolean sharedStore
	) {
		if( delegate == null || driver == null ) {
			throw new IllegalArgumentException(
				"A vector store and its bound driver are required."
			);
		}
		String normalized = Config.normalizeKb(knowledgebase);
		if( normalized == null || normalized.isEmpty() ||
			organization == null || organization.trim().isEmpty() ) {
			throw new IllegalArgumentException(
				"A knowledge-base name and organization are required for retrieval scope."
			);
		}
		this.delegate = delegate;
		this.driver = driver;
		this.knowledgebase = normalized;
		this.organization = organization.trim();
		this.sharedStore = sharedStore;
	}

	/** Retrieval wrappers must never become an ingestion write path. */
	@Override
	public void add(
		List<Document> documents
	) {
		throw new UnsupportedOperationException(
			"A scoped retrieval store is read-only."
		);
	}

	/** Retrieval wrappers must never become a deletion path. */
	@Override
	public void delete(
		List<String> idList
	) {
		throw new UnsupportedOperationException(
			"A scoped retrieval store is read-only."
		);
	}

	/** Retrieval wrappers must never become a deletion path. */
	@Override
	public void delete(
		Filter.Expression filterExpression
	) {
		throw new UnsupportedOperationException(
			"A scoped retrieval store is read-only."
		);
	}

	@Override
	public List<Document> similaritySearch(
		SearchRequest request
	) {
		if( request == null ) {
			throw new IllegalArgumentException("A search request is required.");
		}

		Registry scope = this.registry();
		if( scope.documents.isEmpty() ) {
			return List.of();
		}

		Filter.Expression registeredDocuments =
			new FilterExpressionBuilder().in(
				PARENT_DOCUMENT_ID, scope.documents.keySet().toArray()
			).build();
		Filter.Expression filter = registeredDocuments;
		if( this.sharedStore ) {
			Filter.Expression knowledgebaseScope = new FilterExpressionBuilder()
				.eq(KNOWLEDGEBASE, this.knowledgebase).build();
			Filter.Expression organizationScope = new FilterExpressionBuilder()
				.eq(ORGANIZATION, this.organization).build();
			Filter.Expression exactScope = new Filter.Expression(
				Filter.ExpressionType.AND, knowledgebaseScope, organizationScope
			);
			filter = new Filter.Expression(
				Filter.ExpressionType.AND, registeredDocuments, exactScope
			);
		}
		if( request.getFilterExpression() != null ) {
			filter = new Filter.Expression(
				Filter.ExpressionType.AND,
				request.getFilterExpression(),
				filter
			);
		}

		List<Document> found = this.delegate.similaritySearch(
			SearchRequest.from(request).filterExpression(filter).build()
		);
		if( found == null || found.isEmpty() ) {
			return List.of();
		}

		// Do not trust the store's filter implementation alone. A shared
		// store, an old row, or a malformed lifecycle row must not reach
		// the prompt or the citation recorder.
		List<Document> allowed = new ArrayList<Document>();
		for( Document document : found ) {
			if( scope.allows(document) ) {
				allowed.add(document);
			}
		}
		return allowed;
	}

	/**
	 * Load and validate the registry once for this request-scoped wrapper.
	 * Foreign rows are ignored, while an invalid row in the requested
	 * scope fails the whole retrieval instead of being silently skipped.
	 *
	 * @return the validated retrieval scope
	 */
	private synchronized Registry registry() {
		if( this.registry != null ) {
			return this.registry;
		}
		try {
			Collection<io.labber.kbadm.model.Document> documents =
				this.driver.listDocuments();
			if( documents == null ) {
				throw new IllegalStateException(
					"The knowledge-base document registry is unavailable."
				);
			}

			Map<String, RegisteredDocument> registered =
				new HashMap<String, RegisteredDocument>();
			Set<String> names = new HashSet<String>();
			Map<String, String> vectorOwners = new HashMap<String, String>();
			for( io.labber.kbadm.model.Document document : documents ) {
				if( document == null || document.getId() == null ||
					document.getName() == null ) {
					throw new IllegalStateException(
						"The document registry contains an incomplete row."
					);
				}
				String documentId = canonicalUuid(document.getId());
				if( documentId == null || registered.containsKey(documentId) ) {
					throw new IllegalStateException(
						"The document registry contains an invalid or duplicate id."
					);
				}

				// A row for another organization is not an error: shared
				// registries legitimately contain other organizations' rows.
				if( !this.documentInScope(document) ) {
					continue;
				}
				if( !names.add(document.getName()) ) {
					throw new IllegalStateException(
						"The document registry contains duplicate names in one scope."
					);
				}

				Collection<DocumentChunk> links =
					this.driver.getDocumentChunks(document);
				if( links == null ) {
					throw new IllegalStateException(
						"The document chunk registry is unavailable."
					);
				}
				Set<String> vectorIds = new HashSet<String>();
				for( DocumentChunk link : links ) {
					if( link == null ) {
						throw new IllegalStateException(
							"The document chunk registry contains an invalid row."
						);
					}
					String linkedDocument = canonicalUuid(
						link.getDocumentId()
					);
					String vectorId = canonicalUuid(link.getVectorId());
					if( !documentId.equals(linkedDocument) || vectorId == null ) {
						throw new IllegalStateException(
							"The document chunk registry contains an inconsistent link."
						);
					}
					String owner = vectorOwners.putIfAbsent(vectorId, documentId);
					if( owner != null && !owner.equals(documentId) ) {
						throw new IllegalStateException(
							"A vector row is linked to more than one document in one scope."
						);
					}
					vectorIds.add(vectorId);
				}
				registered.put(
					documentId, new RegisteredDocument(document.getName(), vectorIds)
				);
			}
			this.registry = new Registry(registered);
			return this.registry;
		} catch( Exception e ) {
			throw new IllegalStateException(
				"Could not establish retrieval scope from the document registry.", e
			);
		}
	}

	/** Whether a registry row belongs to this request's scope. */
	private boolean documentInScope(
		io.labber.kbadm.model.Document document
	) {
		return this.scopeMatches(document.getKnowledgebase(), document.getOrganization());
	}

	/**
	 * Apply the legacy-row policy to either a registry row or a chunk.
	 * Incomplete scope metadata is never treated as a legacy row.
	 */
	private boolean scopeMatches(
		String rowKnowledgebase,
		String rowOrganization
	) {
		boolean hasKnowledgebase = rowKnowledgebase != null && !rowKnowledgebase.trim().isEmpty();
		boolean hasOrganization = rowOrganization != null && !rowOrganization.trim().isEmpty();
		if( this.sharedStore ) {
			return hasKnowledgebase && hasOrganization && this.knowledgebase.equals(
				Config.normalizeKb(rowKnowledgebase)
			) && this.organization.equals(rowOrganization.trim());
		}
		if( hasKnowledgebase != hasOrganization ) {
			return false;
		}
		if( !hasKnowledgebase ) {
			return true;
		}
		return this.knowledgebase.equals(Config.normalizeKb(rowKnowledgebase)) &&
			this.organization.equals(rowOrganization.trim());
	}

	/** Canonical UUID form used for both registry rows and vector metadata. */
	private static String canonicalUuid(
		String value
	) {
		if( value == null ) {
			return null;
		}
		try {
			return UUID.fromString(value.trim()).toString();
		} catch( IllegalArgumentException e ) {
			return null;
		}
	}

	/** The registered documents and their allowed vector-row ids. */
	private final class Registry {

		private final Map<String, RegisteredDocument> documents;

		private Registry(
			Map<String, RegisteredDocument> documents
		) {
			this.documents = documents;
		}

		private boolean allows(
			Document chunk
		) {
			if( chunk == null || chunk.getMetadata() == null ) {
				return false;
			}
			Map<String, Object> metadata = chunk.getMetadata();
			String parent = canonicalUuid(
				metadata.get(PARENT_DOCUMENT_ID) == null
					? null : metadata.get(PARENT_DOCUMENT_ID).toString()
			);
			String vectorId = canonicalUuid(chunk.getId());
			if( parent == null || vectorId == null ) {
				return false;
			}
			RegisteredDocument document = this.documents.get(parent);
			if( document == null || !document.vectorIds.contains(vectorId) ) {
				return false;
			}
			Object source = metadata.get(SOURCE);
			if( source == null || !document.name.equals(source.toString()) ) {
				return false;
			}

			Object chunkKnowledgebase = metadata.get(KNOWLEDGEBASE);
			Object chunkOrganization = metadata.get(ORGANIZATION);
			return RegisteredDocumentVectorStore.this.scopeMatches(
				(chunkKnowledgebase == null) ? null : chunkKnowledgebase.toString(),
				(chunkOrganization == null) ? null : chunkOrganization.toString()
			);
		}

	}

	/** One registered document and the vector rows linked to it. */
	private static final class RegisteredDocument {

		private final String name;
		private final Set<String> vectorIds;

		private RegisteredDocument(
			String name,
			Set<String> vectorIds
		) {
			this.name = name;
			this.vectorIds = vectorIds;
		}

	}

}
