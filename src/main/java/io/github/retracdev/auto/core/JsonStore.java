package io.github.retracdev.auto.core;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Small helper for reading and atomically writing JSON lists. */
final class JsonStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("Auto");
	static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private JsonStore() {
	}

	static <T> List<T> readList(Path file, Type listType) {
		if (!Files.isRegularFile(file)) {
			return new ArrayList<>();
		}
		try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			List<T> list = GSON.fromJson(r, listType);
			return list == null ? new ArrayList<>() : new ArrayList<>(list);
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("[Auto] Could not read {}: {}", file, e.toString());
			return new ArrayList<>();
		}
	}

	static void write(Path file, Object value) {
		try {
			Files.createDirectories(file.toAbsolutePath().getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				GSON.toJson(value, w);
			}
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			LOGGER.warn("[Auto] Could not write {}: {}", file, e.toString());
		}
	}
}
