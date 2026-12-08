package io.github.retracdev.auto.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Reads the {@code fabric.mod.json} of a jar without loading it. */
public final class JarInspector {
	public record ModInfo(String id, String version) {
	}

	private JarInspector() {
	}

	/**
	 * Maps mod id to jar for every {@code *.jar} directly in {@code modsDir} (first one wins).
	 * Unreadable or non-Fabric jars are skipped.
	 */
	public static Map<String, Path> indexModsFolder(Path modsDir) {
		Map<String, Path> out = new LinkedHashMap<>();
		if (modsDir == null || !Files.isDirectory(modsDir)) {
			return out;
		}
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(modsDir, "*.jar")) {
			for (Path p : ds) {
				if (Files.isRegularFile(p)) {
					read(p).ifPresent(info -> out.putIfAbsent(info.id(), p.toAbsolutePath().normalize()));
				}
			}
		} catch (IOException | RuntimeException e) {
			// best effort
		}
		return out;
	}

	public static Optional<ModInfo> read(Path jar) {
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			ZipEntry entry = zip.getEntry("fabric.mod.json");
			if (entry == null) {
				return Optional.empty();
			}
			try (InputStream in = zip.getInputStream(entry)) {
				JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
				String id = o.has("id") ? o.get("id").getAsString() : null;
				String version = o.has("version") ? o.get("version").getAsString() : null;
				return id == null ? Optional.empty() : Optional.of(new ModInfo(id, version));
			}
		} catch (IOException | RuntimeException e) {
			return Optional.empty();
		}
	}
}
