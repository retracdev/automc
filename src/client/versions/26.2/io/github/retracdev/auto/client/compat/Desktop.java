package io.github.retracdev.auto.client.compat;

import java.net.URI;
import java.nio.file.Path;

import net.minecraft.util.Util;

/** Opens folders and links with the system's default app (Minecraft 26.2). */
public final class Desktop {
	private Desktop() {
	}

	public static void openPath(Path path) {
		Util.getPlatform().openPath(path);
	}

	public static void openUri(URI uri) {
		Util.getPlatform().openUri(uri);
	}
}
