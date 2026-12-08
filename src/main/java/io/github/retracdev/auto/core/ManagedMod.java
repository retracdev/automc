package io.github.retracdev.auto.core;

import java.nio.file.Path;

/**
 * A mod that opted into Auto via {@code custom.auto} in its {@code fabric.mod.json}.
 *
 * @param required       the mod's author requires automatic updates; players can't turn them off
 * @param requiredReason optional explanation from the author, shown to players
 *
 * @param jar      the jar the mod was loaded from, or {@code null} if it can't be replaced on disk
 *                 (bundled inside another mod, or loaded from a folder in a dev environment)
 * @param bundledIn mod id of the mod this one is nested inside, or {@code null}
 */
public record ManagedMod(
		String id,
		String name,
		String version,
		String description,
		String endpoint,
		String slug,
		Path jar,
		String bundledIn,
		boolean required,
		String requiredReason) {

	public ManagedMod(String id, String name, String version, String description, String endpoint, String slug, Path jar,
			String bundledIn) {
		this(id, name, version, description, endpoint, slug, jar, bundledIn, false, null);
	}

	public boolean updatable() {
		return jar != null;
	}
}
