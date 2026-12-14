//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * A deterministic test embedding model for the clean-namespace test
 * knowledge bases: every text hashes to the same vector of the test
 * dimension count, so the ingest path can embed real chunks without
 * any live embedding endpoint.
 *
 * @author john
 *
 */
public class TestEmbeddingModel implements EmbeddingModel {

	/**
	 *
	 * @param request
	 * @return
	 */
	@Override
	public EmbeddingResponse call(
		EmbeddingRequest request
	) {

		List<Embedding> embeddings = new ArrayList<Embedding>();

		List<String> instructions = request.getInstructions();
		if( instructions != null ) {
			for( int i = 0; i < instructions.size(); i++ ) {
				embeddings.add(
					new Embedding(
						deterministicVector(instructions.get(i)), 
						i
					)
				);
			}
		}

		return new EmbeddingResponse(embeddings);

	}

	/**
	 *
	 * @param document
	 * @return
	 */
	@Override
	public float[] embed(
		Document document
	) {
		return this.embed(
			this.getEmbeddingContent(document)
		);
	}

	/**
	 * A stable pseudo-random vector for the given text; the tests only
	 * need distinct, well-formed vectors, never semantic ones.
	 *
	 * @param text
	 * @return
	 */
	protected static float[] deterministicVector(
		String text
	) {

		float[] vector = new float[TestKnowledgeBase.DIMENSIONS];

		Random random = new Random(
			(text != null) ? text.hashCode() : 0
		);
		for( int i = 0; i < vector.length; i++ ) {
			vector[i] = random.nextFloat() / 10.0f;
		}

		return vector;

	}

}