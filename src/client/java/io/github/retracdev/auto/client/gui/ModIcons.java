package io.github.retracdev.auto.client.gui;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.mojang.blaze3d.platform.NativeImage;

import io.github.retracdev.auto.core.UpdateManager;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

/**
 * Mod icons for the Auto screen, loaded lazily on the render thread. Order of preference:
 * <ol>
 * <li>{@code icon.png} next to the mod's update files (downloaded by {@link UpdateManager}),</li>
 * <li>the icon bundled in the mod's own jar ({@code "icon"} in {@code fabric.mod.json}),</li>
 * <li>nothing, in which case the caller draws a letter tile.</li>
 * </ol>
 */
final class ModIcons {
	record Icon(Identifier texture, int width, int height) {
	}

	private record Entry(Icon icon, long stamp) {
	}

	private static final Map<String, Entry> CACHE = new HashMap<>();
	private static int counter;

	private ModIcons() {
	}

	/** Returns the icon to draw for a mod, or {@code null} to fall back to the letter tile. */
	static Icon get(UpdateManager manager, String modId) {
		Optional<Path> remote = manager == null ? Optional.empty() : manager.iconFile(modId);
		long stamp = remote.map(ModIcons::lastModified).orElse(-1L);
		Entry cached = CACHE.get(modId);
		if (cached != null && cached.stamp() == stamp) {
			return cached.icon();
		}
		if (cached != null && cached.icon() != null) {
			textures().release(cached.icon().texture());
		}
		Icon icon = null;
		if (remote.isPresent()) {
			icon = load(modId, remote.get());
		}
		if (icon == null) {
			icon = bundled(modId);
		}
		CACHE.put(modId, new Entry(icon, stamp));
		return icon;
	}

	private static Icon bundled(String modId) {
		Optional<ModContainer> container = FabricLoader.getInstance().getModContainer(modId);
		if (container.isEmpty()) {
			return null;
		}
		return container.get().getMetadata().getIconPath(64)
				.flatMap(container.get()::findPath)
				.map(path -> load(modId, path))
				.orElse(null);
	}

	private static Icon load(String modId, Path path) {
		try (InputStream in = Files.newInputStream(path)) {
			NativeImage image = NativeImage.read(in);
			Identifier id = Identifier.fromNamespaceAndPath("auto", "icons/" + sanitize(modId) + "_" + (counter++));
			textures().register(id, new DynamicTexture(id::toString, image));
			return new Icon(id, image.getWidth(), image.getHeight());
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	private static String sanitize(String modId) {
		return modId.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
	}

	private static long lastModified(Path p) {
		try {
			return Files.getLastModifiedTime(p).toMillis();
		} catch (IOException e) {
			return -1L;
		}
	}

	private static TextureManager textures() {
		return Minecraft.getInstance().getTextureManager();
	}
}
