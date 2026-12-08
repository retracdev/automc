package io.github.retracdev.auto.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.CustomValue;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.ModOrigin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds mods that opted into Auto. A mod opts in with either
 *
 * <pre>{@code "custom": { "auto": true }}</pre>
 *
 * (use Auto's default endpoint and the mod id as slug) or
 *
 * <pre>{@code "custom": { "auto": { "endpoint": "https://updates.example.workers.dev", "slug": "my-mod" } }}</pre>
 *
 * Adding {@code "required": true} (and optionally {@code "requiredReason": "…"}) stops players from
 * turning automatic updates off for that mod.
 */
public final class ModScanner {
	public static final String KEY = "auto";
	private static final Logger LOGGER = LoggerFactory.getLogger("Auto");

	private ModScanner() {
	}

	public static List<ManagedMod> scan(FabricLoader loader, AutoConfig config, String defaultEndpoint) {
		return scan(loader, config, defaultEndpoint, loader.getGameDir().resolve("mods"));
	}

	public static List<ManagedMod> scan(FabricLoader loader, AutoConfig config, String defaultEndpoint, Path modsDir) {
		// Built lazily: only needed when Fabric reports a managed mod as nested.
		java.util.function.Supplier<java.util.Map<String, Path>> standalone = new java.util.function.Supplier<>() {
			private java.util.Map<String, Path> index;

			@Override
			public java.util.Map<String, Path> get() {
				if (index == null) {
					index = io.github.retracdev.auto.util.JarInspector.indexModsFolder(modsDir);
				}
				return index;
			}
		};
		List<ManagedMod> out = new ArrayList<>();
		for (ModContainer container : loader.getAllMods()) {
			ModMetadata meta = container.getMetadata();
			if (!meta.containsCustomValue(KEY)) {
				continue;
			}
			try {
				ManagedMod mod = toManaged(container, config, defaultEndpoint, standalone);
				if (mod != null) {
					out.add(mod);
				}
			} catch (RuntimeException e) {
				LOGGER.warn("[Auto] Ignoring invalid \"custom.auto\" block in mod {}: {}", meta.getId(), e.toString());
			}
		}
		out.sort(Comparator.comparing((ManagedMod m) -> !m.id().equals("auto"))
				.thenComparing(m -> m.name().toLowerCase(Locale.ROOT)));
		return out;
	}

	private static ManagedMod toManaged(ModContainer container, AutoConfig config, String defaultEndpoint,
			java.util.function.Supplier<java.util.Map<String, Path>> standalone) {
		ModMetadata meta = container.getMetadata();
		CustomValue value = meta.getCustomValue(KEY);
		String endpoint = null;
		String slug = meta.getId();
		boolean required = false;
		String requiredReason = null;
		switch (value.getType()) {
			case BOOLEAN -> {
				if (!value.getAsBoolean()) {
					return null;
				}
			}
			case STRING -> endpoint = value.getAsString();
			case OBJECT -> {
				CustomValue.CvObject obj = value.getAsObject();
				if (obj.containsKey("enabled") && obj.get("enabled").getType() == CustomValue.CvType.BOOLEAN
						&& !obj.get("enabled").getAsBoolean()) {
					return null;
				}
				if (obj.containsKey("endpoint") && obj.get("endpoint").getType() == CustomValue.CvType.STRING) {
					endpoint = obj.get("endpoint").getAsString();
				}
				if (obj.containsKey("slug") && obj.get("slug").getType() == CustomValue.CvType.STRING) {
					slug = obj.get("slug").getAsString();
				}
				if (obj.containsKey("required") && obj.get("required").getType() == CustomValue.CvType.BOOLEAN) {
					required = obj.get("required").getAsBoolean();
				}
				if (obj.containsKey("requiredReason") && obj.get("requiredReason").getType() == CustomValue.CvType.STRING) {
					requiredReason = obj.get("requiredReason").getAsString();
				}
			}
			default -> throw new IllegalArgumentException("expected true, a URL string, or an object");
		}
		String override = config.endpointOverrides.get(meta.getId());
		if (override != null && !override.isBlank()) {
			endpoint = override;
		}
		if (endpoint == null || endpoint.isBlank()) {
			endpoint = defaultEndpoint;
		}

		Path jar = null;
		String bundledIn = null;
		ModOrigin origin = container.getOrigin();
		if (origin.getKind() == ModOrigin.Kind.PATH) {
			List<Path> paths = origin.getPaths();
			if (paths.size() == 1) {
				Path p = paths.getFirst();
				if (Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
					jar = p.toAbsolutePath().normalize();
				}
			}
		} else if (origin.getKind() == ModOrigin.Kind.NESTED) {
			// When the same mod is both bundled in another mod and installed in mods/ (e.g. Auto after
			// it installed itself), Fabric may report the bundled copy, especially when both have the
			// same version. The stand-alone jar is the real install: update that one.
			Path own = standalone.get().get(meta.getId());
			if (own != null) {
				jar = own;
			} else {
				bundledIn = origin.getParentModId();
			}
		}

		return new ManagedMod(
				meta.getId(),
				meta.getName() == null || meta.getName().isBlank() ? meta.getId() : meta.getName(),
				meta.getVersion().getFriendlyString(),
				meta.getDescription(),
				endpoint,
				slug,
				jar,
				bundledIn,
				required,
				requiredReason == null || requiredReason.isBlank() ? null : requiredReason.trim());
	}
}
