package io.github.retracdev.auto.util;

import java.util.Locale;

public final class FileNames {
	private FileNames() {
	}

	/**
	 * Produces a safe jar file name: no directories, no traversal, only a conservative character set,
	 * always ending in {@code .jar}.
	 */
	public static String safeJarName(String preferred, String fallbackBase) {
		String name = preferred;
		if (name != null) {
			int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
			name = name.substring(slash + 1);
			int q = name.indexOf('?');
			if (q >= 0) {
				name = name.substring(0, q);
			}
		}
		if (name == null || name.isBlank() || name.startsWith(".")) {
			name = fallbackBase;
		}
		name = name.replaceAll("[^A-Za-z0-9._+\\-]", "_");
		if (name.length() > 120) {
			name = name.substring(0, 120);
		}
		if (!name.toLowerCase(Locale.ROOT).endsWith(".jar")) {
			name = name + ".jar";
		}
		return name;
	}
}
