//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

package io.labber.kbadm;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

/**
 * The JSON used for chat wire payloads (SSE event contents, tool
 * results). A plain {@code new Gson()} reflects over the private
 * fields of {@code java.time} types and fails on Java 17+ with an
 * inaccessible-field error; the adapters here serialize those types
 * as ISO-8601 strings instead.
 */
public final class WireJson {

	private static final Gson GSON = new GsonBuilder()
		.registerTypeAdapter(Instant.class, new InstantAdapter())
		.registerTypeAdapter(
			LocalDateTime.class, new LocalDateTimeAdapter()
		)
		.registerTypeAdapter(LocalDate.class, new LocalDateAdapter())
		.registerTypeAdapter(
			OffsetDateTime.class, new OffsetDateTimeAdapter()
		)
		.create();

	private WireJson() {
	}

	/**
	 * Serialize one wire object; {@code java.time} values become
	 * ISO-8601 strings.
	 *
	 * @param value the object to serialize
	 * @return the JSON text
	 */
	public static String toJson(
		Object value
	) {
		return GSON.toJson(value);
	}

	/** Serialize an {@code Instant} as an ISO-8601 string. */
	private static final class InstantAdapter extends TypeAdapter<Instant> {

		@Override
		public void write(
			JsonWriter out,
			Instant value
		) throws IOException {
			out.value((value == null) ? null : value.toString());
		}

		@Override
		public Instant read(
			JsonReader in
		) throws IOException {
			String text = in.nextString();
			return (text == null) ? null : Instant.parse(text);
		}

	}

	/** Serialize a {@code LocalDateTime} as an ISO-8601 string. */
	private static final class LocalDateTimeAdapter
		extends TypeAdapter<LocalDateTime> {

		@Override
		public void write(
			JsonWriter out,
			LocalDateTime value
		) throws IOException {
			out.value((value == null) ? null : value.toString());
		}

		@Override
		public LocalDateTime read(
			JsonReader in
		) throws IOException {
			String text = in.nextString();
			return (text == null) ? null : LocalDateTime.parse(text);
		}

	}

	/** Serialize a {@code LocalDate} as an ISO-8601 string. */
	private static final class LocalDateAdapter extends TypeAdapter<LocalDate> {

		@Override
		public void write(
			JsonWriter out,
			LocalDate value
		) throws IOException {
			out.value((value == null) ? null : value.toString());
		}

		@Override
		public LocalDate read(
			JsonReader in
		) throws IOException {
			String text = in.nextString();
			return (text == null) ? null : LocalDate.parse(text);
		}

	}

	/** Serialize an {@code OffsetDateTime} as an ISO-8601 string. */
	private static final class OffsetDateTimeAdapter
		extends TypeAdapter<OffsetDateTime> {

		@Override
		public void write(
			JsonWriter out,
			OffsetDateTime value
		) throws IOException {
			out.value((value == null) ? null : value.toString());
		}

		@Override
		public OffsetDateTime read(
			JsonReader in
		) throws IOException {
			String text = in.nextString();
			return (text == null) ? null : OffsetDateTime.parse(text);
		}

	}

}