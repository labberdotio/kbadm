package io.labber.kbadm.config;

import java.util.Map;

public class TextsplitterConfig {

	private String name;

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

	/**
	 * Read an integer value from the splitter configuration, falling
	 * back to the given default when the key is missing or invalid.
	 *
	 * @param key
	 * @param fallback
	 * @return
	 */
	public int getIntValue(
		String key, 
		int fallback
	) {

		Object value = (this.config != null) ? this.config.get(key) : null;

		if( value != null ) {
			try {
				return Integer.parseInt(value.toString());
			} catch( NumberFormatException e ) {
				// Fall through to the default.
			}
		}

		return fallback;

	}

	/**
	 * Read a boolean value from the splitter configuration, falling
	 * back to the given default when the key is missing.
	 *
	 * @param key
	 * @param fallback
	 * @return
	 */
	public boolean getBooleanValue(
		String key, 
		boolean fallback
	) {

		Object value = (this.config != null) ? this.config.get(key) : null;

		if( value != null ) {
			return Boolean.parseBoolean(value.toString());
		}

		return fallback;

	}

}
