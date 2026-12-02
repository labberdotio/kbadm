package io.labber.kbadm.config;

import java.io.IOException;
import java.nio.charset.Charset;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ResourceLoader;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.ToNumberPolicy;

public class ConfigLoader {

	private static final String DEFAULT_CONFIG_PATH = "classpath:config.json";

	@Autowired
	private ResourceLoader resourceLoader;

	/**
	 * 
	 * @return
	 * @throws IOException
	 */
	public Config loadConfig() throws IOException {
		return loadConfig(resolveConfigPath());
	}

	/**
	 * 
	 * @param path
	 * @return
	 * @throws IOException
	 */
	public Config loadConfig(String path) throws IOException {
		Gson gson = new GsonBuilder()
			.setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
			.create();
		// return new Gson().fromJson(
		return gson.fromJson(
			resourceLoader.getResource(
				path
			).getContentAsString(
				Charset.defaultCharset()
			),
			Config.class
		);
	}

	/**
	 * Resolves which config.json to load: an explicit kbadm.config.path
	 * (system property or environment variable) wins; otherwise the
	 * profile-specific classpath resource config/{profile}/config.json
	 * (profile from kbadm.profile or KBADM_PROFILE) when it exists;
	 * otherwise the classpath root config.json.
	 * 
	 * @return the resource path to load
	 */
	private String resolveConfigPath() {
		String path = System.getProperty("kbadm.config.path");
		if( path == null || path.isEmpty() ) {
			path = System.getenv("KBADM_CONFIG_PATH");
		}
		if( path != null && !path.isEmpty() ) {
			return path;
		}

		String profile = System.getProperty("kbadm.profile");
		if( profile == null || profile.isEmpty() ) {
			profile = System.getenv("KBADM_PROFILE");
		}
		if( profile != null && !profile.isEmpty() ) {
			String profilePath = "classpath:config/" + profile + "/config.json";
			try {
				if( resourceLoader.getResource(profilePath).exists() ) {
					return profilePath;
				}
			} catch( Exception e ) {
				// fall back to the default config below
			}
		}
		return DEFAULT_CONFIG_PATH;
	}

	/**
	 * 
	 * @param file
	 * @return
	 * @throws IOException
	 */
	public Config loadConfigFromFile(String file) throws IOException {
		Gson gson = new GsonBuilder()
			.setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
			.create();
		// return new Gson().fromJson(
		return gson.fromJson(
			resourceLoader.getResource(
				"classpath:" + file
			).getContentAsString(
				Charset.defaultCharset()
			),
			Config.class
		);
	}

	/**
	 * 
	 * @param data
	 * @return
	 * @throws IOException
	 */
	public Config loadConfigFromData(String data) throws IOException {
		Gson gson = new GsonBuilder()
			.setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
			.create();
		// return new Gson().fromJson(
		return gson.fromJson(
			data,
			Config.class
		);
	}

	

}
