package io.github.retracdev.auto.net;

import java.net.URI;
import java.util.Optional;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import io.github.retracdev.auto.util.Versions;

/**
 * {@code <endpoint>/<slug>/auto.json}: every build of a mod, for every Minecraft version, in one file.
 *
 * <pre>{@code
 * {
 *   "name": "My Mod",
 *   "versions": [
 *     { "version": "1.3.0", "minecraft": ["26.3", "26.4"], "file": "my-mod-1.3.0.jar", "sha256": "...", "changelog": "..." },
 *     { "version": "1.2.0", "minecraft": "26.3",           "file": "my-mod-1.2.0.jar", "sha256": "..." }
 *   ]
 * }
 * }</pre>
 *
 * Auto picks the highest {@code version} whose {@code minecraft} list matches the running game, so
 * the order of the list doesn't matter. Entries with {@code "yanked": true}, or a {@code channel}
 * other than {@code "release"}, are never offered. {@code loaders} is optional (default: any).
 */
public final class VersionIndex {
	public static final String FILE_NAME = "auto.json";

	private VersionIndex() {
	}

	/**
	 * Returns the newest build for this Minecraft version and loader, or empty if none matches.
	 *
	 * @throws IllegalArgumentException if the file is malformed (the message says where)
	 */
	public static Optional<RemoteVersion> pickLatest(JsonObject root, URI source, String slug, String minecraftVersion, String loader) {
		JsonElement versions = root.get("versions");
		if (versions == null || !versions.isJsonArray()) {
			throw new IllegalArgumentException(FILE_NAME + " needs a \"versions\" list");
		}
		RemoteVersion best = null;
		int i = 0;
		for (JsonElement e : versions.getAsJsonArray()) {
			String where = FILE_NAME + ": versions[" + i++ + "]";
			if (!e.isJsonObject()) {
				throw new IllegalArgumentException(where + " is not an object");
			}
			JsonObject o = e.getAsJsonObject();
			if (flag(o, "yanked")) {
				continue;
			}
			if (o.has("channel") && !o.get("channel").isJsonNull() && !o.get("channel").getAsString().equalsIgnoreCase("release")) {
				continue;
			}
			RemoteVersion v;
			try {
				v = RemoteVersion.fromJson(o, source, slug);
			} catch (RuntimeException ex) {
				throw new IllegalArgumentException(where + " " + ex.getMessage(), ex);
			}
			if (v.minecraft().isEmpty()) {
				throw new IllegalArgumentException(where + " (" + v.version() + ") is missing \"minecraft\"");
			}
			if (!Versions.matchesMinecraft(v.minecraft(), minecraftVersion) || !Versions.matchesLoader(v.loaders(), loader)) {
				continue;
			}
			if (best == null || Versions.isNewer(v.version(), best.version())) {
				best = v;
			}
		}
		return Optional.ofNullable(best);
	}

	private static boolean flag(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() && e.getAsBoolean();
	}
}
