
//
// Copyright (c) 2019, 2023, 2024, 2025, 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import java.time.Duration;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
// import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.labber.kbadm.impl.neo4j.Neo4jStoreDriverBuilder;
import io.labber.kbadm.impl.pgvector.PgVectorStoreDriverBuilder;
import io.labber.kbadm.store.StoreDriverBuilder;

@Configuration
@EntityScan(basePackages = { "io.labber", "io.labber.app", "io.labber.kbadm" })
@ComponentScan(basePackages = { "io.labber", "io.labber.app", "io.labber.kbadm" })
public class ApplicationConfig {

	@Bean
	ConfigLoader configLoader() {
		return new ConfigLoader();
	}

	/**
	 * Builds the store driver builder from the kbadm.store.driver
	 * application property (pgvector | neo4j); defaults to pgvector
	 * when the property is not set. The kbadm.openai.timeout property
	 * sets the request timeout applied to the OpenAI-compatible model
	 * clients built by the driver builder.
	 * 
	 * @param storeDriver
	 * @param timeout
	 * @return
	 */
	@Bean
	StoreDriverBuilder storeDriverBuilder(
		@Value("${kbadm.store.driver:pgvector}") String storeDriver,
		@Value("${kbadm.openai.timeout:600s}") Duration timeout
	) {
		if( "pgvector".equalsIgnoreCase(storeDriver) ) {
			PgVectorStoreDriverBuilder builder = new PgVectorStoreDriverBuilder();
			builder.setTimeout(timeout);
			return builder;
		}
		if( "neo4j".equalsIgnoreCase(storeDriver) ) {
			return new Neo4jStoreDriverBuilder();
		}
		throw new IllegalArgumentException(
			"Unknown kbadm.store.driver '" + storeDriver + 
			"', expected pgvector or neo4j"
		);
	}

//	@Bean
//	public Driver driver() {
//	    return GraphDatabase.driver("neo4j://<host>:<bolt-port>",
//	            AuthTokens.basic("<username>", "<password>"));
//	}
//
//	@Bean
//	public VectorStore vectorStore(Driver driver, EmbeddingModel embeddingModel) {
//	    return Neo4jVectorStore.builder(driver, embeddingModel)
//	        .databaseName("neo4j")                // Optional: defaults to "neo4j"
//	        .distanceType(Neo4jDistanceType.COSINE) // Optional: defaults to COSINE
//	        .embeddingDimension(1536)                      // Optional: defaults to 1536
//	        .label("Document")                     // Optional: defaults to "Document"
//	        .embeddingProperty("embedding")        // Optional: defaults to "embedding"
//	        .indexName("custom-index")             // Optional: defaults to "spring-ai-document-index"
//	        .initializeSchema(true)                // Optional: defaults to false
//	        .batchingStrategy(new TokenCountBatchingStrategy()) // Optional: defaults to TokenCountBatchingStrategy
//	        .build();
//	}
//
//	// This can be any EmbeddingModel implementation
//	@Bean
//	public EmbeddingModel embeddingModel() {
//	    return new OpenAiEmbeddingModel(new OpenAiApi(System.getenv("OPENAI_API_KEY")));
//	}

	@Bean
	public WebMvcConfigurer corsConfigurer() {
		return new WebMvcConfigurer() {
			@Override
			public void addCorsMappings(@NonNull CorsRegistry registry) {
				// /api/** serves the admin UI (kbadmui); the /load, /ask and
				// /refs routes are the legacy KB endpoints the UI also calls.
				// All methods are allowed: without them the default only
				// covers GET/HEAD/POST and the document PUT/DELETE calls
				// from a dev-served front-end are rejected as invalid CORS.
				registry.addMapping("/api/**").allowedOrigins("*").allowedMethods("*");
				registry.addMapping("/load/**").allowedOrigins("*").allowedMethods("*");
				registry.addMapping("/ask/**").allowedOrigins("*").allowedMethods("*");
				registry.addMapping("/refs/**").allowedOrigins("*").allowedMethods("*");
			}

			@Override
			public void addViewControllers(@NonNull ViewControllerRegistry registry) {
				// Spring maps welcome pages to the context root only, so
				// forward the KBOS directory URLs to the client index.
				registry.addViewController("/kbos").setViewName("forward:/kbos/index.html");
				registry.addViewController("/kbos/").setViewName("forward:/kbos/index.html");
			}
		};
	}

}
