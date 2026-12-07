
//
// Copyright (c) 2019, 2023, 2024, 2025, John Grundback
// All rights reserved.
//

package io.labber.kbadm.config;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
// import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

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

	@Bean
	StoreDriverBuilder storeDriverBuilder() {
		return new PgVectorStoreDriverBuilder();
	}

	@Bean
	public WebMvcConfigurer corsConfigurer() {
		return new WebMvcConfigurer() {
			@Override
			public void addCorsMappings(@NonNull CorsRegistry registry) {
				registry.addMapping("/api/**").allowedOrigins("*");
			}
		};
	}

}
