package io.github.retracdev.auto.core;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import io.github.retracdev.auto.util.JarInspector;
import io.github.retracdev.auto.util.Versions;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * When a mod bundles Auto with jar-in-jar ({@code include}), Auto runs from inside that mod's jar.
 * This copies Auto out into the mods folder as a stand-alone mod, so it shows up for the user,
 * keeps itself up to date, and keeps working even if the mod that brought it is removed.
 *
 * <p>The copy is written directly (it isn't loaded this session, so nothing locks it). Fabric
 * picks the newest Auto among the stand-alone jar and any bundled copies on the next launch.
 */
public final class SelfInstaller {
	private static final Logger LOGGER = LoggerFactory.getLogger("Auto");

	private SelfInstaller() {
	}

	/** Returns a history entry describing what was installed, if anything was. */
	public static Optional<HistoryEntry> run(FabricLoader loader, Path modsDir) {
		Optional<ModContainer> self = loader.getModContainer("auto");
		if (self.isEmpty() || loader.isDevelopmentEnvironment()) {
			return Optional.empty();
		}
		ModContainer auto = self.get();
		if (auto.getOrigin().getKind() != ModOrigin.Kind.NESTED) {
			return Optional.empty(); // already stand-alone
		}
		String version = auto.getMetadata().getVersion().getFriendlyString();
		String host = auto.getOrigin().getParentModId();
		try {
			Optional<Path> existing = findStandalone(modsDir);
			if (existing.isPresent()) {
				Optional<JarInspector.ModInfo> info = JarInspector.read(existing.get());
				if (info.isPresent() && !Versions.isNewer(version, info.get().version())) {
					return Optional.empty(); // the stand-alone copy is at least as new
				}
			}
			byte[] jar = readJar(loader, auto);
			Files.createDirectories(modsDir);
			Path target = modsDir.resolve("auto-" + version.replaceAll("[^A-Za-z0-9._+\\-]", "_") + ".jar");
			Path tmp = modsDir.resolve(".auto-install.tmp");
			Files.write(tmp, jar);
			if (JarInspector.read(tmp).filter(i -> i.id().equals("auto")).isEmpty()) {
				Files.deleteIfExists(tmp);
				throw new IOException("extracted jar is not Auto");
			}
			Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
			String from = null;
			if (existing.isPresent() && !existing.get().equals(target)) {
				from = JarInspector.read(existing.get()).map(JarInspector.ModInfo::version).orElse(null);
				// Not loaded this session (Fabric chose the bundled copy), so it can be removed now.
				try {
					Files.delete(existing.get());
				} catch (IOException e) {
					LOGGER.warn("[Auto] Could not remove old {}: {}", existing.get().getFileName(), e.toString());
				}
			}
			LOGGER.info("[Auto] Installed Auto {} into the mods folder (it was bundled in {}).", version, host);
			return Optional.of(new HistoryEntry(HistoryEntry.Kind.INSTALLED, "auto", "Auto", from, version,
					"Installed from " + host + " so it can keep your mods up to date."));
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("[Auto] Self-install failed: {}", e.toString());
			return Optional.empty();
		}
	}

	private static Optional<Path> findStandalone(Path modsDir) {
		return Optional.ofNullable(JarInspector.indexModsFolder(modsDir).get("auto"));
	}

	/** Reads the bytes of a (possibly nested) mod jar by walking up its parents. */
	static byte[] readJar(FabricLoader loader, ModContainer container) throws IOException {
		ModOrigin origin = container.getOrigin();
		switch (origin.getKind()) {
			case PATH -> {
				Path p = origin.getPaths().getFirst();
				if (!Files.isRegularFile(p)) {
					throw new IOException(container.getMetadata().getId() + " is not loaded from a jar");
				}
				return Files.readAllBytes(p);
			}
			case NESTED -> {
				ModContainer parent = loader.getModContainer(origin.getParentModId())
						.orElseThrow(() -> new IOException("parent mod " + origin.getParentModId() + " not found"));
				String sub = origin.getParentSubLocation();
				if (parent.getOrigin().getKind() == ModOrigin.Kind.PATH) {
					try (ZipFile zip = new ZipFile(parent.getOrigin().getPaths().getFirst().toFile())) {
						ZipEntry entry = zip.getEntry(sub);
						if (entry == null) {
							throw new IOException(sub + " not found in " + parent.getMetadata().getId());
						}
						try (var in = zip.getInputStream(entry)) {
							return in.readAllBytes();
						}
					}
				}
				byte[] parentBytes = readJar(loader, parent);
				try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(parentBytes))) {
					ZipEntry e;
					while ((e = zin.getNextEntry()) != null) {
						if (e.getName().equals(sub)) {
							return zin.readAllBytes();
						}
					}
				}
				throw new IOException(sub + " not found in " + parent.getMetadata().getId());
			}
			default -> throw new IOException("unknown origin for " + container.getMetadata().getId());
		}
	}
}
