package io.github.retracdev.auto.util;

import java.util.List;
import java.util.Objects;

import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;

/** Version comparison helpers built on Fabric Loader's semantic version implementation. */
public final class Versions {
	private Versions() {
	}

	/** True if {@code remote} is strictly newer than {@code installed}. */
	public static boolean isNewer(String remote, String installed) {
		if (remote == null || installed == null) {
			return false;
		}
		try {
			return Version.parse(remote).compareTo(Version.parse(installed)) > 0;
		} catch (VersionParsingException e) {
			// Unparseable versions: only treat it as an update if it differs.
			return !Objects.equals(remote.trim(), installed.trim());
		}
	}

	public static boolean sameVersion(String a, String b) {
		if (a == null || b == null) {
			return false;
		}
		try {
			return Version.parse(a).compareTo(Version.parse(b)) == 0;
		} catch (VersionParsingException e) {
			return a.trim().equals(b.trim());
		}
	}

	/**
	 * True if the current Minecraft version matches any entry. Entries may be exact versions
	 * ({@code 26.3}) or Fabric version predicates ({@code >=26.3}, {@code ~26.3}, {@code 26.3.x}).
	 * An empty list means "unspecified" and is accepted, since the endpoint was already asked for
	 * this exact Minecraft version.
	 */
	public static boolean matchesMinecraft(List<String> accepted, String minecraftVersion) {
		if (accepted == null || accepted.isEmpty()) {
			return true;
		}
		for (String entry : accepted) {
			if (entry == null) {
				continue;
			}
			String e = entry.trim();
			if (e.equals("*") || e.equals(minecraftVersion)) {
				return true;
			}
			try {
				if (VersionPredicate.parse(e).test(Version.parse(minecraftVersion))) {
					return true;
				}
			} catch (VersionParsingException ignored) {
				// not a predicate, and not an exact match
			}
		}
		return false;
	}

	public static boolean matchesLoader(List<String> loaders, String loader) {
		return loaders == null || loaders.isEmpty() || loaders.stream().anyMatch(l -> l.equalsIgnoreCase(loader));
	}
}
