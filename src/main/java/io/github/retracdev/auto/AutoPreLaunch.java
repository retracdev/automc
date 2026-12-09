package io.github.retracdev.auto;

import java.nio.file.Path;
import java.util.List;

import io.github.retracdev.auto.core.AutoConfig;
import io.github.retracdev.auto.core.HistoryEntry;
import io.github.retracdev.auto.core.ManagedMod;
import io.github.retracdev.auto.core.ModScanner;
import io.github.retracdev.auto.core.SelfInstaller;
import io.github.retracdev.auto.core.UpdateManager;
import io.github.retracdev.auto.net.UpdateClient;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs as early as Fabric allows (before Minecraft itself initialises) so update checks and
 * downloads happen in parallel with the game loading.
 *
 * <p>Fabric has already put every mod jar on the class path by now, so updates can't replace
 * anything this session. They are staged instead and installed by a helper process right after
 * the game closes, which means they are in place before any mod loads on the next launch.
 */
public final class AutoPreLaunch implements PreLaunchEntrypoint {
	public static final Logger LOGGER = LoggerFactory.getLogger("Auto");
	private static volatile UpdateManager manager;
	private static volatile String defaultEndpoint = "";
	private static volatile Path autoDir;

	public static UpdateManager manager() {
		return manager;
	}

	/** The endpoint used for mods that don't declare their own. */
	public static String defaultEndpoint() {
		return defaultEndpoint;
	}

	/** Auto's data folder ({@code <game>/.auto}). */
	public static Path autoDir() {
		return autoDir;
	}

	@Override
	public void onPreLaunch() {
		try {
			init();
		} catch (Throwable t) {
			// Auto must never stop the game from starting.
			LOGGER.error("[Auto] Failed to initialise; automatic updates are off this session.", t);
		}
	}

	private static synchronized void init() {
		if (manager != null) {
			return;
		}
		FabricLoader loader = FabricLoader.getInstance();
		Path gameDir = loader.getGameDir();
		Path dataDir = gameDir.resolve(".auto");
		AutoConfig config = AutoConfig.load(loader.getConfigDir().resolve("auto.json"));

		String autoVersion = loader.getModContainer("auto").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
		String mcVersion = loader.getModContainer("minecraft").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
		String endpoint = config.defaultEndpoint != null && !config.defaultEndpoint.isBlank()
				? config.defaultEndpoint
				: loader.getModContainer("auto")
						.map(c -> c.getMetadata().getCustomValue(ModScanner.KEY))
						.filter(v -> v.getType() == net.fabricmc.loader.api.metadata.CustomValue.CvType.OBJECT)
						// auto's own updates come from github now, other mods still default to the worker
						.map(v -> v.getAsObject().containsKey("defaultEndpoint") ? v.getAsObject().get("defaultEndpoint") : v.getAsObject().get("endpoint"))
						.map(v -> v.getAsString())
						.orElse("");

		// Always on: a bundled Auto copies itself into mods/ so it can keep itself (and every mod)
		// updated. Runs before the scan so the scan sees the final contents of mods/.
		Path modsDir = gameDir.resolve("mods");
		java.util.Optional<HistoryEntry> installed = SelfInstaller.run(loader, modsDir);

		List<ManagedMod> mods = ModScanner.scan(loader, config, endpoint, modsDir);
		UpdateClient client = new UpdateClient("Auto/" + autoVersion + " (Minecraft " + mcVersion + "; Fabric)");
		UpdateManager m = new UpdateManager(dataDir, config, mods, mcVersion, client);
		m.reconcile();

		installed.ifPresent(m.history()::add);

		Runtime.getRuntime().addShutdownHook(new Thread(m::onShutdown, "Auto Shutdown"));
		defaultEndpoint = endpoint;
		autoDir = dataDir;
		manager = m;

		LOGGER.info("[Auto] Managing {} mod(s) for Minecraft {}: {}", mods.size(), mcVersion,
				mods.stream().map(ManagedMod::id).toList());
		if (config.checkOnLaunch) {
			m.checkAll();
		} else if (mods.stream().anyMatch(ManagedMod::required)) {
			m.checkRequired();
		}
		m.startBackgroundChecks(Math.max(5, config.checkIntervalMinutes));
	}
}
