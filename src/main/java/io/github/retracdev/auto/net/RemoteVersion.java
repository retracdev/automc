package io.github.retracdev.auto.net;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * One published build of a mod. It comes from an entry in {@code auto.json} (see {@link VersionIndex})
 * or from a legacy single-version manifest ({@code <slug>/<mc>.json}):
 *
 * <pre>{@code
 * {
 *   "version": "1.2.0",
 *   "minecraft": ["26.3"],
 *   "file": "my-mod-1.2.0.jar",        // next to the JSON file, or a full https:// URL ("url" works too)
 *   "sha256": "...",
 *   "size": 123456,
 *   "changelog": "Fixed things"         // or a list of lines
 * }
 * }</pre>
 */
public record RemoteVersion(
		String slug,
		String version,
		List<String> minecraft,
		List<String> loaders,
		String url,
		String fileName,
		String sha256,
		String sha512,
		long size,
		String changelog,
		String publishedAt) {

	/** Parses a manifest whose download URL is absolute. */
	public static RemoteVersion fromJson(JsonObject o) {
		return fromJson(o, null, null);
	}

	/**
	 * Parses a manifest. A relative {@code file} / {@code url} is resolved against {@code source}
	 * (the URL the JSON was downloaded from), so {@code "file": "my-mod-1.2.0.jar"} means "next to
	 * this JSON file".
	 */
	public static RemoteVersion fromJson(JsonObject o, URI source, String defaultSlug) {
		String version = string(o, "version");
		if (version == null || version.isBlank()) {
			throw new IllegalArgumentException("is missing \"version\"");
		}
		String file = string(o, "url");
		if (file == null || file.isBlank()) {
			file = string(o, "file");
		}
		if (file == null || file.isBlank()) {
			throw new IllegalArgumentException("(" + version.trim() + ") is missing \"file\"");
		}
		String url = resolve(file.trim(), source);
		String fileName = string(o, "fileName");
		if (fileName == null || fileName.isBlank()) {
			fileName = lastSegment(url);
		}
		String slug = string(o, "slug");
		return new RemoteVersion(
				slug == null ? defaultSlug : slug,
				version.trim(),
				list(o, "minecraft"),
				list(o, "loaders"),
				url,
				fileName,
				lower(string(o, "sha256")),
				lower(string(o, "sha512")),
				o.has("size") && o.get("size").isJsonPrimitive() ? o.get("size").getAsLong() : -1,
				text(o, "changelog"),
				string(o, "publishedAt"));
	}

	public boolean hasHash() {
		return (sha256 != null && !sha256.isBlank()) || (sha512 != null && !sha512.isBlank());
	}

	/** Absolute URLs are kept; anything else is a path relative to {@code source}. */
	static String resolve(String file, URI source) {
		if (file.contains("://") || source == null) {
			return file;
		}
		String encoded = java.util.Arrays.stream(file.split("/", -1))
				.map(seg -> URLEncoder.encode(seg, StandardCharsets.UTF_8).replace("+", "%20"))
				.collect(Collectors.joining("/"));
		return source.resolve(encoded).toString();
	}

	private static String lastSegment(String url) {
		String path = url;
		int q = path.indexOf('?');
		if (q >= 0) {
			path = path.substring(0, q);
		}
		String last = path.substring(path.lastIndexOf('/') + 1);
		return last.isBlank() ? null : URLDecoder.decode(last, StandardCharsets.UTF_8);
	}

	private static String lower(String s) {
		return s == null ? null : s.trim().toLowerCase(Locale.ROOT);
	}

	private static String string(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e == null || e.isJsonNull() ? null : e.getAsString();
	}

	/** A string, or a list of lines joined with newlines. */
	private static String text(JsonObject o, String key) {
		JsonElement e = o.get(key);
		if (e != null && e.isJsonArray()) {
			return String.join("\n", list(o, key));
		}
		return string(o, key);
	}

	private static List<String> list(JsonObject o, String key) {
		JsonElement e = o.get(key);
		if (e == null || e.isJsonNull()) {
			return List.of();
		}
		if (e.isJsonPrimitive()) {
			return List.of(e.getAsString());
		}
		JsonArray arr = e.getAsJsonArray();
		List<String> out = new ArrayList<>(arr.size());
		arr.forEach(x -> out.add(x.getAsString()));
		return List.copyOf(out);
	}
}
