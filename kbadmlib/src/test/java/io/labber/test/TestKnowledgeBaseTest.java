//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.test;

import javax.sql.DataSource;

import org.junit.After;
import org.junit.Before;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Base class for test suites that run against a clean knowledge base
 * namespace. Each subclass picks a unique schema name via
 * getTestSchemaName(); the schema is created fresh before every test
 * and destroyed after it, so each test runs against an empty,
 * self-contained knowledge base and nothing outside the schema is
 * touched.
 *
 * The subclass must define its datasource and template beans in its
 * Spring configuration with TestKnowledgeBase.createPinnedDataSource(getTest
 * SchemaName()) so the driver's unqualified SQL routes to the schema.
 *
 * @author john
 *
 */
public abstract class TestKnowledgeBaseTest {

	private TestKnowledgeBase knowledgeBase = null;

	/**
	 * The dedicated schema for this suite; must be unique across all
	 * suites, e.g. "testkb_synchronizertest".
	 *
	 * @return
	 */
	public abstract String getTestSchemaName();

	/**
	 * Create the suite's knowledge base namespace before each test; a
	 * leftover schema from a previous run is dropped first.
	 *
	 * @throws Exception
	 */
	@Before
	public void createTestKnowledgeBase() throws Exception {

		this.knowledgeBase = new TestKnowledgeBase(this.getTestSchemaName());
		this.knowledgeBase.create();

	}

	/**
	 * Destroy the suite's knowledge base namespace after each test.
	 *
	 * @throws Exception
	 */
	@After
	public void destroyTestKnowledgeBase() throws Exception {

		if( this.knowledgeBase != null ) {
			this.knowledgeBase.destroy();
			this.knowledgeBase = null;
		}

	}

	/**
	 * The knowledge base namespace for the current test.
	 *
	 * @return
	 */
	public TestKnowledgeBase getKnowledgeBase() {
		return this.knowledgeBase;
	}

	/**
	 * A standalone template for setup and teardown; it connects with
	 * the default search_path, so statements against it must be fully
	 * qualified.
	 *
	 * @return
	 */
	public static JdbcTemplate getSetupJdbcTemplate() {
		return TestKnowledgeBase.createSetupJdbcTemplate();
	}

	/**
	 * A datasource pinned to the given schema.
	 *
	 * @param schemaName
	 * @return
	 */
	public static DataSource getPinnedDataSource(
		String schemaName
	) {
		return TestKnowledgeBase.createPinnedDataSource(schemaName);
	}

}