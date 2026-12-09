package io.labber.kbadm.config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ResourceLoader;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.ToNumberPolicy;

public class ConfigLoader {

	private static final String DEFAULT_CONFIG_PATH = "classpath:config.json";

	/**
	 * The live configuration file's default location: a kbadm-config.json
	 * beside the application's working directory. The knowledge base
	 * manager writes newly created knowledge bases there so they survive
	 * restarts without repacking the application; when the file exists it
	 * takes precedence over the packaged classpath config.
	 */
	public static final String DEFAULT_LIVE_CONFIG_PATH = "kbadm-config.json";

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
	 * The path of the live configuration file the knowledge base
	 * manager writes to: an explicit kbadm.config.live (system property
	 * or KBADM_CONFIG_LIVE environment variable) wins, the packaged
	 * default is a kbadm-config.json in the working directory.
	 *
	 * @return the live config file path
	 */
	public String liveConfigPath() {
		String path = System.getProperty("kbadm.config.live");
		if( path == null || path.isEmpty() ) {
			path = System.getenv("KBADM_CONFIG_LIVE");
		}
		if( path == null || path.isEmpty() ) {
			return DEFAULT_LIVE_CONFIG_PATH;
		}
		return path;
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
	 * (system property or environment variable) wins; then the live
	 * configuration file (a kbadm-config.json in the working directory
	 * by default) when it exists - the knowledge base manager writes
	 * newly created knowledge bases there; otherwise the profile-specific
	 * classpath resource config/{profile}/config.json (profile from
	 * kbadm.profile or KBADM_PROFILE) when it exists; otherwise the
	 * classpath root config.json.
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

		File live = liveConfigFile();
		if( live != null ) {
			return "file:" + live.getAbsolutePath();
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
	 * The live configuration file when it exists as a readable file,
	 * null otherwise; the path comes from liveConfigPath().
	 *
	 * @return the existing live config file, or null
	 */
	private File liveConfigFile() {
		File file = new File(liveConfigPath());
		return (file.exists() && file.isFile()) ? file : null;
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
