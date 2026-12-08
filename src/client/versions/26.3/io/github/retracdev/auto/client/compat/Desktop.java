package io.github.retracdev.auto.client.compat;

import java.net.URI;
import java.nio.file.Path;

import com.mojang.blaze3d.Blaze3D;

/** Opens folders and links with the system's default app (Minecraft 26.3). */
public final class Desktop {
	private Desktop() {
	}

	public static void openPath(Path path) {
		Blaze3D.openPath(path);
	}

	public static void openUri(URI uri) {
		Blaze3D.openUri(uri);
	}
}
